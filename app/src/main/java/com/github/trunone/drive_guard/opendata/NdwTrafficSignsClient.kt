package com.github.trunone.drive_guard.opendata

import org.json.JSONObject

/** NDW Wegkenmerken traffic-sign API client (speed-limit signs A1 within a bounding box). */
object NdwTrafficSignsClient {
    private const val BASE = "https://wegkenmerken.ndw.nu/api/rest/static-road-data/traffic-signs/v4/current-state"

    fun fetch(lat: Double, lon: Double, radiusMeters: Double = 2200.0): List<SpeedLimitSign> {
        val b = GeoUtils.boundingBox(lat, lon, radiusMeters)
        val bbox = "%.5f,%.5f,%.5f,%.5f".format(java.util.Locale.US, b[1], b[0], b[3], b[2])
        val url = "$BASE?rvvCode=A1&bbox=$bbox"
        val text = OpenDataHttp.getText(url, 15000)
        return parse(text)
    }

    fun parse(json: String): List<SpeedLimitSign> {
        val root = JSONObject(json)
        val features = root.optJSONArray("features") ?: return emptyList()
        val out = ArrayList<SpeedLimitSign>(features.length())
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            val props = f.optJSONObject("properties") ?: continue
            val rvv = props.optString("rvvCode", "")
            if (!rvv.equals("A1", ignoreCase = true)) continue
            val status = props.optString("status", "")
            if (status.isNotEmpty() && !status.equals("PLACED", ignoreCase = true)) continue
            val black = props.optString("blackCode", "")
            val speed = Regex("\\d{2,3}").find(black)?.value?.toIntOrNull() ?: continue
            if (speed !in 5..130) continue
            val geom = f.optJSONObject("geometry") ?: continue
            val coords = geom.optJSONArray("coordinates") ?: continue
            if (coords.length() < 2) continue
            val lon = coords.optDouble(0, Double.NaN)
            val lat = coords.optDouble(1, Double.NaN)
            if (lat.isNaN() || lon.isNaN()) continue
            out.add(
                SpeedLimitSign(
                    id = f.optString("id", "sign_$i"),
                    speedKph = speed,
                    roadName = props.optString("roadName", ""),
                    townName = props.optString("townName", ""),
                    lat = lat,
                    lon = lon,
                    bearing = if (props.has("bearing")) props.optInt("bearing") else null
                )
            )
        }
        return out
    }
}
