package com.github.trunone.drive_guard.opendata

import com.github.trunone.drive_guard.Severity
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLon(val lat: Double, val lon: Double)

enum class RoadEventCategory {
    ACCIDENT,
    JAM,
    OBSTRUCTION,
    ROADWORKS,
    CLOSURE,
    TEMP_SPEED_LIMIT,
    SHOULDER_RUNNING,
    REROUTING,
    WEATHER,
    OTHER
}

data class RoadEvent(
    val id: String,
    val category: RoadEventCategory,
    val title: String,
    val detail: String,
    val lat: Double,
    val lon: Double,
    val severity: Severity,
    val speedLimitKph: Int? = null,
    val queueLengthM: Int? = null,
    val road: String? = null,
    val endTimeMs: Long? = null,
    val source: String = "NDW",
    val distanceM: Float? = null
)

data class MatrixSignInfo(
    val id: String,
    val road: String,
    val carriageway: String,
    val km: Double,
    val displays: String,
    val speedLimitKph: Int?,
    val lanesClosed: Int,
    val updatedAtMs: Long
)

data class TravelTimeItem(
    val id: String,
    val name: String,
    val currentSec: Double,
    val referenceSec: Double,
    val delaySec: Int,
    val delayPercent: Int
)

data class TravelTimeResult(
    val totalSites: Int,
    val topDelays: List<TravelTimeItem>
)

data class SpeedLimitSign(
    val id: String,
    val speedKph: Int,
    val roadName: String,
    val townName: String,
    val lat: Double,
    val lon: Double,
    val bearing: Int? = null,
    val distanceM: Float? = null
)

enum class CameraKind { FIXED, AVERAGE_SPEED, RED_LIGHT, OTHER }

data class SpeedCameraAlert(
    val id: String,
    val kind: CameraKind,
    val name: String,
    val maxSpeedKph: Int?,
    val lat: Double,
    val lon: Double,
    val distanceM: Float? = null
)

data class EvCharger(
    val id: String,
    val name: String,
    val operator: String?,
    val capacity: Int?,
    val powerKw: Double?,
    val lat: Double,
    val lon: Double,
    val distanceM: Float? = null
)

data class ParkingLocation(
    val id: String,
    val name: String,
    val usage: String,
    val lat: Double,
    val lon: Double,
    val distanceM: Float? = null
)

data class ParkingZoneInfo(
    val areaName: String,
    val usage: String?,
    val regulation: String?
)

data class WeatherHour(
    val timeLabel: String,
    val tempC: Double,
    val precipProbability: Int,
    val precipMm: Double,
    val weatherCode: Int
)

data class WeatherInfo(
    val temperatureC: Double,
    val apparentC: Double,
    val weatherCode: Int,
    val description: String,
    val icon: String,
    val windKmh: Double,
    val windGustKmh: Double,
    val windDirectionDeg: Int,
    val precipitationMm: Double,
    val precipProbabilityNextHour: Int?,
    val visibilityM: Double?,
    val humidity: Int?,
    val isDay: Boolean,
    val roadRisk: String?,
    val hourly: List<WeatherHour>,
    val updatedAtMs: Long
)

data class PlaceResult(
    val id: String,
    val name: String,
    val type: String,
    val lat: Double,
    val lon: Double
)

data class RouteStep(
    val instruction: String,
    val name: String,
    val distanceM: Double,
    val durationSec: Double
)

data class RouteInfo(
    val destinationName: String,
    val distanceM: Double,
    val durationSec: Double,
    val geometry: List<LatLon>,
    val steps: List<RouteStep>,
    val destination: LatLon
)

data class OpenDataConfig(
    val trafficEnabled: Boolean = true,
    val matrixSignsEnabled: Boolean = true,
    val travelTimesEnabled: Boolean = true,
    val speedSignsEnabled: Boolean = true,
    val speedCamerasEnabled: Boolean = true,
    val evChargersEnabled: Boolean = true,
    val parkingEnabled: Boolean = true,
    val weatherEnabled: Boolean = true
)

data class SourceStatus(
    val name: String,
    val lastSuccessMs: Long = 0L,
    val lastAttemptMs: Long = 0L,
    val error: String? = null,
    val itemCount: Int = 0
) {
    val ok: Boolean get() = error == null && lastSuccessMs > 0L
}

data class LimitResolution(
    val limitKph: Int? = null,
    val sources: List<String> = emptyList()
)

data class OpenDataSnapshot(
    val hasLocation: Boolean = false,
    val userLat: Double? = null,
    val userLon: Double? = null,
    val speedKmh: Float? = null,
    val bearingDeg: Float? = null,
    val events: List<RoadEvent> = emptyList(),
    val matrixSigns: List<MatrixSignInfo> = emptyList(),
    val travelTimes: List<TravelTimeItem> = emptyList(),
    val travelTimeTotalSites: Int = 0,
    val speedSigns: List<SpeedLimitSign> = emptyList(),
    val speedCameras: List<SpeedCameraAlert> = emptyList(),
    val evChargers: List<EvCharger> = emptyList(),
    val parkingLocations: List<ParkingLocation> = emptyList(),
    val parkingZone: ParkingZoneInfo? = null,
    val weather: WeatherInfo? = null,
    val currentSpeedLimitKph: Int? = null,
    val speedLimitSources: List<String> = emptyList(),
    val route: RouteInfo? = null,
    val searchResults: List<PlaceResult> = emptyList(),
    val searchLoading: Boolean = false,
    val searchError: String? = null,
    val routeLoading: Boolean = false,
    val routeError: String? = null,
    val sources: Map<String, SourceStatus> = emptyMap(),
    val loading: Boolean = true
) {
    fun eventsOf(vararg cats: RoadEventCategory): List<RoadEvent> = events.filter { it.category in cats }
}

object GeoUtils {
    private const val EARTH_RADIUS_M = 6371000.0

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_RADIUS_M * asin(min(1.0, sqrt(a)))
    }

    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLon = Math.toRadians(lon2 - lon1)
        val y = sin(dLon) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
        val deg = Math.toDegrees(atan2(y, x))
        return ((deg + 360.0) % 360.0).toFloat()
    }

    /** Returns [minLat, minLon, maxLat, maxLon] for a circle approximated by a lat/lon box. */
    fun boundingBox(lat: Double, lon: Double, radiusMeters: Double): DoubleArray {
        val dLat = radiusMeters / 111320.0
        val dLon = radiusMeters / (111320.0 * max(0.1, cos(Math.toRadians(lat))))
        return doubleArrayOf(lat - dLat, lon - dLon, lat + dLat, lon + dLon)
    }

    fun angleDifference(a: Float, b: Float): Float {
        var d = abs(a - b) % 360f
        if (d > 180f) d = 360f - d
        return d
    }

    /** Shortest distance in metres from a point to a polyline (local equirectangular approximation). */
    fun distanceToPolylineMeters(lat: Double, lon: Double, line: List<LatLon>): Double {
        if (line.isEmpty()) return Double.MAX_VALUE
        if (line.size == 1) return distanceMeters(lat, lon, line[0].lat, line[0].lon)
        val cosLat = cos(Math.toRadians(lat))
        fun x(p: LatLon) = p.lon * 111320.0 * cosLat
        fun y(p: LatLon) = p.lat * 111320.0
        val px = lon * 111320.0 * cosLat
        val py = lat * 111320.0
        var best = Double.MAX_VALUE
        for (i in 0 until line.size - 1) {
            val ax = x(line[i]); val ay = y(line[i])
            val bx = x(line[i + 1]); val by = y(line[i + 1])
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 <= 1e-9) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
            val cx = ax + t * dx; val cy = ay + t * dy
            val d = sqrt((px - cx) * (px - cx) + (py - cy) * (py - cy))
            if (d < best) best = d
        }
        return best
    }

    /** Ray-casting point-in-polygon test on a ring of [lon, lat] or LatLon points. */
    fun pointInPolygon(lat: Double, lon: Double, ring: List<LatLon>): Boolean {
        if (ring.size < 3) return false
        var inside = false
        var j = ring.size - 1
        for (i in ring.indices) {
            val yi = ring[i].lat
            val xi = ring[i].lon
            val yj = ring[j].lat
            val xj = ring[j].lon
            val intersects = ((yi > lat) != (yj > lat)) &&
                (lon < (xj - xi) * (lat - yi) / ((yj - yi).takeIf { it != 0.0 } ?: 1e-12) + xi)
            if (intersects) inside = !inside
            j = i
        }
        return inside
    }
}
