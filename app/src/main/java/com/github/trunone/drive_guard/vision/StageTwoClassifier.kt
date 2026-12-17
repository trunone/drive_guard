package com.github.trunone.drive_guard.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.GpuDelegate
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp

enum class TrafficLightState {
    RED,
    AMBER,
    GREEN,
    LEFT_ARROW_GREEN,
    RIGHT_ARROW_GREEN,
    UNKNOWN;

    val isArrow: Boolean
        get() = this == LEFT_ARROW_GREEN || this == RIGHT_ARROW_GREEN
}

data class ClassificationResult(
    val state: TrafficLightState,
    val probabilities: FloatArray, // [Red, Amber, Green, Left Arrow Green, Right Arrow Green]
    val confidence: Float
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as ClassificationResult
        if (state != other.state) return false
        if (!probabilities.contentEquals(other.probabilities)) return false
        if (confidence != other.confidence) return false
        return true
    }

    override fun hashCode(): Int {
        var result = state.hashCode()
        result = 31 * result + probabilities.contentHashCode()
        result = 31 * result + confidence.hashCode()
        return result
    }
}

/**
 * Stage 2 Inference — Crop-and-Classify Micro Engine
 * Loads `traffic_state_classifier.tflite`, crops the Stage-1 traffic light box from the
 * high-resolution frame, resizes it to the model input size and classifies the signal state as
 * [Red, Amber, Green, Left Arrow Green, Right Arrow Green]. Raw logits are soft-maxed.
 */
class StageTwoClassifier(
    private val interpreter: Interpreter?,
    private val gpuDelegate: GpuDelegate? = null,
    val inputSize: Int = DEFAULT_INPUT_SIZE
) : AutoCloseable {

    constructor(
        context: Context,
        modelAssetPath: String = DEFAULT_MODEL_NAME,
        inputSize: Int = DEFAULT_INPUT_SIZE
    ) : this(load(context, modelAssetPath), inputSize = inputSize)

    private constructor(loaded: Loaded, inputSize: Int) : this(loaded.interpreter, loaded.delegate, inputSize)

    private data class Loaded(val interpreter: Interpreter, val delegate: GpuDelegate?)

    val isLoaded: Boolean get() = interpreter != null

    companion object {
        const val DEFAULT_MODEL_NAME = "traffic_state_classifier.tflite"
        const val DEFAULT_INPUT_SIZE = 64
        const val NUM_STATES = 5

        private fun load(context: Context, modelAssetPath: String): Loaded {
            val buffer = TfliteModelLoader.loadModelBuffer(context, modelAssetPath)
            val (interp, delegate) = TfliteModelLoader.createInterpreter(buffer, allowGpu = true)
            val error = TfliteModelLoader.validateInterpreter(interp, TfliteModelLoader.ModelKind.CLASSIFIER)
            if (error != null) {
                interp.close()
                delegate?.close()
                throw IllegalStateException("Invalid traffic-state classifier model $modelAssetPath: $error")
            }
            return Loaded(interp, delegate)
        }

        /** Returns probabilities; applies a numerically stable soft-max when [raw] is not already a distribution. */
        fun toProbabilities(raw: FloatArray): FloatArray {
            if (raw.isEmpty()) return raw
            val inUnitRange = raw.all { it in 0f..1f && !it.isNaN() }
            val sum = raw.sum()
            if (inUnitRange && abs(sum - 1f) <= 0.05f) return raw.copyOf()
            val max = raw.maxOrNull() ?: 0f
            val exps = FloatArray(raw.size) { exp((raw[it] - max).toDouble()).toFloat() }
            val expSum = exps.sum().takeIf { it > 0f && it.isFinite() } ?: return FloatArray(raw.size) { 1f / raw.size }
            return FloatArray(raw.size) { exps[it] / expSum }
        }

        fun stateForIndex(index: Int): TrafficLightState = when (index) {
            0 -> TrafficLightState.RED
            1 -> TrafficLightState.AMBER
            2 -> TrafficLightState.GREEN
            3 -> TrafficLightState.LEFT_ARROW_GREEN
            4 -> TrafficLightState.RIGHT_ARROW_GREEN
            else -> TrafficLightState.UNKNOWN
        }

        /**
         * Translates relative ROI bounding box coordinates back to high-resolution original frame coordinates.
         */
        fun translateToOriginalFrame(
            relativeBox: RectF,
            roiOffsetLeft: Float = 0f,
            roiOffsetTop: Float = 0f,
            roiWidth: Float = 1f,
            roiHeight: Float = 1f,
            roiImageWidth: Int = 1,
            roiImageHeight: Int = 1
        ): RectF {
            val scaleX = if (roiImageWidth > 0) roiWidth / roiImageWidth.toFloat() else 1f
            val scaleY = if (roiImageHeight > 0) roiHeight / roiImageHeight.toFloat() else 1f

            val absLeft = roiOffsetLeft + (relativeBox.left * scaleX)
            val absTop = roiOffsetTop + (relativeBox.top * scaleY)
            val absRight = roiOffsetLeft + (relativeBox.right * scaleX)
            val absBottom = roiOffsetTop + (relativeBox.bottom * scaleY)

            return RectF(absLeft, absTop, absRight, absBottom)
        }

        /** Crops a bounding sub-region from the high-resolution bitmap and resizes it to the micro-model input size. */
        fun cropAndResize(
            highResFrame: Bitmap,
            cropRect: RectF,
            targetWidth: Int = DEFAULT_INPUT_SIZE,
            targetHeight: Int = DEFAULT_INPUT_SIZE
        ): Bitmap? {
            val frameW = highResFrame.width
            val frameH = highResFrame.height

            val left = cropRect.left.toInt().coerceIn(0, frameW - 1)
            val top = cropRect.top.toInt().coerceIn(0, frameH - 1)
            val right = cropRect.right.toInt().coerceIn(left + 1, frameW)
            val bottom = cropRect.bottom.toInt().coerceIn(top + 1, frameH)

            val width = right - left
            val height = bottom - top
            if (width <= 0 || height <= 0) return null

            val cropped = Bitmap.createBitmap(highResFrame, left, top, width, height)
            return if (cropped.width != targetWidth || cropped.height != targetHeight) {
                Bitmap.createScaledBitmap(cropped, targetWidth, targetHeight, true).also {
                    if (it != cropped) cropped.recycle()
                }
            } else {
                cropped
            }
        }
    }

    /** Translates coordinates, crops the sub-region from the high-res frame, and classifies the state. */
    fun classifyFromRoiBox(
        highResFrame: Bitmap,
        relativeBox: RectF,
        roiOffsetLeft: Float = 0f,
        roiOffsetTop: Float = 0f,
        roiWidth: Float = highResFrame.width.toFloat(),
        roiHeight: Float = highResFrame.height.toFloat(),
        roiImageWidth: Int = highResFrame.width,
        roiImageHeight: Int = highResFrame.height
    ): ClassificationResult {
        val originalFrameRect = translateToOriginalFrame(
            relativeBox,
            roiOffsetLeft,
            roiOffsetTop,
            roiWidth,
            roiHeight,
            roiImageWidth,
            roiImageHeight
        )
        val croppedMicroImage = cropAndResize(highResFrame, originalFrameRect, inputSize, inputSize)
            ?: return ClassificationResult(TrafficLightState.UNKNOWN, FloatArray(NUM_STATES) { 0f }, 0f)
        try {
            return classifyCrop(croppedMicroImage)
        } finally {
            croppedMicroImage.recycle()
        }
    }

    /** Runs micro-model inference on the cropped bitmap. */
    fun classifyCrop(croppedBmp: Bitmap): ClassificationResult {
        val interp = interpreter ?: return ClassificationResult(TrafficLightState.UNKNOWN, FloatArray(NUM_STATES) { 0f }, 0f)
        val inputTensor = interp.getInputTensor(0)
        val shape = inputTensor.shape()
        val targetH = shape[1]
        val targetW = shape[2]
        val inputType = inputTensor.dataType()

        val scaledBmp = if (croppedBmp.width != targetW || croppedBmp.height != targetH) {
            Bitmap.createScaledBitmap(croppedBmp, targetW, targetH, true)
        } else {
            croppedBmp
        }

        try {
            val bytesPerChannel = if (inputType == DataType.UINT8) 1 else 4
            val imgData = ByteBuffer.allocateDirect(bytesPerChannel * targetW * targetH * 3).apply {
                order(ByteOrder.nativeOrder())
            }
            val intValues = IntArray(targetW * targetH)
            scaledBmp.getPixels(intValues, 0, targetW, 0, 0, targetW, targetH)
            if (inputType == DataType.UINT8) {
                for (pixelValue in intValues) {
                    imgData.put(((pixelValue shr 16) and 0xFF).toByte())
                    imgData.put(((pixelValue shr 8) and 0xFF).toByte())
                    imgData.put((pixelValue and 0xFF).toByte())
                }
            } else {
                for (pixelValue in intValues) {
                    imgData.putFloat(((pixelValue shr 16) and 0xFF) / 255.0f)
                    imgData.putFloat(((pixelValue shr 8) and 0xFF) / 255.0f)
                    imgData.putFloat((pixelValue and 0xFF) / 255.0f)
                }
            }
            imgData.rewind()

            // Shape-agnostic output: read NUM_STATES float32 values regardless of [1,5] / [1,5,1].
            val outBuffer = ByteBuffer.allocateDirect(NUM_STATES * 4).order(ByteOrder.nativeOrder())
            interp.run(imgData, outBuffer)
            outBuffer.rewind()
            val raw = FloatArray(NUM_STATES) { outBuffer.float }
            val probs = toProbabilities(raw)

            var maxIdx = 0
            for (i in 1 until probs.size) {
                if (probs[i] > probs[maxIdx]) maxIdx = i
            }
            return ClassificationResult(stateForIndex(maxIdx), probs, probs[maxIdx])
        } finally {
            if (scaledBmp != croppedBmp) {
                scaledBmp.recycle()
            }
        }
    }

    override fun close() {
        interpreter?.close()
        gpuDelegate?.close()
    }
}
