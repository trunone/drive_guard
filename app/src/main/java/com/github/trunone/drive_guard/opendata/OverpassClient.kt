package com.github.trunone.drive_guard.opendata

import org.json.JSONObject
import java.util.Locale

/**
 * OpenStreetMap Overpass client fetching:
 *  - fixed speed cameras (`highway=speed_camera`) and average-speed / enforcement relations
 *  - EV charging stations (`amenity=charging_station`) with a smaller radius
 * Uses public Overpass instances with fallback (ODbL data, © OpenStreetMap contributors).
 */
object OverpassClient {
    private val ENDPOINTS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.openstreetmap.fr/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
        "https://overpass.private.coffee/api/interpreter"
    )

    data class OverpassResult(
        val cameras: List<SpeedCameraAlert>,
        val evChargers: List<EvCharger>
    )

    fun buildQuery(lat: Double, lon: Double, cameraRadiusM: Int = 8000, evRadiusM: Int = 2200): String {
        val latS = String.format(Locale.US, "%.6f", lat)
        val lonS = String.format(Locale.US, "%.6f", lon)
        return "[out:json][timeout:20];(" +
            "node(around:$cameraRadiusM,$latS,$lonS)[\"highway\"=\"speed_camera\"];" +
            "relation(around:$cameraRadiusM,$latS,$lonS)[\"type\"=\"enforcement\"][\"enforcement\"~\"maxspeed|average_speed\"];" +
            "node(around:$evRadiusM,$latS,$lonS)[\"amenity\"=\"charging_station\"];" +
            "way(around:$evRadiusM,$latS,$lonS)[\"amenity\"=\"charging_station\"];" +
            ");out center tags 320;"
    }

    fun fetch(lat: Double, lon: Double): OverpassResult {
        val query = buildQuery(lat, lon)
        var lastError: Exception? = null
        for (endpoint in ENDPOINTS) {
            try {
                val text = OpenDataHttp.postForm(endpoint, mapOf("data" to query), 20000)
                if (!text.trimStart().startsWith("{")) throw IllegalStateException("Non-JSON Overpass response")
                return parse(text)
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("Overpass unavailable")
    }

    fun parse(json: String): OverpassResult {
        val root = JSONObject(json)
        val elements = root.optJSONArray("elements") ?: return OverpassResult(emptyList(), emptyList())
        val cameras = ArrayList<SpeedCameraAlert>()
        val chargers = ArrayList<EvCharger>()
        for (i in 0 until elements.length()) {
            val e = elements.optJSONObject(i) ?: continue
            val tags = e.optJSONObject("tags") ?: continue
            val type = e.optString("type", "")
            val id = "${type}_${e.optString("id", i.toString())}"
            val lat: Double
            val lon: Double
            if (e.has("lat") && e.has("lon")) {
                lat = e.optDouble("lat", Double.NaN)
                lon = e.optDouble("lon", Double.NaN)
            } else {
                val c = e.optJSONObject("center")
                lat = c?.optDouble("lat", Double.NaN) ?: Double.NaN
                lon = c?.optDouble("lon", Double.NaN) ?: Double.NaN
            }
            if (lat.isNaN() || lon.isNaN()) continue

            if (tags.optString("highway") == "speed_camera") {
                val maxSpeed = parseMaxSpeed(tags.optString("maxspeed", ""))
                val name = tags.optString("name", "").ifBlank {
                    if (maxSpeed != null) "Speed camera ($maxSpeed km/h)" else "Speed camera"
                }
                cameras.add(SpeedCameraAlert(id, CameraKind.FIXED, name, maxSpeed, lat, lon))
            } else if (type == "relation" && tags.optString("type") == "enforcement") {
                val enforcement = tags.optString("enforcement", "")
                if (enforcement.contains("average", ignoreCase = true) || enforcement.contains("maxspeed", ignoreCase = true)) {
                    val kind = if (enforcement.contains("average", ignoreCase = true)) CameraKind.AVERAGE_SPEED else CameraKind.FIXED
                    val maxSpeed = parseMaxSpeed(tags.optString("maxspeed", ""))
                    val name = tags.optString("name", "").ifBlank {
                        tags.optString("ref", "").ifBlank {
                            if (kind == CameraKind.AVERAGE_SPEED) "Average speed check" else "Speed enforcement zone"
                        }
                    }
                    cameras.add(SpeedCameraAlert(id, kind, name, maxSpeed, lat, lon))
                }
            } else if (tags.optString("amenity") == "charging_station") {
                val name = tags.optString("name", "").ifBlank {
                    tags.optString("operator", "").ifBlank { "EV charging station" }
                }
                val operator = tags.optString("operator", "").ifBlank { tags.optString("brand", "") }.ifBlank { null }
                val capacity = tags.optString("capacity", "").toIntOrNull()
                chargers.add(EvCharger(id, name, operator, capacity, parsePowerKw(tags), lat, lon))
            }
        }
        return OverpassResult(cameras, chargers)
    }

    private fun parseMaxSpeed(raw: String): Int? {
        val m = Regex("\\d{1,3}").find(raw) ?: return null
        val v = m.value.toIntOrNull() ?: return null
        return if (raw.contains("mph", ignoreCase = true)) (v * 1.609).toInt() else v
    }

    private fun parsePowerKw(tags: JSONObject): Double? {
        // Prefer explicit station output, else the strongest socket:*:output value.
        val candidates = ArrayList<Double>()
        val keys = tags.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k == "charging_station:output" || k == "maxpower" || (k.startsWith("socket:") && k.endsWith(":output"))) {
                val raw = tags.optString(k, "")
                val n = Regex("\\d+(\\.\\d+)?").find(raw)?.value?.toDoubleOrNull() ?: continue
                val kw = if (raw.contains("kW", ignoreCase = true) || n < 1000) n else n / 1000.0
                candidates.add(kw)
            }
        }
        return candidates.maxOrNull()
    }
}
