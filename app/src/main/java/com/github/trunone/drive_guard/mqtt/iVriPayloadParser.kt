package com.github.trunone.drive_guard.mqtt

import com.github.trunone.drive_guard.data.IntersectionEntity
import com.github.trunone.drive_guard.data.TrafficLightStateEntity
import org.json.JSONObject

/**
 * Decodes incoming iVRI (NDW/TLEX) MQTT messages into TrafficLightStateEntity / IntersectionEntity
 * database models. Numeric fields may be JSON numbers or numeric strings.
 */
object iVriPayloadParser {

    /**
     * Parses payload string into [TrafficLightStateEntity].
     * @param topic MQTT topic from which message was received.
     * @param payload JSON message payload.
     * @return Parsed state entity or null if required fields are missing or invalid JSON.
     */
    fun parsePayload(topic: String, payload: String): TrafficLightStateEntity? {
        return try {
            val json = JSONObject(payload)
            val intersectionId = extractIntersectionId(json, topic)

            // Extract lane ID
            val laneId = nonEmptyString(json, "lane_id", "laneId", "lane") ?: "${intersectionId}_lane_1"

            // Extract color/state
            val rawColor = nonEmptyString(json, "current_color", "color", "state", "signalState") ?: "UNKNOWN"
            val currentColor = normalizeColor(rawColor)

            // Extract countdown seconds (tolerates numeric strings)
            val countdownSeconds = optInt(json, "countdown_seconds", "countdown", "timeToChange") ?: 0

            // Extract emergency vehicle override flag with immediate safety prioritization
            val emergencyOverride = optBool(json, "emergency_override_active") ||
                optBool(json, "emergency_vehicle") ||
                optBool(json, "emergencyVehicle") ||
                optBool(json, "priorityActive")

            TrafficLightStateEntity(
                laneId = laneId,
                intersectionId = intersectionId,
                currentColor = currentColor,
                countdownSeconds = countdownSeconds.coerceAtLeast(0),
                emergencyOverrideActive = emergencyOverride,
                lastUpdatedMs = System.currentTimeMillis()
            )
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Extracts intersection metadata (id + latitude/longitude) from a payload when coordinates are
     * present, so the local Room database can resolve the nearest iVRI intersection for the HUD.
     * Accepted keys: latitude/lat and longitude/lon/lng (top-level or inside a `location` object).
     */
    fun parseIntersection(topic: String, payload: String, regionTopicTag: String = ""): IntersectionEntity? {
        return try {
            val json = JSONObject(payload)
            val intersectionId = extractIntersectionId(json, topic)
            val location = json.optJSONObject("location")
            val lat = optDouble(json, "latitude", "lat") ?: location?.let { optDouble(it, "latitude", "lat") } ?: return null
            val lon = optDouble(json, "longitude", "lon", "lng") ?: location?.let { optDouble(it, "longitude", "lon", "lng") } ?: return null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            val region = regionTopicTag.trim('/').ifEmpty {
                extractRegionTopicTagFromTopic(topic) ?: "unknown"
            }
            IntersectionEntity(
                id = intersectionId,
                latitude = lat,
                longitude = lon,
                regionTopicTag = region
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun extractIntersectionId(json: JSONObject, topic: String): String =
        nonEmptyString(json, "intersection_id", "intersectionId", "intersection")
            ?: extractIntersectionIdFromTopic(topic)
            ?: "UNKNOWN_VRI"

    private fun nonEmptyString(json: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            if (!json.has(key) || json.isNull(key)) continue
            val value = json.optString(key, "").trim()
            if (value.isNotEmpty()) return value
        }
        return null
    }

    private fun optInt(json: JSONObject, vararg keys: String): Int? {
        for (key in keys) {
            if (!json.has(key) || json.isNull(key)) continue
            val d = when (val v = json.opt(key)) {
                is Number -> v.toDouble()
                is String -> v.trim().toDoubleOrNull()
                else -> null
            }
            if (d != null && !d.isNaN() && d.isFinite()) return d.toInt()
        }
        return null
    }

    private fun optDouble(json: JSONObject, vararg keys: String): Double? {
        for (key in keys) {
            if (!json.has(key) || json.isNull(key)) continue
            val d = when (val v = json.opt(key)) {
                is Number -> v.toDouble()
                is String -> v.trim().toDoubleOrNull()
                else -> null
            }
            if (d != null && d.isFinite()) return d
        }
        return null
    }

    private fun optBool(json: JSONObject, vararg keys: String): Boolean {
        for (key in keys) {
            if (!json.has(key) || json.isNull(key)) continue
            when (val v = json.opt(key)) {
                is Boolean -> if (v) return true
                is Number -> if (v.toInt() != 0) return true
                is String -> if (v.trim().equals("true", ignoreCase = true) || v.trim() == "1") return true
            }
        }
        return false
    }

    private fun normalizeColor(raw: String): String {
        val upper = raw.uppercase()
        return when {
            upper.contains("RED") || upper.contains("STOP") -> "RED"
            upper.contains("AMBER") || upper.contains("YELLOW") || upper.contains("CLEARANCE") -> "AMBER"
            upper.contains("GREEN") || upper.contains("GO") || upper.contains("PROTECTED") || upper.contains("PERMISSIVE") -> "GREEN"
            else -> "UNKNOWN"
        }
    }

    private fun extractIntersectionIdFromTopic(topic: String): String? {
        val parts = topic.split("/").filter { it.isNotEmpty() }
        return parts.getOrNull(parts.size - 2) ?: parts.lastOrNull()
    }

    private fun extractRegionTopicTagFromTopic(topic: String): String? {
        val parts = topic.split("/").filter { it.isNotEmpty() }
        return if (parts.size >= 3 && parts[0] == "nl" && parts[1] == "vri" && parts[2].startsWith("tile_")) {
            parts.take(3).joinToString("/")
        } else null
    }
}
