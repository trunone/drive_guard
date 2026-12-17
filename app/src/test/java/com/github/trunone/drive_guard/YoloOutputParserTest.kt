package com.github.trunone.drive_guard

import android.graphics.RectF
import com.github.trunone.drive_guard.vision.DetectionLabels
import com.github.trunone.drive_guard.vision.StageTwoClassifier
import com.github.trunone.drive_guard.vision.TrafficLightDetection
import com.github.trunone.drive_guard.vision.TrafficLightState
import com.github.trunone.drive_guard.vision.YoloOutputFormat
import com.github.trunone.drive_guard.vision.YoloOutputParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class YoloOutputParserTest {

    private val labels = YoloOutputParser.DEFAULT_LABELS

    private fun config(imageW: Int = 960, imageH: Int = 1280, labels: List<String> = this.labels) =
        YoloOutputParser.Config(
            inputWidth = 640,
            inputHeight = 640,
            imageWidth = imageW,
            imageHeight = imageH,
            labels = labels
        )

    @Test
    fun testFormatDetection() {
        assertEquals(YoloOutputFormat.CHANNELS_FIRST, YoloOutputParser.formatFor(intArrayOf(1, 12, 8400)))
        assertEquals(YoloOutputFormat.CHANNELS_FIRST, YoloOutputParser.formatFor(intArrayOf(1, 84, 8400)))
        assertEquals(YoloOutputFormat.CHANNELS_FIRST, YoloOutputParser.formatFor(intArrayOf(1, 5, 8400)))
        assertEquals(YoloOutputFormat.CHANNELS_LAST, YoloOutputParser.formatFor(intArrayOf(1, 8400, 12)))
        assertEquals(YoloOutputFormat.NMS_BOXES, YoloOutputParser.formatFor(intArrayOf(1, 300, 6)))
        assertEquals(YoloOutputFormat.LEGACY_CX_CY_WH_5, YoloOutputParser.formatFor(intArrayOf(1, 8400, 5)))
        assertEquals(YoloOutputFormat.UNSUPPORTED, YoloOutputParser.formatFor(intArrayOf(1, 10)))
        assertEquals(YoloOutputFormat.UNSUPPORTED, YoloOutputParser.formatFor(intArrayOf(2, 12, 8400)))
        assertEquals(YoloOutputFormat.UNSUPPORTED, YoloOutputParser.formatFor(intArrayOf(1, 3, 300)))
        assertNull(YoloOutputParser.validationError(intArrayOf(1, 12, 8400)))
        assertTrue(YoloOutputParser.validationError(intArrayOf(1, 3, 300)) != null)
    }

    @Test
    fun testChannelsFirst_yolov8EightClasses_mapsLabelsAndScalesBoxes() {
        val shape = intArrayOf(1, 12, 3)
        val out = Array(12) { FloatArray(3) { 0.01f } }
        // anchor 0: traffic light (class 6), centre 320,320, w 64, h 128 in 640x640 input
        out[0][0] = 320f; out[1][0] = 320f; out[2][0] = 64f; out[3][0] = 128f; out[10][0] = 0.90f
        // anchor 1: car (class 2), centre 160,480, w 128, h 200
        out[0][1] = 160f; out[1][1] = 480f; out[2][1] = 128f; out[3][1] = 200f; out[6][1] = 0.80f
        // anchor 2: person below threshold
        out[0][2] = 300f; out[1][2] = 300f; out[2][2] = 50f; out[3][2] = 100f; out[4][2] = 0.30f

        val result = YoloOutputParser.parse(arrayOf(out), shape, config(imageW = 960, imageH = 1280))

        assertEquals(2, result.size)
        val tl = result[0]
        assertEquals("traffic light", tl.label)
        assertEquals(6, tl.classId)
        assertEquals(0.90f, tl.confidence, 0.001f)
        assertEquals(RectF(432f, 512f, 528f, 768f), tl.box)

        val car = result[1]
        assertEquals("car", car.label)
        assertEquals(2, car.classId)
        assertEquals(RectF(144f, 760f, 336f, 1160f), car.box)
    }

    @Test
    fun testChannelsLast_parsesBoxes() {
        val shape = intArrayOf(1, 3, 12)
        val out = Array(3) { FloatArray(12) { 0.01f } }
        // row 0: bus (class 4) centre 100,200 w 80 h 120
        out[0][0] = 100f; out[0][1] = 200f; out[0][2] = 80f; out[0][3] = 120f; out[0][8] = 0.77f
        // row 1: below threshold
        out[1][0] = 100f; out[1][1] = 200f; out[1][2] = 80f; out[1][3] = 120f; out[1][4] = 0.2f
        // row 2: stop sign (class 7)
        out[2][0] = 500f; out[2][1] = 500f; out[2][2] = 40f; out[2][3] = 40f; out[2][11] = 0.70f

        val result = YoloOutputParser.parse(arrayOf(out), shape, config(imageW = 640, imageH = 640))

        assertEquals(2, result.size)
        assertEquals("bus", result[0].label)
        assertEquals(RectF(60f, 140f, 140f, 260f), result[0].box)
        assertEquals("stop sign", result[1].label)
        assertEquals(7, result[1].classId)
    }

    @Test
    fun testNmsBoxes_parsesAndSuppressesSameClassOverlaps() {
        val shape = intArrayOf(1, 4, 6)
        val out = Array(4) { FloatArray(6) }
        // car 0.9
        out[0] = floatArrayOf(100f, 100f, 300f, 300f, 0.90f, 2f)
        // car 0.8 heavily overlapping -> suppressed
        out[1] = floatArrayOf(110f, 110f, 290f, 290f, 0.80f, 2f)
        // traffic light 0.7 same area but different class -> kept
        out[2] = floatArrayOf(120f, 120f, 280f, 280f, 0.70f, 6f)
        // person 0.4 below threshold -> dropped
        out[3] = floatArrayOf(0f, 0f, 10f, 10f, 0.40f, 0f)

        val result = YoloOutputParser.parse(arrayOf(out), shape, config(imageW = 640, imageH = 640))

        assertEquals(2, result.size)
        assertEquals("car", result[0].label)
        assertEquals(RectF(100f, 100f, 300f, 300f), result[0].box)
        assertEquals("traffic light", result[1].label)
        assertEquals(0.70f, result[1].confidence, 0.001f)
    }

    @Test
    fun testNmsNormalizedCoordinates() {
        val shape = intArrayOf(1, 1, 6)
        val out = Array(1) { floatArrayOf(0.1f, 0.1f, 0.3f, 0.5f, 0.9f, 0f) }

        val result = YoloOutputParser.parse(arrayOf(out), shape, config(imageW = 1280, imageH = 720))

        assertEquals(1, result.size)
        assertEquals("person", result[0].label)
        val box = result[0].box
        assertEquals(128f, box.left, 0.01f)
        assertEquals(72f, box.top, 0.01f)
        assertEquals(384f, box.right, 0.01f)
        assertEquals(360f, box.bottom, 0.01f)
    }

    @Test
    fun testLegacySingleClassBoxes_labelAsTrafficLight() {
        val shape = intArrayOf(1, 2, 5)
        val out = Array(2) { FloatArray(5) }
        out[0] = floatArrayOf(320f, 320f, 100f, 50f, 0.85f)
        out[1] = floatArrayOf(320f, 320f, 100f, 50f, 0.20f)

        val result = YoloOutputParser.parse(arrayOf(out), shape, config(imageW = 640, imageH = 640))

        assertEquals(1, result.size)
        assertEquals("traffic light", result[0].label)
        assertEquals(RectF(270f, 295f, 370f, 345f), result[0].box)
    }

    @Test
    fun testSingleClassRawHead_usesTrafficLightUnlessOneLabelProvided() {
        val shape = intArrayOf(1, 5, 10)
        val out = Array(5) { FloatArray(10) }
        out[0][0] = 320f; out[1][0] = 320f; out[2][0] = 60f; out[3][0] = 120f; out[4][0] = 0.9f

        val withDefaults = YoloOutputParser.parse(arrayOf(out), shape, config(imageW = 640, imageH = 640))
        assertEquals("traffic light", withDefaults.single().label)

        val withCustom = YoloOutputParser.parse(arrayOf(out), shape, config(imageW = 640, imageH = 640, labels = listOf("warning sign")))
        assertEquals("warning sign", withCustom.single().label)
    }

    @Test
    fun testUnsupportedShapeReturnsEmpty() {
        val out = Array(3) { FloatArray(2) }
        assertTrue(YoloOutputParser.parse(arrayOf(out), intArrayOf(1, 3, 2), config()).isEmpty())
    }

    @Test
    fun testNormalizeLabelSynonyms() {
        assertEquals("traffic light", DetectionLabels.normalize("traffic_light"))
        assertEquals("traffic light", DetectionLabels.normalize("Traffic-Signal"))
        assertEquals("person", DetectionLabels.normalize("pedestrian"))
        assertEquals("bicycle", DetectionLabels.normalize("cyclist"))
        assertEquals("motorcycle", DetectionLabels.normalize("motorbike"))
        assertEquals("car", DetectionLabels.normalize("sedan"))
        assertEquals("stop sign", DetectionLabels.normalize("stopsign"))
        assertEquals("truck", DetectionLabels.normalize("Lorry"))
    }

    @Test
    fun testIouAndNms() {
        val a = TrafficLightDetection(RectF(0f, 0f, 10f, 10f), 0.9f, 0, "car")
        val b = TrafficLightDetection(RectF(2f, 0f, 12f, 10f), 0.8f, 0, "car")
        // Intersection 8x10 = 80, union 100 + 100 - 80 = 120 -> IoU 0.667
        assertEquals(2f / 3f, YoloOutputParser.iou(a.box, b.box), 0.001f)
        val kept = YoloOutputParser.nms(listOf(b, a), 0.45f)
        assertEquals(1, kept.size)
        assertEquals(0.9f, kept[0].confidence, 0.0001f)
    }

    @Test
    fun testStageTwoSoftmaxAndStateMapping() {
        val logits = floatArrayOf(1f, 2f, 3f, 0f, -1f)
        val probs = StageTwoClassifier.toProbabilities(logits)
        assertEquals(1f, probs.sum(), 0.001f)
        val best = probs.indices.maxByOrNull { probs[it] }
        assertEquals(2, best)
        assertEquals(TrafficLightState.GREEN, StageTwoClassifier.stateForIndex(best!!))

        // Already-normalized probabilities stay unchanged
        val already = floatArrayOf(0.1f, 0.2f, 0.1f, 0.5f, 0.1f)
        val same = StageTwoClassifier.toProbabilities(already)
        assertEquals(0.5f, same[3], 0.0001f)
        assertEquals(TrafficLightState.LEFT_ARROW_GREEN, StageTwoClassifier.stateForIndex(3))
        assertEquals(TrafficLightState.RIGHT_ARROW_GREEN, StageTwoClassifier.stateForIndex(4))
        assertEquals(TrafficLightState.AMBER, StageTwoClassifier.stateForIndex(1))
        assertEquals(TrafficLightState.RED, StageTwoClassifier.stateForIndex(0))
    }
}
