package com.github.trunone.drive_guard.opendata

import org.json.JSONObject
import java.util.Locale

/** OSRM route calculation (open routing engine, public demo server; configurable base URL). */
object OsrmClient {
    const val DEFAULT_BASE_URL = "https://router.project-osrm.org"

    fun buildUrl(from: LatLon, to: LatLon, baseUrl: String = DEFAULT_BASE_URL): String {
        val b = baseUrl.trimEnd('/')
        return String.format(
            Locale.US,
            "%s/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson&steps=true&alternatives=false",
            b, from.lon, from.lat, to.lon, to.lat
        )
    }

    fun route(from: LatLon, to: LatLon, destinationName: String, baseUrl: String = DEFAULT_BASE_URL): RouteInfo {
        val text = OpenDataHttp.getText(buildUrl(from, to, baseUrl), 20000)
        return parse(text, destinationName, to)
    }

    fun parse(json: String, destinationName: String, destination: LatLon): RouteInfo {
        val root = JSONObject(json)
        val code = root.optString("code", "")
        if (code.isNotEmpty() && code != "Ok") throw IllegalStateException("Route error: $code")
        val routes = root.optJSONArray("routes") ?: throw IllegalStateException("No route found")
        if (routes.length() == 0) throw IllegalStateException("No route found")
        val r = routes.getJSONObject(0)
        val distance = r.optDouble("distance", 0.0)
        val duration = r.optDouble("duration", 0.0)

        val geometry = ArrayList<LatLon>()
        val geom = r.optJSONObject("geometry")
        if (geom != null) {
            val coords = geom.optJSONArray("coordinates")
            if (coords != null) {
                for (i in 0 until coords.length()) {
                    val c = coords.optJSONArray(i) ?: continue
                    val lon = c.optDouble(0, Double.NaN)
                    val lat = c.optDouble(1, Double.NaN)
                    if (!lat.isNaN() && !lon.isNaN()) geometry.add(LatLon(lat, lon))
                }
            }
        }

        val steps = ArrayList<RouteStep>()
        val legs = r.optJSONArray("legs")
        if (legs != null) {
            for (l in 0 until legs.length()) {
                val leg = legs.optJSONObject(l) ?: continue
                val arr = leg.optJSONArray("steps") ?: continue
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    val name = s.optString("name", "").ifBlank { s.optString("ref", "") }
                    val maneuver = s.optJSONObject("maneuver")
                    val instr = instructionFor(
                        type = maneuver?.optString("type", "") ?: "",
                        modifier = maneuver?.optString("modifier", "") ?: "",
                        exit = maneuver?.optInt("exit", 0) ?: 0,
                        road = name
                    )
                    steps.add(
                        RouteStep(
                            instruction = instr,
                            name = name,
                            distanceM = s.optDouble("distance", 0.0),
                            durationSec = s.optDouble("duration", 0.0)
                        )
                    )
                }
            }
        }
        return RouteInfo(
            destinationName = destinationName,
            distanceM = distance,
            durationSec = duration,
            geometry = geometry,
            steps = steps.take(40),
            destination = destination
        )
    }

    private fun instructionFor(type: String, modifier: String, exit: Int, road: String): String {
        val on = if (road.isBlank()) "the road" else "onto $road"
        return when (type) {
            "depart" -> "Head ${modifier.ifBlank { "out" }} on ${road.ifBlank { "the road" }}"
            "arrive" -> "Arrive at destination"
            "roundabout", "rotary" -> if (exit > 0) "At the roundabout, take exit $exit ${if (road.isNotBlank()) "onto $road" else ""}".trim() else "Enter the roundabout"
            "merge" -> "Merge ${modifier} $on".replace("  ", " ")
            "on ramp" -> "Take the on-ramp ${modifier} $on".replace("  ", " ")
            "off ramp" -> "Take the exit ${modifier} $on".replace("  ", " ")
            "fork" -> "Keep ${modifier.ifBlank { "straight" }} $on".replace("  ", " ")
            "end of road" -> "At the end of the road, turn ${modifier.ifBlank { "left" }} $on".replace("  ", " ")
            "new name", "continue" -> "Continue on ${road.ifBlank { "the road" }}"
            "turn", "turn slight", "turn sharp", "turn straight", "uturn" -> {
                val dir = if (type == "uturn") "Make a U-turn" else "Turn ${modifier.ifBlank { "right" }}"
                "$dir $on".replace("  ", " ")
            }
            else -> if (road.isNotBlank()) "Continue on $road" else "Continue"
        }
    }
}
