package com.github.trunone.drive_guard

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Size
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.SeekBar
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.github.trunone.drive_guard.data.AppDatabase
import com.github.trunone.drive_guard.data.TrafficLightRepository
import com.github.trunone.drive_guard.databinding.ActivityMainBinding
import com.github.trunone.drive_guard.sensor.GForceSensorManager
import com.github.trunone.drive_guard.service.LocationTrackingService
import com.github.trunone.drive_guard.ui.GForceMeterCard
import com.github.trunone.drive_guard.ui.TrafficLightDashboard
import com.github.trunone.drive_guard.ui.TrafficLightViewModel
import com.github.trunone.drive_guard.vision.StageOneDetector
import com.github.trunone.drive_guard.vision.StageTwoClassifier
import com.github.trunone.drive_guard.vision.TfliteModelLoader
import com.github.trunone.drive_guard.vision.TrafficLightVisionPipeline
import com.github.trunone.drive_guard.vision.TrafficLightVisionResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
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

class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding
    private lateinit var alerts: AlertManager
    private lateinit var speed: SpeedProvider
    private lateinit var gForceManager: GForceSensorManager
    private lateinit var prefs: SharedPreferences
    private var detector: HazardDetector? = null
    private var visionPipeline: TrafficLightVisionPipeline? = null
    private val analyzer = HazardAnalyzer()
    private val exec = Executors.newSingleThreadExecutor()
    private var lastTs = 0L
    private var fps = 0f
    private var speedStarted = false

    var isVisionEnabled = true
    private var isRtspMode = false
    private var rtspConnected = false
    private var rtspManager: RtspCameraManager? = null

    private val visionFlow = MutableSharedFlow<TrafficLightVisionResult>(replay = 1, extraBufferCapacity = 16)
    private var visionForwardJob: Job? = null
    private var modelLoadError: String? = null

    private val modelPickerLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { importModelFile(it) }
    }

    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        onInitialPermissionsResult(r)
    }

    private val cameraPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (isVisionEnabled && !isRtspMode) startCamera()
        } else {
            b.status.text = "Camera permission denied"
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
        loadPersistedSettings()
        setupThresholdSliders()
        setupRtspControls()
        setupVisionToggle()
        setupDrawerControls()
        setupModelManagement()
        setupTrafficDashboard()
        setupGForceMeter()
        tryInitializeModels()
        requestMissingPermissionsOrStart()
    }

    // ---------------------------------------------------------------------------------------------
    // Persistence
    // ---------------------------------------------------------------------------------------------

    private fun loadPersistedSettings() {
        isVisionEnabled = prefs.getBoolean(KEY_VISION_ENABLED, true)
        isRtspMode = prefs.getBoolean(KEY_RTSP_MODE, false)
        analyzer.safeHeadwayS = prefs.getFloat(KEY_SAFE_HEADWAY, analyzer.safeHeadwayS)
        analyzer.critHeadwayS = prefs.getFloat(KEY_CRIT_HEADWAY, analyzer.critHeadwayS)
        analyzer.critTtcS = prefs.getFloat(KEY_CRIT_TTC, analyzer.critTtcS)
        alerts.critCooldownMs = prefs.getLong(KEY_CRIT_COOLDOWN, alerts.critCooldownMs)
        alerts.warnCooldownMs = prefs.getLong(KEY_WARN_COOLDOWN, alerts.warnCooldownMs)
        alerts.infoCooldownMs = prefs.getLong(KEY_INFO_COOLDOWN, alerts.infoCooldownMs)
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
        val missing = ArrayList<String>()
        if (!hasCameraPermission()) missing.add(Manifest.permission.CAMERA)
        if (!hasFineLocation()) missing.add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (!hasCoarseLocation()) missing.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!hasNotificationPermission()) missing.add(Manifest.permission.POST_NOTIFICATIONS)
        if (missing.isEmpty()) {
            onPermissionsReady(hasCameraPermission(), hasFineLocation(), hasCoarseLocation())
        } else {
            perms.launch(missing.toTypedArray())
        }
    }

    private fun onInitialPermissionsResult(result: Map<String, Boolean>) {
        val fine = result[Manifest.permission.ACCESS_FINE_LOCATION] == true || hasFineLocation()
        val coarse = result[Manifest.permission.ACCESS_COARSE_LOCATION] == true || hasCoarseLocation() || fine
        val camera = result[Manifest.permission.CAMERA] == true || hasCameraPermission()
        onPermissionsReady(camera, fine, coarse)
    }

    private fun onPermissionsReady(cameraGranted: Boolean, fineGranted: Boolean, coarseGranted: Boolean) {
        if (fineGranted && !speedStarted) {
            try {
                speed.start()
                speedStarted = true
            } catch (e: SecurityException) {
                e.printStackTrace()
            }
        }
        if (coarseGranted) startLocationService()
        if (!isRtspMode && isVisionEnabled) {
            if (cameraGranted) startCamera() else b.status.text = "Camera permission required"
        }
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
        // (Re)start the camera for this activity instance: after a configuration change or process
        // recreation while backgrounded no permission callback fires, so onResume must bind it.
        if (isVisionEnabled && !isRtspMode) {
            if (hasCameraPermission()) startCamera() else if (b.status.text.isNullOrEmpty()) b.status.text = "Camera permission required"
        }
        updateModelBanner()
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
        visionForwardJob?.cancel()
        visionForwardJob = null
        // Close native interpreters after any in-flight frame has finished on the analysis thread.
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
        // Swiping the app away from recents finishes the activity: stop background GPS/MQTT tracking.
        // Configuration changes keep the foreground service alive for the recreated activity.
        if (isFinishing && !isChangingConfigurations) {
            stopService(Intent(this, LocationTrackingService::class.java))
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Model management
    // ---------------------------------------------------------------------------------------------

    private fun setupModelManagement() {
        b.btnImportModelBanner.setOnClickListener {
            modelPickerLauncher.launch(arrayOf("*/*"))
        }
        b.btnImportModelSettings.setOnClickListener {
            modelPickerLauncher.launch(arrayOf("*/*"))
        }
    }

    /** Loads (or reloads) both TFLite models and wires the 2-stage pipeline into the analyzer and HUD. */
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

        updateModelBanner()
        forwardVisionResults()
    }

    private fun updateModelBanner() {
        val missing = detector == null || visionPipeline == null
        if (missing) {
            if (isVisionEnabled) {
                val reason = modelLoadError?.let { " — $it" } ?: ""
                b.banner.text = "Models missing: import ${StageOneDetector.DEFAULT_MODEL_NAME} and " +
                    "${StageTwoClassifier.DEFAULT_MODEL_NAME} in Settings$reason"
                b.btnImportModelBanner.visibility = View.VISIBLE
                // Center the setup banner so the HUD control switches at the top stay visible.
                setBannerGravity(Gravity.CENTER)
                b.bannerCard.visibility = View.VISIBLE
            }
        } else {
            b.bannerCard.visibility = View.GONE
            b.btnImportModelBanner.visibility = View.GONE
        }
    }

    /** Model-setup banners sit in the centre; hazard alerts keep the upstream top-centre position. */
    private fun setBannerGravity(gravity: Int) {
        val lp = b.bannerCard.layoutParams as? FrameLayout.LayoutParams ?: return
        if (lp.gravity != gravity) {
            lp.gravity = gravity
            b.bannerCard.layoutParams = lp
        }
    }

    /** Forwards pipeline results (emitted on the analysis thread) into the dashboard's flow. */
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
    // UI setup
    // ---------------------------------------------------------------------------------------------

    private fun setupTrafficDashboard() {
        val db = AppDatabase.getInstance(applicationContext)
        val repository = TrafficLightRepository(db.trafficLightDao())
        val viewModel = TrafficLightViewModel(repository, visionFlow = visionFlow)
        b.trafficLightComposeView.setContent {
            TrafficLightDashboard(viewModel = viewModel)
        }
    }

    private fun setupGForceMeter() {
        b.gForceComposeView.setContent {
            val data by gForceManager.gForceData.collectAsState()
            GForceMeterCard(
                data = data,
                onCalibrate = { gForceManager.calibrateForwardOrientation() },
                onResetPeaks = { gForceManager.resetPeaks() }
            )
        }

        val gForceEnabled = prefs.getBoolean(KEY_GFORCE_ENABLED, true)
        b.toggleGForceSwitch.isChecked = gForceEnabled
        b.gForceComposeView.visibility = if (gForceEnabled) View.VISIBLE else View.GONE
        b.toggleGForceSwitch.setOnCheckedChangeListener { _, isChecked ->
            b.gForceComposeView.visibility = if (isChecked) View.VISIBLE else View.GONE
            prefs.edit().putBoolean(KEY_GFORCE_ENABLED, isChecked).apply()
        }
    }

    private fun setupDrawerControls() {
        b.btnToggleSettings.setOnClickListener {
            val isVisible = b.thresholdsScrollView.visibility == View.VISIBLE
            b.thresholdsScrollView.visibility = if (isVisible) View.GONE else View.VISIBLE
        }
    }

    private fun setupVisionToggle() {
        b.toggleVisionSwitch.isChecked = isVisionEnabled
        applyVisionEnabledUi(isVisionEnabled)
        b.toggleVisionSwitch.setOnCheckedChangeListener { _, isChecked ->
            isVisionEnabled = isChecked
            prefs.edit().putBoolean(KEY_VISION_ENABLED, isChecked).apply()
            applyVisionEnabledUi(isChecked)
            if (isChecked) {
                if (isRtspMode) {
                    if (rtspConnected) {
                        val parsedUrl = RtspUtils.parseRtspUrl(b.rtspUrlInput.text.toString())
                        if (parsedUrl != null) rtspManager?.start(parsedUrl)
                    }
                } else {
                    ensureCameraOrRequest()
                }
                updateModelBanner()
            }
        }
    }

    private fun applyVisionEnabledUi(enabled: Boolean) {
        if (!enabled) {
            b.overlay.clear()
            b.overlay.visibility = View.GONE
            b.preview.visibility = View.GONE
            b.rtspPreview.visibility = View.GONE
            b.bannerCard.visibility = View.GONE
            stopCameraX()
            rtspManager?.stop()
            b.status.text = "Vision functions disabled"
        } else {
            b.overlay.visibility = View.VISIBLE
            b.status.text = ""
            if (isRtspMode) {
                b.preview.visibility = View.GONE
                b.rtspPreview.visibility = View.VISIBLE
            } else {
                b.rtspPreview.visibility = View.GONE
                b.preview.visibility = View.VISIBLE
            }
        }
    }

    private fun ensureCameraOrRequest() {
        if (!isVisionEnabled || isRtspMode) return
        if (hasCameraPermission()) {
            startCamera()
        } else {
            b.status.text = "Camera permission required"
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun setupRtspControls() {
        val initialUrl = prefs.getString(KEY_RTSP_URL, DEFAULT_RTSP_URL) ?: DEFAULT_RTSP_URL
        b.rtspUrlInput.setText(initialUrl)

        rtspManager = RtspCameraManager(
            textureView = b.rtspPreview,
            executorService = exec,
            onFrameAvailable = ::processRtspFrame,
            onError = { errMsg ->
                runOnUiThread {
                    rtspConnected = false
                    b.rtspConnectBtn.text = "Connect"
                    toast(errMsg)
                }
            }
        )

        // Restore source mode
        b.toggleSourceBtn.text = if (isRtspMode) "Source: RTSP" else "Source: Camera"
        b.rtspInputContainer.visibility = if (isRtspMode) View.VISIBLE else View.GONE
        b.preview.visibility = if (isRtspMode) View.GONE else View.VISIBLE
        b.rtspPreview.visibility = if (isRtspMode && isVisionEnabled) View.VISIBLE else View.GONE
        if (isRtspMode) b.status.text = ""

        b.toggleSourceBtn.setOnClickListener {
            isRtspMode = !isRtspMode
            prefs.edit().putBoolean(KEY_RTSP_MODE, isRtspMode).apply()
            b.status.text = ""
            if (isRtspMode) {
                b.toggleSourceBtn.text = "Source: RTSP"
                b.preview.visibility = View.GONE
                if (isVisionEnabled) {
                    b.rtspPreview.visibility = View.VISIBLE
                }
                b.rtspInputContainer.visibility = View.VISIBLE
                stopCameraX()
            } else {
                b.toggleSourceBtn.text = "Source: Camera"
                b.rtspPreview.visibility = View.GONE
                b.rtspInputContainer.visibility = View.GONE
                rtspManager?.stop()
                rtspConnected = false
                b.rtspConnectBtn.text = "Connect"
                if (isVisionEnabled) {
                    b.preview.visibility = View.VISIBLE
                    ensureCameraOrRequest()
                }
            }
        }

        b.rtspConnectBtn.setOnClickListener {
            if (rtspConnected) {
                rtspManager?.stop()
                rtspConnected = false
                b.rtspConnectBtn.text = "Connect"
            } else {
                val input = b.rtspUrlInput.text.toString()
                val parsedUrl = RtspUtils.parseRtspUrl(input)
                if (parsedUrl == null) {
                    toast("Invalid RTSP URL/port. Format: host:port/path")
                } else {
                    b.rtspUrlInput.setText(parsedUrl)
                    prefs.edit().putString(KEY_RTSP_URL, parsedUrl).apply()
                    rtspConnected = true
                    b.rtspConnectBtn.text = "Disconnect"
                    rtspManager?.start(parsedUrl)
                }
            }
        }
    }

    private fun setupThresholdSliders() {
        b.safeHeadwaySeek.progress = (analyzer.safeHeadwayS * 10f).toInt()
        b.safeHeadwayLabel.text = "Safe Headway: %.1fs".format(analyzer.safeHeadwayS)
        b.safeHeadwaySeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val v = progress / 10f
                analyzer.safeHeadwayS = v
                b.safeHeadwayLabel.text = "Safe Headway: %.1fs".format(v)
                prefs.edit().putFloat(KEY_SAFE_HEADWAY, v).apply()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        b.critHeadwaySeek.progress = (analyzer.critHeadwayS * 10f).toInt()
        b.critHeadwayLabel.text = "Critical Headway: %.1fs".format(analyzer.critHeadwayS)
        b.critHeadwaySeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val v = progress / 10f
                analyzer.critHeadwayS = v
                b.critHeadwayLabel.text = "Critical Headway: %.1fs".format(v)
                prefs.edit().putFloat(KEY_CRIT_HEADWAY, v).apply()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        b.critTtcSeek.progress = (analyzer.critTtcS * 10f).toInt()
        b.critTtcLabel.text = "Critical TTC: %.1fs".format(analyzer.critTtcS)
        b.critTtcSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val v = progress / 10f
                analyzer.critTtcS = v
                b.critTtcLabel.text = "Critical TTC: %.1fs".format(v)
                prefs.edit().putFloat(KEY_CRIT_TTC, v).apply()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        b.critCooldownSeek.progress = (alerts.critCooldownMs / 1000L).toInt()
        b.critCooldownLabel.text = "Crit Cooldown: ${alerts.critCooldownMs / 1000L}s"
        b.critCooldownSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                alerts.critCooldownMs = progress * 1000L
                b.critCooldownLabel.text = "Crit Cooldown: ${progress}s"
                prefs.edit().putLong(KEY_CRIT_COOLDOWN, alerts.critCooldownMs).apply()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        b.warnCooldownSeek.progress = (alerts.warnCooldownMs / 1000L).toInt()
        b.warnCooldownLabel.text = "Warn Cooldown: ${alerts.warnCooldownMs / 1000L}s"
        b.warnCooldownSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                alerts.warnCooldownMs = progress * 1000L
                b.warnCooldownLabel.text = "Warn Cooldown: ${progress}s"
                prefs.edit().putLong(KEY_WARN_COOLDOWN, alerts.warnCooldownMs).apply()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        b.infoCooldownSeek.progress = (alerts.infoCooldownMs / 1000L).toInt()
        b.infoCooldownLabel.text = "Info Cooldown: ${alerts.infoCooldownMs / 1000L}s"
        b.infoCooldownSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                alerts.infoCooldownMs = progress * 1000L
                b.infoCooldownLabel.text = "Info Cooldown: ${progress}s"
                prefs.edit().putLong(KEY_INFO_COOLDOWN, alerts.infoCooldownMs).apply()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    // ---------------------------------------------------------------------------------------------
    // Camera / video pipeline
    // ---------------------------------------------------------------------------------------------

    private fun startCamera() {
        if (!isVisionEnabled || isRtspMode || !hasCameraPermission()) return
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (isDestroyed || isFinishing) return@addListener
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
                analyzer.hFovDeg = horizontalFov(cam) ?: 66f
                // Clear a stale permission/availability message from an earlier resume attempt.
                if (b.status.text.startsWith("Camera ")) b.status.text = ""
            } catch (e: Throwable) {
                b.status.text = "Camera unavailable: ${e.message ?: e.javaClass.simpleName}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun stopCameraX() {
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
            runOnUiThread {
                b.overlay.clear()
                if (detector != null && visionPipeline != null) b.bannerCard.visibility = View.GONE
            }
            return
        }
        val det = detector ?: return
        if (visionPipeline == null) return
        val now = SystemClock.elapsedRealtime()
        val spd = speed.current
        val dets = det.detect(bmp)
        val hazards = analyzer.analyze(bmp, dets, spd, now)
        alerts.handle(hazards)
        if (lastTs != 0L) fps = 0.9f * fps + 0.1f * (1000f / (now - lastTs).coerceAtLeast(1L))
        lastTs = now
        val res = FrameResult(dets, hazards, bmp.width, bmp.height)
        runOnUiThread { render(res, spd) }
    }

    private fun render(res: FrameResult, spd: Float?) {
        b.overlay.show(res)
        val top = res.hazards.firstOrNull()
        if (top == null) {
            b.bannerCard.visibility = View.GONE
        } else {
            setBannerGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            b.bannerCard.visibility = View.VISIBLE
            b.banner.text = top.message
            val bgDrawable = ContextCompat.getDrawable(this, R.drawable.bg_status_pill)?.mutate()
            val tintColor = when (top.severity) {
                Severity.CRITICAL -> 0xEEEF4444.toInt()
                Severity.WARNING -> 0xEEF59E0B.toInt()
                Severity.INFO -> 0xEE10B981.toInt()
            }
            bgDrawable?.setTint(tintColor)
            b.bannerCard.background = bgDrawable
        }
        val kmh = spd?.let { "%.0f km/h".format(it * 3.6f) } ?: "-- km/h"
        b.status.text = "$kmh  ·  ${"%.0f".format(fps)} fps"
    }
}
