package com.github.trunone.drive_guard.vision

import android.content.Context
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.GpuDelegate
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * Shared TFLite model loading / validation. Models are read from the app's filesDir first
 * (in-app import) and then from bundled assets. Missing or malformed models raise exceptions
 * with a user-readable message instead of being silently ignored.
 */
internal object TfliteModelLoader {

    enum class ModelKind { DETECTOR, CLASSIFIER }

    fun loadModelBuffer(context: Context, modelAssetPath: String): ByteBuffer {
        val customFile = File(context.filesDir, modelAssetPath)
        if (customFile.exists() && customFile.length() > 0) {
            return mapFile(customFile)
        }
        try {
            context.assets.openFd(modelAssetPath).use { afd ->
                FileInputStream(afd.fileDescriptor).use { input ->
                    return input.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
                }
            }
        } catch (e: FileNotFoundException) {
            throw FileNotFoundException("Model file not found: $modelAssetPath")
        } catch (e: Exception) {
            // Compressed asset or asset without a file descriptor: fall back to reading the bytes.
            try {
                val bytes = context.assets.open(modelAssetPath).use { it.readBytes() }
                if (bytes.isEmpty()) throw IllegalStateException("Model asset is empty: $modelAssetPath")
                return ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply {
                    put(bytes)
                    rewind()
                }
            } catch (assetError: Exception) {
                throw FileNotFoundException("Model file not found: $modelAssetPath")
            }
        }
    }

    fun mapFile(file: File): MappedByteBuffer {
        FileInputStream(file).use { input ->
            return input.channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length())
        }
    }

    /**
     * Creates an interpreter, preferring the GPU delegate when requested and silently
     * falling back to CPU when the delegate cannot be created or applied.
     */
    fun createInterpreter(modelBuffer: ByteBuffer, allowGpu: Boolean): Pair<Interpreter, GpuDelegate?> {
        if (allowGpu) {
            var gpu: GpuDelegate? = null
            try {
                gpu = GpuDelegate()
                val interpreter = Interpreter(modelBuffer, Interpreter.Options().addDelegate(gpu))
                return Pair(interpreter, gpu)
            } catch (e: Throwable) {
                try { gpu?.close() } catch (_: Throwable) {}
            }
        }
        return Pair(Interpreter(modelBuffer, Interpreter.Options()), null)
    }

    /** Returns null when the interpreter matches the expected input/output contract, or an error message. */
    fun validateInterpreter(interpreter: Interpreter, kind: ModelKind): String? {
        if (interpreter.inputTensorCount < 1) return "Model has no input tensor"
        val input = interpreter.getInputTensor(0)
        val inShape = input.shape()
        if (inShape.size != 4 || inShape[0] != 1 || inShape[3] != 3 || inShape[1] <= 0 || inShape[2] <= 0) {
            return "Unsupported input shape ${inShape.contentToString()} (expected [1, H, W, 3])"
        }
        val inType = input.dataType()
        if (inType != DataType.FLOAT32 && inType != DataType.UINT8) {
            return "Unsupported input type $inType (expected FLOAT32 or UINT8)"
        }
        if (interpreter.outputTensorCount < 1) return "Model has no output tensor"
        val output = interpreter.getOutputTensor(0)
        if (output.dataType() != DataType.FLOAT32) {
            return "Unsupported output type ${output.dataType()} (expected FLOAT32)"
        }
        return when (kind) {
            ModelKind.DETECTOR -> YoloOutputParser.validationError(output.shape())
            ModelKind.CLASSIFIER ->
                if (output.numElements() != StageTwoClassifier.NUM_STATES) {
                    "Unsupported classifier output shape ${output.shape().contentToString()} (expected ${StageTwoClassifier.NUM_STATES} class scores)"
                } else null
        }
    }

    /** Validates a freshly imported model file before it replaces a working model. */
    fun validateModelFile(file: File, kind: ModelKind): String? {
        return try {
            val interpreter = Interpreter(mapFile(file), Interpreter.Options())
            try {
                validateInterpreter(interpreter, kind)
            } finally {
                interpreter.close()
            }
        } catch (e: Throwable) {
            "Not a valid TFLite model (${e.message ?: e.javaClass.simpleName})"
        }
    }
}
