package com.github.trunone.drive_guard.ui.hud

import com.github.trunone.drive_guard.Hazard
import com.github.trunone.drive_guard.opendata.OpenDataConfig
import com.github.trunone.drive_guard.opendata.PlaceResult

data class ThresholdValues(
    val safeHeadwayS: Float = 2.0f,
    val critHeadwayS: Float = 1.0f,
    val critTtcS: Float = 2.5f,
    val critCooldownS: Int = 3,
    val warnCooldownS: Int = 6,
    val infoCooldownS: Int = 20
)

data class HudUiState(
    val visionEnabled: Boolean = false,
    val rtspMode: Boolean = false,
    val rtspConnected: Boolean = false,
    val rtspUrl: String = "",
    val gForceEnabled: Boolean = true,
    val modelsReady: Boolean = false,
    val modelError: String? = null,
    val cameraMessage: String? = null,
    val visionFps: Float = 0f,
    val thresholds: ThresholdValues = ThresholdValues(),
    val openDataConfig: OpenDataConfig = OpenDataConfig(),
    val activeAlerts: List<Hazard> = emptyList()
)

class HudActions(
    val setVisionEnabled: (Boolean) -> Unit = {},
    val setRtspMode: (Boolean) -> Unit = {},
    val updateRtspUrl: (String) -> Unit = {},
    val setRtspConnected: (Boolean) -> Unit = {},
    val setGForceEnabled: (Boolean) -> Unit = {},
    val importModel: () -> Unit = {},
    val calibrateGForce: () -> Unit = {},
    val resetGForcePeaks: () -> Unit = {},
    val setThresholds: (ThresholdValues) -> Unit = {},
    val setOpenDataConfig: (OpenDataConfig) -> Unit = {},
    val refreshOpenData: () -> Unit = {},
    val searchDestination: (String) -> Unit = {},
    val selectPlace: (PlaceResult) -> Unit = {},
    val clearRoute: () -> Unit = {},
    val retryRoute: () -> Unit = {}
)
