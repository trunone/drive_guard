package com.github.trunone.drive_guard

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.location.Location
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Size
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.github.trunone.drive_guard.data.AppDatabase
import com.github.trunone.drive_guard.data.TrafficLightRepository
import com.github.trunone.drive_guard.databinding.ActivityMainBinding
import com.github.trunone.drive_guard.opendata.OpenDataAlertEngine
import com.github.trunone.drive_guard.opendata.OpenDataConfig
import com.github.trunone.drive_guard.opendata.OpenDataController
import com.github.trunone.drive_guard.sensor.GForceSensorManager
import com.github.trunone.drive_guard.service.LocationTrackingService
import com.github.trunone.drive_guard.ui.TrafficLightViewModel
import com.github.trunone.drive_guard.ui.hud.DriveGuardHud
import com.github.trunone.drive_guard.ui.hud.HudActions
import com.github.trunone.drive_guard.ui.hud.HudUiState
import com.github.trunone.drive_guard.ui.hud.ThresholdValues
import com.github.trunone.drive_guard.vision.StageOneDetector
import com.github.trunone.drive_guard.vision.StageTwoClassifier
import com.github.trunone.drive_guard.vision.TfliteModelLoader
import com.github.trunone.drive_guard.vision.TrafficLightVisionPipeline
import com.github.trunone.drive_guard.vision.TrafficLightVisionResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import kotlin.math.atan

private const val DEFAULT_RTSP_URL = "rtsp://192.168.0.1:554/livestream/12"
private const val PREFS_NAME = "driveguard_prefs"
private const val KEY_RTSP_URL = "saved_rtsp_url"
private const val KEY_VISION_ENABLED = "vision_enabled"
private const val KEY_GFORCE_ENABLED = "gforce_enabled"
private const val KEY_RTSP_MODE = "rtsp_mode"
private const val KEY_SAFE_HEADWAY = "safe_headway_s"
private const val KEY_CRIT_HEADWAY = "crit_headway_s"
private const val KEY_CRIT_TTC = "crit_ttc_s"
private const val KEY_CRIT_COOLDOWN = "crit_cooldown_ms"
private const val KEY_WARN_COOLDOWN = "warn_cooldown_ms"
private const val KEY_INFO_COOLDOWN = "info_cooldown_ms"
private const val KEY_OD_TRAFFIC = "od_traffic"
private const val KEY_OD_MATRIX = "od_matrix"
private const val KEY_OD_TRAVEL = "od_travel"
private const val KEY_OD_SIGNS = "od_signs"
private const val KEY_OD_CAMERAS = "od_cameras"
private const val KEY_OD_EV = "od_ev"
private const val KEY_OD_PARKING = "od_parking"
private const val KEY_OD_WEATHER = "od_weather"

class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding
    private lateinit var alerts: AlertManager
    private lateinit var speed: SpeedProvider
    private lateinit var gForceManager: GForceSensorManager
    private lateinit var prefs: SharedPreferences
    private lateinit var openDataController: OpenDataController
    private lateinit var trafficViewModel: TrafficLightViewModel
    private var detector: HazardDetector? = null
    private var visionPipeline: TrafficLightVisionPipeline? = null
    private val analyzer = HazardAnalyzer()
    private val exec = Executors.newSingleThreadExecutor()
    private var lastTs = 0L
    private var fps = 0f
    private var speedStarted = false
    private var cameraBound = false

    /** Camera & Vision is opt-in and off by default; the choice is remembered once enabled. */
    var isVisionEnabled = false
        private set
    private var isRtspMode = false
    private var rtspConnected = false
    private var rtspManager: RtspCameraManager? = null
    private var gForceEnabled = true
    private var rtspUrl = DEFAULT_RTSP_URL
    private var openDataConfig = OpenDataConfig()

    private val visionFlow = MutableSharedFlow<TrafficLightVisionResult>(replay = 1, extraBufferCapacity = 16)
    private var visionForwardJob: Job? = null
    private var modelLoadError: String? = null

    private val hudState = MutableStateFlow(HudUiState())
    private val alertEngine = OpenDataAlertEngine()
    @Volatile
    private var latestVisionHazards: List<Hazard> = emptyList()
    private var lastFpsPublishedAt = 0L
    private var lastLocation: Location? = null

    private val modelPickerLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { importModelFile(it) }
    }

    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        onInitialPermissionsResult(r)
    }

    private val cameraPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            hudState.update { it.copy(cameraMessage = null) }
            if (isVisionEnabled && !isRtspMode) startCamera()
        } else {
            // Without camera permission Camera & Vision cannot run; fall back to off (map stage)
            // and keep a message for the camera-off card and Settings.
            if (isVisionEnabled) setVisionEnabled(false)
            hudState.update { it.copy(cameraMessage = "Camera permission denied — allow camera access for DriveGuard in system settings") }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.preview.scaleType = PreviewView.ScaleType.FIT_CENTER
        alerts = AlertManager(this)
        speed = SpeedProvider(this)
        gForceManager = GForceSensorManager(this)
        openDataController = OpenDataController(this)
        loadPersistedSettings()
        hudState.value = HudUiState(
            visionEnabled = isVisionEnabled,
            rtspMode = isRtspMode,
            rtspConnected = false,
            rtspUrl = rtspUrl,
            gForceEnabled = gForceEnabled,
            thresholds = currentThresholds(),
            openDataConfig = openDataConfig
        )
        setupRtspManager()
        setupTrafficDashboard()
        setupHud()
        observeLocationAndData()
        applyVisionUi(isVisionEnabled)
        tryInitializeModels()
        openDataController.setConfig(openDataConfig)
        openDataController.start()
        requestMissingPermissionsOrStart()
    }

    // ---------------------------------------------------------------------------------------------
    // Persistence
    // ---------------------------------------------------------------------------------------------

    private fun currentThresholds() = ThresholdValues(
        safeHeadwayS = analyzer.safeHeadwayS,
        critHeadwayS = analyzer.critHeadwayS,
        critTtcS = analyzer.critTtcS,
        critCooldownS = (alerts.critCooldownMs / 1000L).toInt(),
        warnCooldownS = (alerts.warnCooldownMs / 1000L).toInt(),
        infoCooldownS = (alerts.infoCooldownMs / 1000L).toInt()
    )

    private fun loadPersistedSettings() {
        isVisionEnabled = prefs.getBoolean(KEY_VISION_ENABLED, false)
        isRtspMode = prefs.getBoolean(KEY_RTSP_MODE, false)
        gForceEnabled = prefs.getBoolean(KEY_GFORCE_ENABLED, true)
        rtspUrl = prefs.getString(KEY_RTSP_URL, DEFAULT_RTSP_URL) ?: DEFAULT_RTSP_URL
        analyzer.safeHeadwayS = prefs.getFloat(KEY_SAFE_HEADWAY, analyzer.safeHeadwayS)
        analyzer.critHeadwayS = prefs.getFloat(KEY_CRIT_HEADWAY, analyzer.critHeadwayS)
        analyzer.critTtcS = prefs.getFloat(KEY_CRIT_TTC, analyzer.critTtcS)
        alerts.critCooldownMs = prefs.getLong(KEY_CRIT_COOLDOWN, alerts.critCooldownMs)
        alerts.warnCooldownMs = prefs.getLong(KEY_WARN_COOLDOWN, alerts.warnCooldownMs)
        alerts.infoCooldownMs = prefs.getLong(KEY_INFO_COOLDOWN, alerts.infoCooldownMs)
        openDataConfig = OpenDataConfig(
            trafficEnabled = prefs.getBoolean(KEY_OD_TRAFFIC, true),
            matrixSignsEnabled = prefs.getBoolean(KEY_OD_MATRIX, true),
            travelTimesEnabled = prefs.getBoolean(KEY_OD_TRAVEL, true),
            speedSignsEnabled = prefs.getBoolean(KEY_OD_SIGNS, true),
            speedCamerasEnabled = prefs.getBoolean(KEY_OD_CAMERAS, true),
            evChargersEnabled = prefs.getBoolean(KEY_OD_EV, true),
            parkingEnabled = prefs.getBoolean(KEY_OD_PARKING, true),
            weatherEnabled = prefs.getBoolean(KEY_OD_WEATHER, true)
        )
    }

    // ---------------------------------------------------------------------------------------------
    // HUD wiring
    // ---------------------------------------------------------------------------------------------

    private fun setupTrafficDashboard() {
        val db = AppDatabase.getInstance(applicationContext)
        val repository = TrafficLightRepository(db.trafficLightDao())
        trafficViewModel = TrafficLightViewModel(repository, visionFlow = visionFlow)
    }

    private fun setupHud() {
        val actions = HudActions(
            setVisionEnabled = ::setVisionEnabled,
            setRtspMode = ::setRtspMode,
            updateRtspUrl = { url ->
                rtspUrl = url
                hudState.update { it.copy(rtspUrl = url) }
            },
            setRtspConnected = ::setRtspConnected,
            setGForceEnabled = ::setGForceEnabled,
            importModel = { modelPickerLauncher.launch(arrayOf("*/*")) },
            calibrateGForce = { gForceManager.calibrateForwardOrientation() },
            resetGForcePeaks = { gForceManager.resetPeaks() },
            setThresholds = ::applyThresholds,
            setOpenDataConfig = ::applyOpenDataConfig,
            refreshOpenData = {
                openDataController.refreshNow()
                toast("Refreshing open data…")
            },
            searchDestination = { openDataController.searchDestination(it) },
            selectPlace = { openDataController.selectPlace(it) },
            clearRoute = { openDataController.clearRoute() },
            retryRoute = { openDataController.retryRoute() }
        )
        b.hudComposeView.setContent {
            DriveGuardHud(
                hudStateFlow = hudState,
                openDataFlow = openDataController.state,
                gForceFlow = gForceManager.gForceData,
                trafficLightViewModel = trafficViewModel,
                actions = actions
            )
        }
    }

    private fun observeLocationAndData() {
        lifecycleScope.launch {
            LocationTrackingService.locationFlow.filterNotNull().collect { loc -> onLocationUpdate(loc) }
        }
        lifecycleScope.launch {
            openDataController.state.collect { refreshAlerts() }
        }
    }

    private fun onLocationUpdate(loc: Location) {
        lastLocation = loc
        val speedMps = if (loc.hasSpeed()) loc.speed else speed.current
        openDataController.onLocation(loc.latitude, loc.longitude, speedMps, loc.bearing, loc.hasBearing())
    }

    /** Recomputes the combined alert list (vision hazards + open-data proximity alerts) and speaks new ones. */
    private fun refreshAlerts() {
        val snap = openDataController.state.value
        val combined = (latestVisionHazards + alertEngine.activeAlerts(snap))
            .sortedByDescending { it.severity.ordinal }
        if (hudState.value.activeAlerts != combined) {
            hudState.update { it.copy(activeAlerts = combined) }
        }
        val fresh = alertEngine.newAlerts(snap, SystemClock.elapsedRealtime())
        if (fresh.isNotEmpty()) alerts.handle(fresh)
    }

    // ---------------------------------------------------------------------------------------------
    // Settings actions
    // ---------------------------------------------------------------------------------------------

    private fun applyThresholds(t: ThresholdValues) {
        analyzer.safeHeadwayS = t.safeHeadwayS
        analyzer.critHeadwayS = t.critHeadwayS
        analyzer.critTtcS = t.critTtcS
        alerts.critCooldownMs = t.critCooldownS * 1000L
        alerts.warnCooldownMs = t.warnCooldownS * 1000L
        alerts.infoCooldownMs = t.infoCooldownS * 1000L
        prefs.edit()
            .putFloat(KEY_SAFE_HEADWAY, t.safeHeadwayS)
            .putFloat(KEY_CRIT_HEADWAY, t.critHeadwayS)
            .putFloat(KEY_CRIT_TTC, t.critTtcS)
            .putLong(KEY_CRIT_COOLDOWN, alerts.critCooldownMs)
            .putLong(KEY_WARN_COOLDOWN, alerts.warnCooldownMs)
            .putLong(KEY_INFO_COOLDOWN, alerts.infoCooldownMs)
            .apply()
        hudState.update { it.copy(thresholds = t) }
    }

    private fun applyOpenDataConfig(cfg: OpenDataConfig) {
        openDataConfig = cfg
        prefs.edit()
            .putBoolean(KEY_OD_TRAFFIC, cfg.trafficEnabled)
            .putBoolean(KEY_OD_MATRIX, cfg.matrixSignsEnabled)
            .putBoolean(KEY_OD_TRAVEL, cfg.travelTimesEnabled)
            .putBoolean(KEY_OD_SIGNS, cfg.speedSignsEnabled)
            .putBoolean(KEY_OD_CAMERAS, cfg.speedCamerasEnabled)
            .putBoolean(KEY_OD_EV, cfg.evChargersEnabled)
            .putBoolean(KEY_OD_PARKING, cfg.parkingEnabled)
            .putBoolean(KEY_OD_WEATHER, cfg.weatherEnabled)
            .apply()
        openDataController.setConfig(cfg)
        hudState.update { it.copy(openDataConfig = cfg) }
    }

    private fun setGForceEnabled(enabled: Boolean) {
        gForceEnabled = enabled
        prefs.edit().putBoolean(KEY_GFORCE_ENABLED, enabled).apply()
        hudState.update { it.copy(gForceEnabled = enabled) }
    }

    internal fun setVisionEnabled(enabled: Boolean) {
        if (isVisionEnabled == enabled) return
        isVisionEnabled = enabled
        prefs.edit().putBoolean(KEY_VISION_ENABLED, enabled).apply()
        hudState.update { it.copy(visionEnabled = enabled, cameraMessage = if (enabled) it.cameraMessage else null) }
        applyVisionUi(enabled)
        if (enabled) {
            if (isRtspMode) {
                if (rtspConnected) {
                    val parsed = RtspUtils.parseRtspUrl(rtspUrl)
                    if (parsed != null) rtspManager?.start(parsed)
                }
            } else {
                ensureCameraOrRequest()
            }
        } else {
            latestVisionHazards = emptyList()
            refreshAlerts()
        }
    }

    private fun applyVisionUi(enabled: Boolean) {
        if (!enabled) {
            b.overlay.clear()
            b.overlay.visibility = View.GONE
            b.preview.visibility = View.GONE
            b.rtspPreview.visibility = View.GONE
            stopCameraX()
            rtspManager?.stop()
        } else {
            b.overlay.visibility = View.VISIBLE
            if (isRtspMode) {
                b.preview.visibility = View.GONE
                b.rtspPreview.visibility = View.VISIBLE
            } else {
                b.rtspPreview.visibility = View.GONE
                b.preview.visibility = View.VISIBLE
            }
        }
    }

    private fun setRtspMode(mode: Boolean) {
        if (isRtspMode == mode) return
        isRtspMode = mode
        prefs.edit().putBoolean(KEY_RTSP_MODE, mode).apply()
        hudState.update { it.copy(rtspMode = mode) }
        if (mode) {
            b.preview.visibility = View.GONE
            if (isVisionEnabled) b.rtspPreview.visibility = View.VISIBLE
            stopCameraX()
        } else {
            b.rtspPreview.visibility = View.GONE
            rtspManager?.stop()
            rtspConnected = false
            hudState.update { it.copy(rtspConnected = false) }
            if (isVisionEnabled) {
                b.preview.visibility = View.VISIBLE
                ensureCameraOrRequest()
            }
        }
    }

    private fun setRtspConnected(connect: Boolean) {
        if (connect) {
            val parsed = RtspUtils.parseRtspUrl(rtspUrl)
            if (parsed == null) {
                toast("Invalid RTSP URL/port. Format: host:port/path")
                return
            }
            rtspUrl = parsed
            prefs.edit().putString(KEY_RTSP_URL, parsed).apply()
            rtspConnected = true
            hudState.update { it.copy(rtspConnected = true, rtspUrl = parsed, cameraMessage = null) }
            if (!isRtspMode) setRtspMode(true)
            if (isVisionEnabled) rtspManager?.start(parsed)
        } else {
            rtspManager?.stop()
            rtspConnected = false
            hudState.update { it.copy(rtspConnected = false) }
        }
    }

    private fun setupRtspManager() {
        rtspManager = RtspCameraManager(
            textureView = b.rtspPreview,
            executorService = exec,
            onFrameAvailable = ::processRtspFrame,
            onError = { errMsg ->
                runOnUiThread {
                    rtspConnected = false
                    hudState.update { it.copy(rtspConnected = false, cameraMessage = errMsg) }
                    toast(errMsg)
                }
            }
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Permissions & lifecycle
    // ---------------------------------------------------------------------------------------------

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun hasFineLocation() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasCoarseLocation() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasNotificationPermission() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun requestMissingPermissionsOrStart() {
        // Camera permission is intentionally NOT requested at startup: Camera & Vision is off by
        // default and the camera permission is requested lazily when the user enables it.
        val missing = ArrayList<String>()
        if (!hasFineLocation()) missing.add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (!hasCoarseLocation()) missing.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!hasNotificationPermission()) missing.add(Manifest.permission.POST_NOTIFICATIONS)
        if (missing.isEmpty()) {
            onPermissionsReady(hasFineLocation(), hasCoarseLocation())
        } else {
            perms.launch(missing.toTypedArray())
        }
    }

    private fun onInitialPermissionsResult(result: Map<String, Boolean>) {
        val fine = result[Manifest.permission.ACCESS_FINE_LOCATION] == true || hasFineLocation()
        val coarse = result[Manifest.permission.ACCESS_COARSE_LOCATION] == true || hasCoarseLocation() || fine
        onPermissionsReady(fine, coarse)
    }

    private fun onPermissionsReady(fineGranted: Boolean, coarseGranted: Boolean) {
        if (fineGranted && !speedStarted) {
            try {
                speed.start()
                speedStarted = true
            } catch (e: SecurityException) {
                e.printStackTrace()
            }
        }
        if (coarseGranted) startLocationService()
        // Camera is only started when Camera & Vision has been enabled by the user.
        if (!isRtspMode && isVisionEnabled) ensureCameraOrRequest()
    }

    private fun startLocationService() {
        try {
            ContextCompat.startForegroundService(this, Intent(this, LocationTrackingService::class.java))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onResume() {
        super.onResume()
        gForceManager.start()
        if (hasFineLocation() && !speedStarted) {
            try {
                speed.start()
                speedStarted = true
            } catch (e: SecurityException) {
                e.printStackTrace()
            }
        }
        if (hasCoarseLocation() || hasFineLocation()) startLocationService()
        if (isVisionEnabled && !isRtspMode) {
            if (hasCameraPermission()) startCamera() else ensureCameraOrRequest()
        }
    }

    override fun onPause() {
        super.onPause()
        gForceManager.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        rtspManager?.stop()
        if (speedStarted) {
            try {
                speed.stop()
            } catch (_: Exception) {
            }
            speedStarted = false
        }
        alerts.shutdown()
        openDataController.shutdown()
        visionForwardJob?.cancel()
        visionForwardJob = null
        exec.execute {
            try {
                visionPipeline?.close()
            } catch (_: Throwable) {
            }
        }
        visionPipeline = null
        detector = null
        analyzer.visionPipeline = null
        exec.shutdown()
        if (isFinishing && !isChangingConfigurations) {
            stopService(Intent(this, LocationTrackingService::class.java))
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Models
    // ---------------------------------------------------------------------------------------------

    private fun tryInitializeModels() {
        visionForwardJob?.cancel()
        visionForwardJob = null
        try {
            visionPipeline?.close()
        } catch (_: Throwable) {
        }
        visionPipeline = null
        detector = null
        analyzer.visionPipeline = null
        modelLoadError = null

        try {
            val stageOne = StageOneDetector(this, StageOneDetector.DEFAULT_MODEL_NAME)
            try {
                val stageTwo = StageTwoClassifier(this, StageTwoClassifier.DEFAULT_MODEL_NAME)
                val pipeline = TrafficLightVisionPipeline(stageOne, stageTwo)
                detector = HazardDetector(stageOne)
                visionPipeline = pipeline
                analyzer.visionPipeline = pipeline
            } catch (e: Throwable) {
                try {
                    stageOne.close()
                } catch (_: Throwable) {
                }
                throw e
            }
        } catch (e: Throwable) {
            modelLoadError = e.message ?: e.javaClass.simpleName
            visionPipeline = null
            detector = null
            analyzer.visionPipeline = null
        }

        val ready = detector != null && visionPipeline != null
        hudState.update { it.copy(modelsReady = ready, modelError = modelLoadError) }
        forwardVisionResults()
        refreshAlerts()
    }

    private fun forwardVisionResults() {
        visionForwardJob?.cancel()
        val pipeline = visionPipeline ?: return
        visionForwardJob = lifecycleScope.launch {
            pipeline.visionResultFlow.collect { result ->
                try {
                    visionFlow.emit(result)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun importModelFile(uri: android.net.Uri) {
        var tempFile: File? = null
        try {
            val fileName = getFileNameFromUri(uri)
            if (fileName == null) {
                toast("Failed to import: unknown file name")
                return
            }
            val targetName: String
            val kind: TfliteModelLoader.ModelKind?
            when {
                fileName.endsWith(".txt", ignoreCase = true) && fileName.contains("label", ignoreCase = true) -> {
                    targetName = StageOneDetector.LABELS_FILE_NAME
                    kind = null
                }
                fileName.contains("classifier", ignoreCase = true) || fileName.contains("state", ignoreCase = true) -> {
                    targetName = StageTwoClassifier.DEFAULT_MODEL_NAME
                    kind = TfliteModelLoader.ModelKind.CLASSIFIER
                }
                else -> {
                    targetName = StageOneDetector.DEFAULT_MODEL_NAME
                    kind = TfliteModelLoader.ModelKind.DETECTOR
                }
            }

            tempFile = File(cacheDir, "import_${System.currentTimeMillis()}")
            val input = contentResolver.openInputStream(uri)
            if (input == null) {
                toast("Failed to import: cannot open file")
                return
            }
            input.use { src -> FileOutputStream(tempFile).use { dst -> src.copyTo(dst) } }
            if (tempFile.length() == 0L) {
                toast("Failed to import: file is empty")
                return
            }

            if (kind == null) {
                val labels = StageOneDetector.parseLabels(tempFile.readText())
                if (labels == null) {
                    toast("Failed to import labels: file contains no class names")
                    return
                }
            } else {
                val error = TfliteModelLoader.validateModelFile(tempFile, kind)
                if (error != null) {
                    val what = if (kind == TfliteModelLoader.ModelKind.DETECTOR) "detector" else "classifier"
                    toast("Invalid $what model: $error")
                    return
                }
            }

            val destFile = File(filesDir, targetName)
            if (destFile.exists()) destFile.delete()
            if (!tempFile.renameTo(destFile)) {
                tempFile.copyTo(destFile, overwrite = true)
            }
            tempFile = null
            toast("Successfully imported $targetName")
            tryInitializeModels()
        } catch (e: Exception) {
            toast("Failed to import model: ${e.message}")
        } finally {
            tempFile?.delete()
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun getFileNameFromUri(uri: android.net.Uri): String? {
        var result: String? = null
        if (uri.scheme == "content") {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (index != -1) {
                        result = cursor.getString(index)
                    }
                }
            }
        }
        if (result == null) {
            result = uri.path
            val cut = result?.lastIndexOf('/') ?: -1
            if (cut != -1) {
                result = result?.substring(cut + 1)
            }
        }
        return result
    }

    // ---------------------------------------------------------------------------------------------
    // Camera / video pipeline
    // ---------------------------------------------------------------------------------------------

    private fun ensureCameraOrRequest() {
        if (!isVisionEnabled || isRtspMode) return
        if (hasCameraPermission()) {
            startCamera()
        } else {
            hudState.update { it.copy(cameraMessage = "Camera permission required") }
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        if (!isVisionEnabled || isRtspMode || !hasCameraPermission() || cameraBound) return
        val future = try {
            ProcessCameraProvider.getInstance(this)
        } catch (e: Throwable) {
            hudState.update { it.copy(cameraMessage = "Camera unavailable: ${e.message ?: e.javaClass.simpleName}") }
            return
        }
        future.addListener({
            if (isDestroyed || isFinishing || !isVisionEnabled || isRtspMode || cameraBound) return@addListener
            try {
                val provider = future.get()
                val ratio = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
                val preview = Preview.Builder()
                    .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio).build())
                    .build().also { it.setSurfaceProvider(b.preview.surfaceProvider) }
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(
                        ResolutionSelector.Builder().setAspectRatioStrategy(ratio)
                            .setResolutionStrategy(
                                ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                            ).build()
                    )
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build().also { it.setAnalyzer(exec, ::analyze) }
                provider.unbindAll()
                val cam = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                cameraBound = true
                analyzer.hFovDeg = horizontalFov(cam) ?: 66f
                hudState.update { it.copy(cameraMessage = null) }
            } catch (e: Throwable) {
                hudState.update { it.copy(cameraMessage = "Camera unavailable: ${e.message ?: e.javaClass.simpleName}") }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun stopCameraX() {
        cameraBound = false
        try {
            val future = ProcessCameraProvider.getInstance(this)
            future.addListener({
                try {
                    future.get().unbindAll()
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }, ContextCompat.getMainExecutor(this))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun horizontalFov(cam: Camera): Float? = try {
        val info = Camera2CameraInfo.from(cam.cameraInfo)
        val focal = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        val sensor = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        if (focal != null && sensor != null)
            Math.toDegrees(2.0 * atan((sensor.width / (2f * focal)).toDouble())).toFloat()
        else null
    } catch (e: Exception) {
        null
    }

    private fun analyze(img: ImageProxy) {
        try {
            if (isRtspMode) return
            val raw = img.toBitmap()
            val rot = img.imageInfo.rotationDegrees
            val bmp = if (rot == 0) raw else {
                val rotated = Bitmap.createBitmap(
                    raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(rot.toFloat()) }, true
                )
                if (rotated != raw) raw.recycle()
                rotated
            }
            try {
                processBitmap(bmp)
            } finally {
                if (bmp != raw) bmp.recycle()
                raw.recycle()
            }
        } finally {
            img.close()
        }
    }

    private fun processRtspFrame(bmp: Bitmap) {
        if (!isRtspMode) return
        processBitmap(bmp)
    }

    private fun processBitmap(bmp: Bitmap) {
        if (!isVisionEnabled) {
            runOnUiThread { b.overlay.clear() }
            return
        }
        val det = detector ?: return
        if (visionPipeline == null) return
        val now = SystemClock.elapsedRealtime()
        val spd = speed.current
        val dets = det.detect(bmp)
        val hazards = analyzer.analyze(bmp, dets, spd, now)
        if (lastTs != 0L) fps = 0.9f * fps + 0.1f * (1000f / (now - lastTs).coerceAtLeast(1L))
        lastTs = now
        val res = FrameResult(dets, hazards, bmp.width, bmp.height)
        runOnUiThread { render(res) }
    }

    private fun render(res: FrameResult) {
        if (!isVisionEnabled) {
            b.overlay.clear()
            return
        }
        b.overlay.show(res)
        latestVisionHazards = res.hazards
        if (res.hazards.isNotEmpty()) alerts.handle(res.hazards)
        refreshAlerts()
        val now = SystemClock.elapsedRealtime()
        if (now - lastFpsPublishedAt >= 1500L) {
            lastFpsPublishedAt = now
            hudState.update { it.copy(visionFps = fps) }
        }
    }
}
