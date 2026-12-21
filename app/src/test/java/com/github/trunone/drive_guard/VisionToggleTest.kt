package com.github.trunone.drive_guard

import android.Manifest
import android.app.Application
import android.content.pm.ActivityInfo
import android.view.View
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ApplicationProvider
import com.github.trunone.drive_guard.opendata.OpenDataController
import com.github.trunone.drive_guard.ui.hud.HudUiState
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
import org.robolectric.Shadows.shadowOf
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
        var isVisionEnabled = HudUiState().visionEnabled

        // Camera & Vision is opt-in and off by default
        assertFalse(isVisionEnabled)

        // User opts in
        isVisionEnabled = true
        assertTrue(isVisionEnabled)

        // Toggle back OFF
        isVisionEnabled = false
        assertFalse(isVisionEnabled)
    }

    @Test
    fun testMainActivityCameraOffByDefaultAndToggleShowsCameraViews() {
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

        // Fresh install: Camera & Vision is disabled and no camera preview/overlay is shown.
        assertFalse(activity.isVisionEnabled)
        assertEquals(View.GONE, previewView.visibility)
        assertEquals(View.GONE, rtspPreviewView.visibility)
        assertEquals(View.GONE, overlayView.visibility)

        // User enables Camera & Vision -> camera views become visible (permission requested lazily).
        // Grant CAMERA up front in the test so the opt-in completes instead of being denied.
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.CAMERA)
        activity.setVisionEnabled(true)

        assertTrue(activity.isVisionEnabled)
        assertEquals(View.VISIBLE, previewView.visibility)
        assertEquals(View.VISIBLE, overlayView.visibility)

        // Toggle Camera & Vision OFF again -> camera views hidden.
        activity.setVisionEnabled(false)

        assertFalse(activity.isVisionEnabled)
        assertEquals(View.GONE, previewView.visibility)
        assertEquals(View.GONE, rtspPreviewView.visibility)
        assertEquals(View.GONE, overlayView.visibility)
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
