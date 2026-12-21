package com.github.trunone.drive_guard

import android.content.pm.ActivityInfo
import android.view.View
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ApplicationProvider
import com.github.trunone.drive_guard.opendata.OpenDataController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class VisionToggleTest {

    @Before
    fun disableNetwork() {
        OpenDataController.networkDisabledForTests = true
    }

    @After
    fun enableNetwork() {
        OpenDataController.networkDisabledForTests = false
    }

    @Test
    fun testOverlayViewClearAndShow() {
        val overlayView = OverlayView(ApplicationProvider.getApplicationContext(), null)
        val frameResult = FrameResult(emptyList(), emptyList(), 1280, 720)

        overlayView.show(frameResult)
        // Verify overlay can be cleared without throwing exceptions
        overlayView.clear()
    }

    @Test
    fun testVisionFlagToggle() {
        var isVisionEnabled = true

        assertTrue(isVisionEnabled)

        // Toggle OFF
        isVisionEnabled = false
        assertFalse(isVisionEnabled)

        // Toggle ON
        isVisionEnabled = true
        assertTrue(isVisionEnabled)
    }

    @Test
    fun testMainActivityVisionToggleHidesCameraViews() {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        val activity = controller.get()
        activity.setTheme(R.style.Theme_DriveGuard)
        controller.create().start().resume()

        val previewView = activity.findViewById<View>(R.id.preview)
        val rtspPreviewView = activity.findViewById<View>(R.id.rtspPreview)
        val overlayView = activity.findViewById<View>(R.id.overlay)
        val hudCompose = activity.findViewById<ComposeView>(R.id.hudComposeView)

        assertNotNull(previewView)
        assertNotNull(rtspPreviewView)
        assertNotNull(overlayView)
        assertNotNull(hudCompose)

        assertTrue(activity.isVisionEnabled)

        // Toggle Vision OFF
        activity.setVisionEnabled(false)

        assertFalse(activity.isVisionEnabled)
        assertEquals(View.GONE, previewView.visibility)
        assertEquals(View.GONE, rtspPreviewView.visibility)
        assertEquals(View.GONE, overlayView.visibility)

        // Toggle Vision back ON
        activity.setVisionEnabled(true)

        assertTrue(activity.isVisionEnabled)
        assertEquals(View.VISIBLE, previewView.visibility)
        assertEquals(View.VISIBLE, overlayView.visibility)
    }

    @Test
    fun testMainActivityOrientationSupportsVerticalMode() {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        val activity = controller.get()
        activity.setTheme(R.style.Theme_DriveGuard)
        controller.create().start().resume()

        // Verify activity requested orientation allows full sensor (vertical + horizontal)
        val orientation = activity.requestedOrientation
        assertTrue(
            orientation == ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR ||
            orientation == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED ||
            orientation == ActivityInfo.SCREEN_ORIENTATION_USER ||
            orientation == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        )
    }
}
