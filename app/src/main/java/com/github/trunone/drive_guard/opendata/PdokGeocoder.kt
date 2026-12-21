package com.github.trunone.drive_guard.opendata

import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/** PDOK Locatieserver geocoder (open Dutch address/place search). */
object PdokGeocoder {
    private const val BASE = "https://api.pdok.nl/bzk/locatieserver/search/v3_1/free"

    fun buildUrl(query: String): String {
        val enc = URLEncoder.encode(query, "UTF-8")
        return "$BASE?q=$enc&rows=6&fl=id,weergavenaam,type,centroide_ll"
    }

    fun search(query: String): List<PlaceResult> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        return parse(OpenDataHttp.getText(buildUrl(q), 15000))
    }

    fun parse(json: String): List<PlaceResult> {
        val root = JSONObject(json)
        val resp = root.optJSONObject("response") ?: return emptyList()
        val docs = resp.optJSONArray("docs") ?: return emptyList()
        val coordRegex = Regex("POINT\\(\\s*([-0-9.]+)\\s+([-0-9.]+)\\s*\\)")
        val out = ArrayList<PlaceResult>()
        val seen = HashSet<String>()
        for (i in 0 until docs.length()) {
            val d = docs.optJSONObject(i) ?: continue
            val name = d.optString("weergavenaam", "").trim()
            val type = d.optString("type", "")
            val m = coordRegex.find(d.optString("centroide_ll", "")) ?: continue
            val lon = m.groupValues[1].toDoubleOrNull() ?: continue
            val lat = m.groupValues[2].toDoubleOrNull() ?: continue
            if (name.isEmpty() || !seen.add(name)) continue
            out.add(PlaceResult(id = d.optString("id", "place_$i"), name = name, type = type, lat = lat, lon = lon))
        }
        return out
    }

    fun formatCoordinates(lat: Double, lon: Double): String = String.format(Locale.US, "%.5f, %.5f", lat, lon)
}
