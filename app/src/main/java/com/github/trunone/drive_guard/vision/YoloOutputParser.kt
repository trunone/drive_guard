package com.github.trunone.drive_guard.vision

import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min

enum class YoloOutputFormat {
    /** `[1, 4 + C, N]` — raw YOLOv8 head, channels first (most TFLite exports). */
    CHANNELS_FIRST,

    /** `[1, N, 4 + C]` — raw YOLOv8 head, channels last. */
    CHANNELS_LAST,

    /** `[1, N, 6]` — boxes already NMS-filtered: `x1, y1, x2, y2, score, classId`. */
    NMS_BOXES,

    /** `[1, N, 5]` — legacy single-class `cx, cy, w, h, score` boxes. */
    LEGACY_CX_CY_WH_5,

    UNSUPPORTED
}

/** Maps raw model class names onto the canonical labels used by the HUD and hazard analyzer. */
object DetectionLabels {
    private val synonyms = mapOf(
        "pedestrian" to "person",
        "people" to "person",
        "human" to "person",
        "bike" to "bicycle",
        "cyclist" to "bicycle",
        "motorbike" to "motorcycle",
        "motor cycle" to "motorcycle",
        "scooter" to "motorcycle",
        "trafficlight" to "traffic light",
        "traffic lights" to "traffic light",
        "traffic signal" to "traffic light",
        "traffic lamp" to "traffic light",
        "signal" to "traffic light",
        "tfl" to "traffic light",
        "stopsign" to "stop sign",
        "stop" to "stop sign",
        "automobile" to "car",
        "sedan" to "car",
        "suv" to "car",
        "vehicle" to "car",
        "lorry" to "truck"
    )

    fun normalize(raw: String): String {
        val cleaned = raw.trim().lowercase()
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("\\s+"), " ")
        return synonyms[cleaned] ?: cleaned
    }
}

/**
 * Pure (Android-framework-only) parser for YOLOv8 / TFLite object detection outputs.
 * Kept free of TFLite native calls so it can be unit-tested on the JVM.
 */
object YoloOutputParser {
    const val DEFAULT_CONFIDENCE_THRESHOLD = 0.65f
    const val DEFAULT_IOU_THRESHOLD = 0.45f
    const val DEFAULT_NUM_CLASSES = 8

    /** COCO-ordered class list matching the 8 classes listed in the README (see labels.txt override). */
    val DEFAULT_LABELS: List<String> = listOf(
        "person", "bicycle", "car", "motorcycle", "bus", "truck", "traffic light", "stop sign"
    )

    data class Config(
        val inputWidth: Int,
        val inputHeight: Int,
        val imageWidth: Int,
        val imageHeight: Int,
        val labels: List<String> = DEFAULT_LABELS,
        val confidenceThreshold: Float = DEFAULT_CONFIDENCE_THRESHOLD,
        val iouThreshold: Float = DEFAULT_IOU_THRESHOLD
    )

    fun formatFor(shape: IntArray): YoloOutputFormat {
        if (shape.size != 3 || shape[0] != 1) return YoloOutputFormat.UNSUPPORTED
        val d1 = shape[1]
        val d2 = shape[2]
        if (d1 <= 0 || d2 <= 0) return YoloOutputFormat.UNSUPPORTED
        // NMS / legacy single-class layouts: [1, N, 6] / [1, N, 5]
        if (d2 == 6) return YoloOutputFormat.NMS_BOXES
        if (d2 == 5) return YoloOutputFormat.LEGACY_CX_CY_WH_5
        // Raw single-class YOLOv8 head: [1, 5, N]
        if (d1 == 5 && d2 > 1) return YoloOutputFormat.CHANNELS_FIRST
        // Raw multi-class heads: the smaller dimension is the channel count (4 + classes <= 512)
        if (d1 in 5..512 && d2 > d1) return YoloOutputFormat.CHANNELS_FIRST
        if (d2 in 5..512 && d1 > d2) return YoloOutputFormat.CHANNELS_LAST
        // Degenerate shapes with fewer than 5 anchors
        if (d1 >= 5 && d2 < 5) return YoloOutputFormat.CHANNELS_FIRST
        if (d1 < 5 && d2 in 5..128) return YoloOutputFormat.CHANNELS_LAST
        return YoloOutputFormat.UNSUPPORTED
    }

    fun validationError(shape: IntArray): String? = when (formatFor(shape)) {
        YoloOutputFormat.UNSUPPORTED ->
            "Unsupported detector output shape ${shape.contentToString()}; expected [1, 4+C, N], [1, N, 4+C], [1, N, 6] or [1, N, 5]"
        else -> null
    }

    private data class RawBox(
        var cx: Float,
        var cy: Float,
        var w: Float,
        var h: Float,
        val score: Float,
        val classId: Int,
        val singleClass: Boolean
    )

    fun parse(raw: Array<Array<FloatArray>>, shape: IntArray, config: Config): List<TrafficLightDetection> {
        val format = formatFor(shape)
        if (format == YoloOutputFormat.UNSUPPORTED || raw.isEmpty()) return emptyList()
        val out = raw[0]
        val boxes = ArrayList<RawBox>()

        when (format) {
            YoloOutputFormat.CHANNELS_FIRST -> {
                val channels = shape[1]
                val anchors = shape[2]
                if (out.size < channels) return emptyList()
                for (i in 0 until anchors) {
                    val cx = out[0][i]
                    val cy = out[1][i]
                    val w = out[2][i]
                    val h = out[3][i]
                    var bestScore = -Float.MAX_VALUE
                    var bestClass = 0
                    for (c in 4 until channels) {
                        val s = out[c][i]
                        if (s > bestScore) { bestScore = s; bestClass = c - 4 }
                    }
                    if (bestScore > config.confidenceThreshold) {
                        boxes.add(RawBox(cx, cy, w, h, bestScore, bestClass, channels == 5))
                    }
                }
            }
            YoloOutputFormat.CHANNELS_LAST -> {
                val anchors = shape[1]
                val channels = shape[2]
                for (i in 0 until anchors) {
                    val row = out.getOrNull(i) ?: continue
                    if (row.size < channels) continue
                    val cx = row[0]
                    val cy = row[1]
                    val w = row[2]
                    val h = row[3]
                    var bestScore = -Float.MAX_VALUE
                    var bestClass = 0
                    for (c in 4 until channels) {
                        val s = row[c]
                        if (s > bestScore) { bestScore = s; bestClass = c - 4 }
                    }
                    if (bestScore > config.confidenceThreshold) {
                        boxes.add(RawBox(cx, cy, w, h, bestScore, bestClass, channels == 5))
                    }
                }
            }
            YoloOutputFormat.NMS_BOXES -> {
                for (row in out) {
                    if (row.size < 6) continue
                    val x1 = row[0]; val y1 = row[1]; val x2 = row[2]; val y2 = row[3]
                    val score = row[4]
                    val classId = row[5].toInt()
                    if (score > config.confidenceThreshold) {
                        boxes.add(RawBox((x1 + x2) / 2f, (y1 + y2) / 2f, x2 - x1, y2 - y1, score, classId, false))
                    }
                }
            }
            YoloOutputFormat.LEGACY_CX_CY_WH_5 -> {
                for (row in out) {
                    if (row.size < 5) continue
                    val score = row[4]
                    if (score > config.confidenceThreshold) {
                        boxes.add(RawBox(row[0], row[1], row[2], row[3], score, 0, true))
                    }
                }
            }
            YoloOutputFormat.UNSUPPORTED -> return emptyList()
        }

        val detections = ArrayList<TrafficLightDetection>(boxes.size)
        val w = config.imageWidth.toFloat()
        val h = config.imageHeight.toFloat()
        val scaleX = if (config.inputWidth > 0) w / config.inputWidth else 1f
        val scaleY = if (config.inputHeight > 0) h / config.inputHeight else 1f

        for (b in boxes) {
            if (b.w <= 0f || b.h <= 0f || b.w.isNaN() || b.h.isNaN()) continue
            val extent = max(b.cx + b.w / 2f, b.cy + b.h / 2f)
            val normalized = extent <= 1.5f && config.inputWidth > 2
            val left: Float
            val top: Float
            val right: Float
            val bottom: Float
            if (normalized) {
                left = (b.cx - b.w / 2f) * w
                top = (b.cy - b.h / 2f) * h
                right = (b.cx + b.w / 2f) * w
                bottom = (b.cy + b.h / 2f) * h
            } else {
                left = (b.cx - b.w / 2f) * scaleX
                top = (b.cy - b.h / 2f) * scaleY
                right = (b.cx + b.w / 2f) * scaleX
                bottom = (b.cy + b.h / 2f) * scaleY
            }
            val box = RectF(
                left.coerceIn(0f, w),
                top.coerceIn(0f, h),
                right.coerceIn(0f, w),
                bottom.coerceIn(0f, h)
            )
            if (box.width() <= 0f || box.height() <= 0f) continue
            detections.add(
                TrafficLightDetection(
                    box = box,
                    confidence = b.score,
                    classId = b.classId,
                    label = labelFor(b.classId, b.singleClass, config.labels)
                )
            )
        }

        return nms(detections, config.iouThreshold).sortedByDescending { it.confidence }
    }

    fun labelFor(classId: Int, singleClass: Boolean, labels: List<String>): String {
        if (singleClass && labels.size != 1) return "traffic light"
        val raw = labels.getOrNull(classId) ?: return "class_$classId"
        return DetectionLabels.normalize(raw)
    }

    fun iou(a: RectF, b: RectF): Float {
        val ix1 = max(a.left, b.left)
        val iy1 = max(a.top, b.top)
        val ix2 = min(a.right, b.right)
        val iy2 = min(a.bottom, b.bottom)
        val iw = (ix2 - ix1).coerceAtLeast(0f)
        val ih = (iy2 - iy1).coerceAtLeast(0f)
        val inter = iw * ih
        if (inter <= 0f) return 0f
        val union = a.width() * a.height() + b.width() * b.height() - inter
        return if (union > 0f) inter / union else 0f
    }

    /** Class-aware greedy non-maximum suppression. */
    fun nms(detections: List<TrafficLightDetection>, iouThreshold: Float): List<TrafficLightDetection> {
        if (detections.size <= 1) return detections.toList()
        val sorted = detections.sortedByDescending { it.confidence }
        val kept = ArrayList<TrafficLightDetection>(sorted.size)
        for (candidate in sorted) {
            val suppressed = kept.any { k ->
                k.classId == candidate.classId && iou(k.box, candidate.box) > iouThreshold
            }
            if (!suppressed) kept.add(candidate)
        }
        return kept
    }
}
