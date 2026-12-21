package com.github.trunone.drive_guard.opendata

import com.github.trunone.drive_guard.Hazard
import com.github.trunone.drive_guard.Severity
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Turns the latest open-data snapshot into driver alerts. [activeAlerts] is a stateless, sorted
 * view for the HUD; [newAlerts] de-duplicates announcements (camera/incident/overspeed/weather)
 * with per-type time-to-live windows so TTS alerts are not repeated every GPS tick.
 */
class OpenDataAlertEngine {
    private val announcedAt = HashMap<String, Long>()

    fun clear() = announcedAt.clear()

    fun activeAlerts(snap: OpenDataSnapshot): List<Hazard> {
        if (!snap.hasLocation) return emptyList()
        val out = ArrayList<Pair<Float, Hazard>>() // distance, hazard
        var order = 0

        // 1) Speed cameras / average-speed checks (nearest ahead)
        val cam = snap.speedCameras.filter { it.distanceM != null && it.distanceM <= 600f }.minByOrNull { it.distanceM!! }
        if (cam != null) {
            val d = cam.distanceM!!
            val msg = when (cam.kind) {
                CameraKind.AVERAGE_SPEED -> "Average speed check in ${fmtDist(d)}" + (cam.maxSpeedKph?.let { " ($it km/h)" } ?: "")
                CameraKind.RED_LIGHT -> "Red-light camera in ${fmtDist(d)}"
                else -> "Speed camera in ${fmtDist(d)}" + (cam.maxSpeedKph?.let { " ($it km/h)" } ?: "")
            }
            out.add(d to Hazard("camera_${cam.kind}_${cam.id}", msg, Severity.WARNING, null))
        }

        // 2) Nearest road event per category within its warning radius
        fun nearest(cat: RoadEventCategory, radius: Float): Pair<RoadEvent, Float>? =
            snap.events.filter { it.category == cat && it.distanceM != null && it.distanceM <= radius }
                .map { it to it.distanceM!! }
                .minByOrNull { it.second }

        nearest(RoadEventCategory.ACCIDENT, 2200f)?.let { (ev, d) ->
            out.add(d to Hazard("acc_${ev.id}", "Accident in ${fmtDist(d)}", ev.severity.coerceAtLeast(Severity.WARNING), null))
        }
        nearest(RoadEventCategory.JAM, 3000f)?.let { (ev, d) ->
            val queue = ev.queueLengthM?.takeIf { it > 0 }?.let { " (queue ${fmtDist(it.toFloat())})" } ?: ""
            out.add(d to Hazard("jam_${ev.id}", "Traffic jam in ${fmtDist(d)}$queue", Severity.WARNING, null))
        }
        nearest(RoadEventCategory.CLOSURE, 1500f)?.let { (ev, d) ->
            out.add(d to Hazard("closure_${ev.id}", "Road closure in ${fmtDist(d)}", Severity.WARNING, null))
        }
        nearest(RoadEventCategory.ROADWORKS, 1000f)?.let { (ev, d) ->
            out.add(d to Hazard("roadworks_${ev.id}", "Roadworks in ${fmtDist(d)}", Severity.WARNING, null))
        }
        nearest(RoadEventCategory.OBSTRUCTION, 1000f)?.let { (ev, d) ->
            out.add(d to Hazard("obstruction_${ev.id}", "${ev.title} in ${fmtDist(d)}", Severity.WARNING, null))
        }
        nearest(RoadEventCategory.TEMP_SPEED_LIMIT, 800f)?.let { (ev, d) ->
            val limit = ev.speedLimitKph
            val msg = if (limit != null) "Temporary speed limit $limit km/h in ${fmtDist(d)}" else "${ev.title} in ${fmtDist(d)}"
            out.add(d to Hazard("temp_${ev.id}", msg, Severity.WARNING, null))
        }

        // 3) Overspeeding relative to the resolved limit
        val limit = snap.currentSpeedLimitKph
        val speed = snap.speedKmh
        if (limit != null && speed != null && speed > limit + 5f) {
            val over = speed - limit
            val sev = if (over >= 20f) Severity.CRITICAL else Severity.WARNING
            out.add(0f to Hazard("overspeed_$limit", "Speed limit $limit km/h – you are at ${speed.roundToInt()} km/h", sev, null))
        }

        // 4) Road weather risk
        snap.weather?.roadRisk?.let { risk ->
            out.add(500f to Hazard("weather_${risk.hashCode()}", "Road weather: $risk", Severity.WARNING, null))
        }

        // CRITICAL first, then by distance; deterministic fallback on key.
        return out.sortedWith(compareByDescending<Pair<Float, Hazard>> { it.second.severity.ordinal }.thenBy { it.first }.thenBy { it.second.key })
            .map { it.second }
    }

    /** Returns alerts whose announcement cooldown has elapsed and marks them as announced. */
    fun newAlerts(snap: OpenDataSnapshot, nowMs: Long): List<Hazard> {
        val result = ArrayList<Hazard>()
        for (h in activeAlerts(snap)) {
            val ttl = ttlFor(h.key)
            val last = announcedAt[h.key]
            if (last == null || nowMs - last >= ttl) {
                announcedAt[h.key] = nowMs
                result.add(h)
            }
        }
        return result
    }

    private fun ttlFor(key: String): Long = when {
        key.startsWith("overspeed_") -> 30_000L
        key.startsWith("camera_") -> 120_000L
        key.startsWith("acc_") -> 180_000L
        key.startsWith("jam_") -> 180_000L
        key.startsWith("roadworks_") -> 180_000L
        key.startsWith("closure_") -> 180_000L
        key.startsWith("obstruction_") -> 120_000L
        key.startsWith("temp_") -> 150_000L
        key.startsWith("weather_") -> 900_000L
        else -> 120_000L
    }

    private fun fmtDist(meters: Float): String =
        if (meters >= 1000f) String.format(Locale.US, "%.1f km", meters / 1000f)
        else "${(meters / 10f).roundToInt().coerceAtLeast(1) * 10} m"
}
