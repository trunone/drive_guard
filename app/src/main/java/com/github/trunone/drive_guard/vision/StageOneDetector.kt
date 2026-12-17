package com.github.trunone.drive_guard.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.GpuDelegate
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

data class TrafficLightDetection(
    val box: RectF, // Coordinates (xmin, ymin, xmax, ymax) relative to the ROI frame
    val confidence: Float,
    val classId: Int = -1,
    val label: String = ""
)

/**
 * Stage 1 Inference — Object Detector Execution
 * Loads `yolov8n_traffic_detector.tflite` via GPU delegate (with CPU fallback), validates that the
 * model matches the expected YOLOv8 input/output contract, parses raw or NMS outputs (with class
 * labels and non-maximum suppression) and prioritizes the detection closest to the image centre.
 */
class StageOneDetector(
    private val interpreter: Interpreter?,
    private val gpuDelegate: GpuDelegate? = null,
    private val labels: List<String> = YoloOutputParser.DEFAULT_LABELS
) : AutoCloseable {

    constructor(context: Context, modelAssetPath: String = DEFAULT_MODEL_NAME) : this(load(context, modelAssetPath))

    private constructor(loaded: Loaded) : this(loaded.interpreter, loaded.delegate, loaded.labels)

    private data class Loaded(val interpreter: Interpreter, val delegate: GpuDelegate?, val labels: List<String>)

    val isLoaded: Boolean get() = interpreter != null

    companion object {
        const val DEFAULT_MODEL_NAME = "yolov8n_traffic_detector.tflite"
        const val CONFIDENCE_THRESHOLD = YoloOutputParser.DEFAULT_CONFIDENCE_THRESHOLD
        const val LABELS_FILE_NAME = "labels.txt"

        private fun load(context: Context, modelAssetPath: String): Loaded {
            val buffer = TfliteModelLoader.loadModelBuffer(context, modelAssetPath)
            val (interp, delegate) = TfliteModelLoader.createInterpreter(buffer, allowGpu = true)
            val error = TfliteModelLoader.validateInterpreter(interp, TfliteModelLoader.ModelKind.DETECTOR)
            if (error != null) {
                interp.close()
                delegate?.close()
                throw IllegalStateException("Invalid detector model $modelAssetPath: $error")
            }
            return Loaded(interp, delegate, loadLabels(context, modelAssetPath))
        }

        /** Labels come from `filesDir/labels.txt`, `<model>.labels.txt` (files or assets), else the 8-class default. */
        fun loadLabels(context: Context, modelAssetPath: String): List<String> {
            val fileCandidates = listOf(
                File(context.filesDir, LABELS_FILE_NAME),
                File(context.filesDir, "$modelAssetPath.labels.txt")
            )
            for (file in fileCandidates) {
                if (file.exists() && file.length() > 0) {
                    parseLabels(file.readText())?.let { return it }
                }
            }
            val assetCandidates = listOf(LABELS_FILE_NAME, "$modelAssetPath.labels.txt")
            for (asset in assetCandidates) {
                try {
                    context.assets.open(asset).use { stream ->
                        parseLabels(String(stream.readBytes()))?.let { return it }
                    }
                } catch (_: Exception) {
                    // Optional override; keep looking.
                }
            }
            return YoloOutputParser.DEFAULT_LABELS
        }

        fun parseLabels(text: String): List<String>? =
            text.lines().map { it.trim() }.filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }

        /** Prioritizes the bounding box closest to the horizontal center line. */
        fun prioritize(detections: List<TrafficLightDetection>, centerLineX: Float): TrafficLightDetection? {
            return detections
                .filter { it.confidence > CONFIDENCE_THRESHOLD }
                .minByOrNull { abs(it.box.centerX() - centerLineX) }
        }
    }

    /** Executes object detection on the ROI frame. Returns all detections with confidence > 65%. */
    fun detectAll(roiBitmap: Bitmap): List<TrafficLightDetection> {
        val interp = interpreter ?: return emptyList()
        val inputTensor = interp.getInputTensor(0)
        val inputShape = inputTensor.shape()
        val inputHeight = inputShape[1]
        val inputWidth = inputShape[2]
        val inputType = inputTensor.dataType()

        val scaledBmp = if (roiBitmap.width != inputWidth || roiBitmap.height != inputHeight) {
            Bitmap.createScaledBitmap(roiBitmap, inputWidth, inputHeight, true)
        } else {
            roiBitmap
        }

        try {
            val bytesPerChannel = if (inputType == DataType.UINT8) 1 else 4
            val imgData = ByteBuffer.allocateDirect(bytesPerChannel * inputWidth * inputHeight * 3).apply {
                order(ByteOrder.nativeOrder())
            }
            val intValues = IntArray(inputWidth * inputHeight)
            scaledBmp.getPixels(intValues, 0, inputWidth, 0, 0, inputWidth, inputHeight)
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

            val outputShape = interp.getOutputTensor(0).shape()
            val outputArray = Array(1) { Array(outputShape[1]) { FloatArray(outputShape[2]) } }
            interp.run(imgData, outputArray)

            return YoloOutputParser.parse(
                raw = outputArray,
                shape = outputShape,
                config = YoloOutputParser.Config(
                    inputWidth = inputWidth,
                    inputHeight = inputHeight,
                    imageWidth = roiBitmap.width,
                    imageHeight = roiBitmap.height,
                    labels = labels
                )
            )
        } finally {
            if (scaledBmp != roiBitmap) {
                scaledBmp.recycle()
            }
        }
    }

    /**
     * Executes object detection on the ROI frame and returns the single prioritized detection
     * closest to the horizontal center line of the ROI frame.
     */
    fun detect(roiBitmap: Bitmap): TrafficLightDetection? {
        val detections = detectAll(roiBitmap)
        if (detections.isEmpty()) return null
        val centerLineX = roiBitmap.width / 2f
        return prioritize(detections, centerLineX)
    }

    override fun close() {
        interpreter?.close()
        gpuDelegate?.close()
    }
}
