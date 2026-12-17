package com.github.trunone.drive_guard.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.github.trunone.drive_guard.data.AppDatabase
import com.github.trunone.drive_guard.data.TrafficLightRepository
import com.github.trunone.drive_guard.mqtt.MqttBrokerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service emitting high-accuracy GPS updates via Kotlin StateFlow, evaluating regional
 * boundary crossings, and dynamically driving MQTT broker subscriptions.
 *
 * Uses the platform [LocationManager] (GPS + network providers) instead of Google Play Services so
 * it also works on devices without GMS; the foreground notification carries a Stop action.
 */
class LocationTrackingService : Service() {

    private val binder = LocalBinder()
    private lateinit var locationManager: LocationManager
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var mqttBrokerManager: MqttBrokerManager? = null
    private var lastBoundaryLocation: Location? = null
    private var trackingStarted = false

    private val platformListener = LocationListener { location -> onLocationUpdate(location) }

    inner class LocalBinder : Binder() {
        fun getService(): LocationTrackingService = this@LocationTrackingService
    }

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        // Initialize database, repository and MQTT Broker Manager
        val db = AppDatabase.getInstance(applicationContext)
        val repository = TrafficLightRepository(db.trafficLightDao())
        val brokerManager = MqttBrokerManager(repository)
        mqttBrokerManager = brokerManager
        brokerManager.connect()

        // Observe region boundary updates to adjust MQTT subscriptions dynamically
        serviceScope.launch {
            regionTagFlow.filterNotNull().collect { regionTag ->
                brokerManager.updateRegionSubscription(regionTag)
            }
        }

        // Periodically purge cached signal states that are no longer refreshed by the broker
        serviceScope.launch {
            while (isActive) {
                delay(STALE_PURGE_INTERVAL_MS)
                try {
                    repository.purgeStaleStates(System.currentTimeMillis() - STALE_STATE_MAX_AGE_MS)
                } catch (_: Exception) {
                    // Database may be closing during shutdown; ignore.
                }
            }
        }

        startForegroundServiceNotification()
        startLocationUpdates()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (trackingStarted) return
        val fineGranted = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        val coarseGranted = fineGranted || hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!coarseGranted) {
            // Started without any location permission: no point staying in the foreground.
            stopSelf()
            return
        }
        val providers = ArrayList<String>()
        if (fineGranted) providers.add(LocationManager.GPS_PROVIDER)
        providers.add(LocationManager.NETWORK_PROVIDER)

        var registered = 0
        for (provider in providers) {
            try {
                if (!locationManager.allProviders.contains(provider)) continue
                locationManager.requestLocationUpdates(provider, 1000L, 0f, platformListener, Looper.getMainLooper())
                registered++
            } catch (e: SecurityException) {
                e.printStackTrace()
            } catch (e: IllegalArgumentException) {
                e.printStackTrace()
            }
        }
        trackingStarted = registered > 0
        if (!trackingStarted) stopSelf()
    }

    private fun onLocationUpdate(loc: Location) {
        _locationFlow.value = loc
        // Evaluate boundary / regional tile changes
        if (RegionBoundaryEvaluator.hasCrossedBoundary(loc, lastBoundaryLocation)) {
            lastBoundaryLocation = loc
            val newRegionTag = RegionBoundaryEvaluator.computeRegionTopicTag(loc.latitude, loc.longitude)
            _regionTagFlow.value = newRegionTag
        }
    }

    private fun startForegroundServiceNotification() {
        val channelId = "location_tracking_channel"
        val channelName = "Live Location Tracking"
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, channelName, NotificationManager.IMPORTANCE_LOW)
            manager.createNotificationChannel(channel)
        }

        val stopIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, LocationTrackingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("DriveGuard Traffic Monitor")
            .setContentText("Monitoring live GPS for traffic signal alerts...")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        super.onDestroy()
        if (trackingStarted) {
            try {
                locationManager.removeUpdates(platformListener)
            } catch (_: Exception) {
            }
        }
        mqttBrokerManager?.disconnect()
        serviceScope.cancel()
    }

    companion object {
        private const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.github.trunone.drive_guard.action.STOP_LOCATION_TRACKING"
        internal const val STALE_PURGE_INTERVAL_MS = 60_000L
        internal const val STALE_STATE_MAX_AGE_MS = 10 * 60_000L

        private val _locationFlow = MutableStateFlow<Location?>(null)
        val locationFlow: StateFlow<Location?> = _locationFlow.asStateFlow()

        private val _regionTagFlow = MutableStateFlow<String?>(null)
        val regionTagFlow: StateFlow<String?> = _regionTagFlow.asStateFlow()

        /** Allows testing or external location injection. */
        @VisibleForTesting
        fun updateMockLocation(location: Location) {
            _locationFlow.value = location
            if (RegionBoundaryEvaluator.hasCrossedBoundary(location, null)) {
                _regionTagFlow.value = RegionBoundaryEvaluator.computeRegionTopicTag(location.latitude, location.longitude)
            }
        }
    }
}
