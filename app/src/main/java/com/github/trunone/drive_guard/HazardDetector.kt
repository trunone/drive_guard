package com.github.trunone.drive_guard

import android.graphics.Bitmap
import com.github.trunone.drive_guard.vision.DetectionLabels
import com.github.trunone.drive_guard.vision.StageOneDetector

/**
 * Object detector using StageOneDetector (YOLOv8). Runs synchronously on the analysis thread.
 * Keeps the model's real class labels (normalized to the canonical names used by the HUD and
 * [HazardAnalyzer]) and drops classes that are not relevant for driver alerts.
 */
class HazardDetector(private val stageOneDetector: StageOneDetector) : AutoCloseable {

    fun detect(bmp: Bitmap): List<Det> =
        stageOneDetector.detectAll(bmp).mapNotNull { detection ->
            val label = DetectionLabels.normalize(detection.label.ifEmpty { "traffic light" })
            if (label in RELEVANT) Det(label, detection.confidence, detection.box) else null
        }

    override fun close() = stageOneDetector.close()

    companion object {
        const val MODEL = StageOneDetector.DEFAULT_MODEL_NAME
        val RELEVANT = setOf("person", "bicycle", "car", "motorcycle", "bus", "truck", "traffic light", "stop sign")
    }
}
