package com.github.trunone.drive_guard.opendata

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coordinates all open-data sources for the HUD:
 *  - NDW DATEX II traffic feeds (current situation, temporary speed limits, temporary closures)
 *  - NDW matrix signs, NDW travel times, NDW Wegkenmerken speed-limit signs
 *  - OSM/Overpass speed cameras, average-speed checks and EV chargers
 *  - RDW parking garages and parking zones, Open-Meteo weather, PDOK geocoding + OSRM routing
 *
 * Network work runs on [Dispatchers.IO]; results are published through [state].
 */
class OpenDataController(private val context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(OpenDataSnapshot())
    val state: StateFlow<OpenDataSnapshot> = _state.asStateFlow()

    @Volatile private var config = OpenDataConfig()
    @Volatile private var curLat: Double? = null
    @Volatile private var curLon: Double? = null

    private var started = false
    private var feedActueel: List<RoadEvent> = emptyList()
    private var feedTempSpeed: List<RoadEvent> = emptyList()
    private var feedClosures: List<RoadEvent> = emptyList()

    private var lastTrafficAttemptMs = 0L
    private var lastMatrixAttemptMs = 0L
    private var lastTravelAttemptMs = 0L

    private var lastSignsLoc: LatLon? = null
    private var lastSignsAt = 0L
    private var lastOverpassLoc: LatLon? = null
    private var lastOverpassAt = 0L
    private var lastWeatherLoc: LatLon? = null
    private var lastWeatherAt = 0L
    private var lastParkingUpdateLoc: LatLon? = null

    private var allParking: List<ParkingLocation> = emptyList()
    @Volatile private var lastGaragesAt = 0L

    @Volatile private var zoneIndex: RdwParkingZoneIndex? = null
    private val zoneLoadMutex = Mutex()
    @Volatile private var lastZoneLoc: LatLon? = null

    private var destinationName: String? = null
    private var destinationPoint: LatLon? = null

    fun start() {
        if (started || networkDisabledForTests) return
        started = true
        scope.launch { trafficLoop() }
        scope.launch { matrixLoop() }
        scope.launch { travelTimeLoop() }
        scope.launch { localLoop() }
        scope.launch { parkingLoop() }
        scope.launch { zoneLoop() }
    }

    fun shutdown() {
        scope.cancel()
    }

    // ---------------------------------------------------------------------------------------------
    // Location + configuration
    // ---------------------------------------------------------------------------------------------

    fun onLocation(lat: Double, lon: Double, speedMps: Float?, bearingDeg: Float?, hasBearing: Boolean) {
        curLat = lat
        curLon = lon
        val kmh = speedMps?.takeIf { it >= 0f }?.let { it * 3.6f }
        _state.update { s ->
            applyDerived(
                s.copy(
                    hasLocation = true,
                    userLat = lat,
                    userLon = lon,
                    speedKmh = kmh,
                    bearingDeg = if (hasBearing) bearingDeg else s.bearingDeg
                )
            )
        }
    }

    fun currentConfig(): OpenDataConfig = config

    fun setConfig(newConfig: OpenDataConfig) {
        val old = config
        if (old == newConfig) return
        config = newConfig
        if (newConfig.speedSignsEnabled && !old.speedSignsEnabled) lastSignsAt = 0L
        if (newConfig.speedCamerasEnabled && !old.speedCamerasEnabled) lastOverpassAt = 0L
        if (newConfig.evChargersEnabled && !old.evChargersEnabled) lastOverpassAt = 0L
        if (newConfig.weatherEnabled && !old.weatherEnabled) lastWeatherAt = 0L
        _state.update { s ->
            applyDerived(
                s.copy(
                    events = if (newConfig.trafficEnabled) s.events else emptyList(),
                    matrixSigns = if (newConfig.matrixSignsEnabled) s.matrixSigns else emptyList(),
                    travelTimes = if (newConfig.travelTimesEnabled) s.travelTimes else emptyList(),
                    speedSigns = if (newConfig.speedSignsEnabled) s.speedSigns else emptyList(),
                    speedCameras = if (newConfig.speedCamerasEnabled) s.speedCameras else emptyList(),
                    evChargers = if (newConfig.evChargersEnabled) s.evChargers else emptyList(),
                    parkingLocations = if (newConfig.parkingEnabled) s.parkingLocations else emptyList(),
                    parkingZone = if (newConfig.parkingEnabled) s.parkingZone else null,
                    weather = if (newConfig.weatherEnabled) s.weather else null
                )
            )
        }
        if (newConfig.trafficEnabled && !old.trafficEnabled) scope.launch { refreshTraffic() }
        if (newConfig.matrixSignsEnabled && !old.matrixSignsEnabled) scope.launch { refreshMatrixSigns() }
        if (newConfig.travelTimesEnabled && !old.travelTimesEnabled) scope.launch { refreshTravelTimes() }
        if (newConfig.parkingEnabled && !old.parkingEnabled) scope.launch { refreshParkingGarages() }
    }

    fun refreshNow() {
        if (networkDisabledForTests) return
        scope.launch {
            val now = SystemClock.elapsedRealtime()
            if (config.trafficEnabled && now - lastTrafficAttemptMs >= 20_000L) refreshTraffic()
            if (config.matrixSignsEnabled && now - lastMatrixAttemptMs >= 20_000L) refreshMatrixSigns()
            if (config.travelTimesEnabled && now - lastTravelAttemptMs >= 30_000L) refreshTravelTimes()
            if (config.parkingEnabled) refreshParkingGarages()
            val loc = here() ?: return@launch
            if (config.speedSignsEnabled) refreshSpeedSigns(loc)
            if (config.speedCamerasEnabled || config.evChargersEnabled) refreshOverpass(loc)
            if (config.weatherEnabled) refreshWeather(loc)
        }
    }

    private fun here(): LatLon? {
        val lat = curLat ?: return null
        val lon = curLon ?: return null
        return LatLon(lat, lon)
    }

    // ---------------------------------------------------------------------------------------------
    // Loops
    // ---------------------------------------------------------------------------------------------

    private suspend fun trafficLoop() {
        while (scope.isActive) {
            val t0 = SystemClock.elapsedRealtime()
            if (config.trafficEnabled && t0 - lastTrafficAttemptMs >= 20_000L) refreshTraffic() else delay(2000)
            val elapsed = SystemClock.elapsedRealtime() - t0
            delay((TRAFFIC_INTERVAL_MS - elapsed).coerceAtLeast(5000L))
        }
    }

    private suspend fun matrixLoop() {
        while (scope.isActive) {
            val t0 = SystemClock.elapsedRealtime()
            if (config.matrixSignsEnabled && t0 - lastMatrixAttemptMs >= 20_000L) refreshMatrixSigns() else delay(2000)
            val elapsed = SystemClock.elapsedRealtime() - t0
            delay((MATRIX_INTERVAL_MS - elapsed).coerceAtLeast(5000L))
        }
    }

    private suspend fun travelTimeLoop() {
        while (scope.isActive) {
            val t0 = SystemClock.elapsedRealtime()
            if (config.travelTimesEnabled && t0 - lastTravelAttemptMs >= 30_000L) refreshTravelTimes() else delay(2000)
            val elapsed = SystemClock.elapsedRealtime() - t0
            delay((TRAVEL_TIME_INTERVAL_MS - elapsed).coerceAtLeast(10_000L))
        }
    }

    private suspend fun localLoop() {
        while (scope.isActive) {
            val loc = here()
            if (loc != null) {
                val now = SystemClock.elapsedRealtime()
                if (config.speedSignsEnabled && shouldFetch(lastSignsLoc, lastSignsAt, loc, now, SIGNS_MOVE_M, SIGNS_INTERVAL_MS)) {
                    refreshSpeedSigns(loc, now)
                }
                if ((config.speedCamerasEnabled || config.evChargersEnabled) &&
                    shouldFetch(lastOverpassLoc, lastOverpassAt, loc, now, OVERPASS_MOVE_M, OVERPASS_INTERVAL_MS)
                ) {
                    refreshOverpass(loc, now)
                }
                if (config.weatherEnabled && shouldFetch(lastWeatherLoc, lastWeatherAt, loc, now, WEATHER_MOVE_M, WEATHER_INTERVAL_MS)) {
                    refreshWeather(loc, now)
                }
                if (config.parkingEnabled && allParking.isNotEmpty()) {
                    val last = lastParkingUpdateLoc
                    if (last == null || GeoUtils.distanceMeters(last.lat, last.lon, loc.lat, loc.lon) > 750.0) {
                        lastParkingUpdateLoc = loc
                        publishNearestParking(loc)
                    }
                }
            }
            delay(4000L)
        }
    }

    private suspend fun parkingLoop() {
        while (scope.isActive) {
            if (config.parkingEnabled && (lastGaragesAt == 0L || SystemClock.elapsedRealtime() - lastGaragesAt > GARAGES_REFRESH_MS)) {
                refreshParkingGarages()
            }
            delay(60_000L)
        }
    }

    private suspend fun zoneLoop() {
        var attempted = false
        while (scope.isActive) {
            if (config.parkingEnabled && here() != null) {
                if (zoneIndex == null && !attempted) {
                    attempted = true
                    loadZoneIndex()
                }
                val idx = zoneIndex
                val loc = here()
                if (idx != null && loc != null) {
                    val last = lastZoneLoc
                    if (last == null || GeoUtils.distanceMeters(last.lat, last.lon, loc.lat, loc.lon) > 250.0) {
                        lastZoneLoc = loc
                        val zone = try { idx.findZone(loc.lat, loc.lon) } catch (e: Exception) { null }
                        _state.update { it.copy(parkingZone = zone) }
                    }
                }
            }
            delay(5000L)
        }
    }

    private fun shouldFetch(lastLoc: LatLon?, lastAt: Long, loc: LatLon, now: Long, moveM: Double, intervalMs: Long): Boolean {
        if (lastLoc == null || now - lastAt >= intervalMs) return true
        return GeoUtils.distanceMeters(lastLoc.lat, lastLoc.lon, loc.lat, loc.lon) >= moveM
    }

    // ---------------------------------------------------------------------------------------------
    // Refreshers
    // ---------------------------------------------------------------------------------------------

    private suspend fun refreshTraffic() {
        lastTrafficAttemptMs = SystemClock.elapsedRealtime()
        coroutineScope {
            val actueel = async { runCatching { OpenDataHttp.openStream(URL_ACTUEEL, 20000).use { DatexParser.parse(it) } } }
            val tempSpeed = async { runCatching { OpenDataHttp.openStream(URL_TEMP_SPEED, 20000).use { DatexParser.parse(it) } } }
            val closures = async { runCatching { OpenDataHttp.openStream(URL_TEMP_CLOSURES, 20000).use { DatexParser.parse(it) } } }

            val a = actueel.await()
            val ts = tempSpeed.await()
            val cl = closures.await()

            if (a.isSuccess) feedActueel = a.getOrDefault(emptyList())
            if (ts.isSuccess) feedTempSpeed = ts.getOrDefault(emptyList())
            if (cl.isSuccess) feedClosures = cl.getOrDefault(emptyList())

            markSource("ndw_actueel", "NDW traffic", a.isSuccess, if (a.isSuccess) feedActueel.size else 0, a.exceptionOrNull())
            markSource("ndw_temp_speed", "NDW temp speed limits", ts.isSuccess, if (ts.isSuccess) feedTempSpeed.size else 0, ts.exceptionOrNull())
            markSource("ndw_closures", "NDW temp closures", cl.isSuccess, if (cl.isSuccess) feedClosures.size else 0, cl.exceptionOrNull())

            val merged = mergeEvents(feedActueel, feedTempSpeed, feedClosures)
            _state.update { s -> applyDerived(s.copy(events = if (config.trafficEnabled) merged else emptyList())) }
        }
    }

    private fun mergeEvents(vararg lists: List<RoadEvent>): List<RoadEvent> {
        val seen = HashSet<String>()
        val out = ArrayList<RoadEvent>()
        for (list in lists) {
            for (ev in list) {
                val key = "${ev.category}_${Math.round(ev.lat * 10000)}_${Math.round(ev.lon * 10000)}_${ev.speedLimitKph ?: ""}"
                if (seen.add(key)) out.add(ev)
            }
        }
        return out
    }

    private suspend fun refreshMatrixSigns() {
        lastMatrixAttemptMs = SystemClock.elapsedRealtime()
        try {
            val res = NdwMatrixSignsClient.fetch()
            _state.update { s -> s.copy(matrixSigns = if (config.matrixSignsEnabled) res.activeSigns else emptyList()) }
            markSource("ndw_matrix", "NDW matrix signs", true, res.activeSigns.size)
        } catch (e: Exception) {
            markSource("ndw_matrix", "NDW matrix signs", false, 0, e)
        }
    }

    private suspend fun refreshTravelTimes() {
        lastTravelAttemptMs = SystemClock.elapsedRealtime()
        try {
            val res = NdwTravelTimeClient.fetch()
            _state.update { s ->
                s.copy(
                    travelTimes = if (config.travelTimesEnabled) res.topDelays else emptyList(),
                    travelTimeTotalSites = res.totalSites
                )
            }
            markSource("ndw_travel", "NDW travel times", true, res.topDelays.size)
        } catch (e: Exception) {
            markSource("ndw_travel", "NDW travel times", false, 0, e)
        }
    }

    private suspend fun refreshSpeedSigns(loc: LatLon, now: Long = SystemClock.elapsedRealtime()) {
        lastSignsLoc = loc
        lastSignsAt = now
        try {
            val list = NdwTrafficSignsClient.fetch(loc.lat, loc.lon)
                .map { it.copy(distanceM = GeoUtils.distanceMeters(loc.lat, loc.lon, it.lat, it.lon).toFloat()) }
                .sortedBy { it.distanceM }
                .take(100)
            _state.update { s -> applyDerived(s.copy(speedSigns = if (config.speedSignsEnabled) list else emptyList())) }
            markSource("ndw_signs", "NDW speed signs", true, list.size)
        } catch (e: Exception) {
            markSource("ndw_signs", "NDW speed signs", false, 0, e)
        }
    }

    private suspend fun refreshOverpass(loc: LatLon, now: Long = SystemClock.elapsedRealtime()) {
        lastOverpassLoc = loc
        lastOverpassAt = now
        try {
            val res = OverpassClient.fetch(loc.lat, loc.lon)
            val cams = res.cameras
                .map { it.copy(distanceM = GeoUtils.distanceMeters(loc.lat, loc.lon, it.lat, it.lon).toFloat()) }
                .sortedBy { it.distanceM }.take(80)
            val evs = res.evChargers
                .map { it.copy(distanceM = GeoUtils.distanceMeters(loc.lat, loc.lon, it.lat, it.lon).toFloat()) }
                .sortedBy { it.distanceM }.take(60)
            _state.update { s ->
                applyDerived(
                    s.copy(
                        speedCameras = if (config.speedCamerasEnabled) cams else emptyList(),
                        evChargers = if (config.evChargersEnabled) evs else emptyList()
                    )
                )
            }
            markSource("osm_overpass", "OSM cameras & EV", true, cams.size + evs.size)
        } catch (e: Exception) {
            markSource("osm_overpass", "OSM cameras & EV", false, 0, e)
        }
    }

    private suspend fun refreshWeather(loc: LatLon, now: Long = SystemClock.elapsedRealtime()) {
        lastWeatherLoc = loc
        lastWeatherAt = now
        try {
            val weather = OpenMeteoClient.fetch(loc.lat, loc.lon)
            _state.update { s -> s.copy(weather = if (config.weatherEnabled) weather else null) }
            markSource("open_meteo", "Open-Meteo weather", true, 1)
        } catch (e: Exception) {
            markSource("open_meteo", "Open-Meteo weather", false, 0, e)
        }
    }

    private suspend fun refreshParkingGarages() {
        lastGaragesAt = SystemClock.elapsedRealtime()
        try {
            val garages = RdwParkingClient.fetchGarages()
            allParking = garages
            val loc = here()
            if (loc != null) publishNearestParking(loc) else _state.update { it.copy(parkingLocations = if (config.parkingEnabled) garages.take(15) else emptyList()) }
            markSource("rdw_parking", "RDW parking garages", true, garages.size)
        } catch (e: Exception) {
            markSource("rdw_parking", "RDW parking garages", false, 0, e)
        }
    }

    private fun publishNearestParking(loc: LatLon) {
        val nearest = allParking
            .map { it.copy(distanceM = GeoUtils.distanceMeters(loc.lat, loc.lon, it.lat, it.lon).toFloat()) }
            .sortedBy { it.distanceM }
            .take(15)
        _state.update { s -> applyDerived(s.copy(parkingLocations = if (config.parkingEnabled) nearest else emptyList())) }
    }

    private suspend fun loadZoneIndex() {
        zoneLoadMutex.withLock {
            if (zoneIndex != null) return
            try {
                val idx = RdwParkingZoneIndex.load(appContext)
                zoneIndex = idx
                markSource("rdw_zones", "RDW parking zones", true, idx.areaCount())
            } catch (e: Exception) {
                markSource("rdw_zones", "RDW parking zones", false, 0, e)
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Destination search + routing
    // ---------------------------------------------------------------------------------------------

    fun searchDestination(query: String) {
        if (networkDisabledForTests) return
        val q = query.trim()
        if (q.length < 2) {
            _state.update { it.copy(searchResults = emptyList(), searchLoading = false, searchError = null) }
            return
        }
        _state.update { it.copy(searchLoading = true, searchError = null) }
        scope.launch {
            try {
                val results = PdokGeocoder.search(q)
                _state.update {
                    it.copy(
                        searchResults = results,
                        searchLoading = false,
                        searchError = if (results.isEmpty()) "No places found" else null
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(searchLoading = false, searchError = shortError(e)) }
            }
        }
    }

    fun selectPlace(place: PlaceResult) {
        destinationName = place.name
        destinationPoint = LatLon(place.lat, place.lon)
        _state.update { it.copy(routeLoading = true, routeError = null, searchResults = emptyList(), searchError = null) }
        scope.launch { fetchRoute() }
    }

    fun retryRoute() {
        if (destinationPoint == null) return
        _state.update { it.copy(routeLoading = true, routeError = null) }
        scope.launch { fetchRoute() }
    }

    private suspend fun fetchRoute() {
        if (networkDisabledForTests) return
        val to = destinationPoint ?: return
        val name = destinationName ?: "Destination"
        val loc = here()
        if (loc == null) {
            _state.update { it.copy(routeLoading = false, routeError = "Waiting for your location…") }
            return
        }
        try {
            val route = OsrmClient.route(loc, to, name)
            _state.update { it.copy(route = route, routeLoading = false, routeError = null) }
            markSource("osrm_route", "OSRM route", true, 1)
        } catch (e: Exception) {
            _state.update { it.copy(routeLoading = false, routeError = shortError(e)) }
            markSource("osrm_route", "OSRM route", false, 0, e)
        }
    }

    fun clearRoute() {
        destinationName = null
        destinationPoint = null
        _state.update { it.copy(route = null, routeLoading = false, routeError = null) }
    }

    // ---------------------------------------------------------------------------------------------
    // State helpers
    // ---------------------------------------------------------------------------------------------

    private fun applyDerived(s: OpenDataSnapshot): OpenDataSnapshot {
        val lat = s.userLat ?: return s.copy(loading = false)
        val lon = s.userLon ?: return s.copy(loading = false)
        fun d(elat: Double, elon: Double): Float = GeoUtils.distanceMeters(lat, lon, elat, elon).toFloat()
        val events = s.events.map { it.copy(distanceM = d(it.lat, it.lon)) }
        val signs = s.speedSigns.map { it.copy(distanceM = d(it.lat, it.lon)) }
        val cams = s.speedCameras.map { it.copy(distanceM = d(it.lat, it.lon)) }
        val evs = s.evChargers.map { it.copy(distanceM = d(it.lat, it.lon)) }
        val parking = s.parkingLocations.map { it.copy(distanceM = d(it.lat, it.lon)) }
        val limit = SpeedLimitResolver.resolve(lat, lon, signs, events)
        return s.copy(
            events = events,
            speedSigns = signs,
            speedCameras = cams,
            evChargers = evs,
            parkingLocations = parking,
            currentSpeedLimitKph = limit.limitKph,
            speedLimitSources = limit.sources,
            loading = false
        )
    }

    private fun markSource(key: String, name: String, success: Boolean, count: Int, error: Throwable? = null) {
        if (!success && error != null) {
            android.util.Log.w("OpenData", "$name ($key) failed: ${error.javaClass.simpleName}: ${error.message}")
        }
        val now = System.currentTimeMillis()
        _state.update { s ->
            val prev = s.sources[key]
            val status = SourceStatus(
                name = name,
                lastSuccessMs = if (success) now else (prev?.lastSuccessMs ?: 0L),
                lastAttemptMs = now,
                error = if (success) null else shortError(error),
                itemCount = if (success) count else (prev?.itemCount ?: 0)
            )
            s.copy(sources = s.sources + (key to status))
        }
    }

    private fun shortError(e: Throwable?): String {
        val msg = e?.message?.takeIf { it.isNotBlank() } ?: e?.javaClass?.simpleName ?: "Unknown error"
        return msg.take(110)
    }

    companion object {
        /** Set by Robolectric unit tests so launching MainActivity never performs real network calls. */
        @Volatile
        var networkDisabledForTests: Boolean = false

        private const val URL_ACTUEEL = "https://opendata.ndw.nu/actueel_beeld.xml.gz"
        private const val URL_TEMP_SPEED = "https://opendata.ndw.nu/tijdelijke_verkeersmaatregelen_maximum_snelheden.xml.gz"
        private const val URL_TEMP_CLOSURES = "https://opendata.ndw.nu/tijdelijke_verkeersmaatregelen_afsluitingen.xml.gz"

        private const val TRAFFIC_INTERVAL_MS = 60_000L
        private const val MATRIX_INTERVAL_MS = 90_000L
        private const val TRAVEL_TIME_INTERVAL_MS = 300_000L
        private const val GARAGES_REFRESH_MS = 6 * 3600 * 1000L

        private const val SIGNS_MOVE_M = 400.0
        private const val SIGNS_INTERVAL_MS = 120_000L
        private const val OVERPASS_MOVE_M = 800.0
        private const val OVERPASS_INTERVAL_MS = 300_000L
        private const val WEATHER_MOVE_M = 3000.0
        private const val WEATHER_INTERVAL_MS = 600_000L
    }
}
