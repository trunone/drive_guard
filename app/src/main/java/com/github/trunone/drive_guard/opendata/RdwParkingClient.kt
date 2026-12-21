package com.github.trunone.drive_guard.opendata

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * RDW Open Data Parkeren (CC0):
 *  - GEO Parkeer Garages (`t5pc-eb34`): parking garages/locations with coordinates and names
 *  - Parking zones (`nsk3-v9n7` + `adw6-9hsg` + `qtex-qwd8` + `yefi-qfiq` + `qidm-7mkf` +
 *    `mz4f-59fw`): polygon containment gives the current zone, usage purpose and regulation.
 */
object RdwParkingClient {
    private const val GARAGES_URL = "https://opendata.rdw.nl/resource/t5pc-eb34.json?%24limit=1000"

    private val USAGE_LABELS = mapOf(
        "GARAGEP" to "Parking garage",
        "BETAALDP" to "Paid parking",
        "VERGUNP" to "Permit holders",
        "PARKEREN" to "Parking",
        "PARKRIDE" to "Park & Ride",
        "CARPOOL" to "Carpool parking",
        "ZONEP" to "Zone parking"
    )

    fun usageLabel(usageId: String?): String {
        if (usageId.isNullOrBlank()) return "Parking"
        return USAGE_LABELS[usageId] ?: usageId
    }

    fun fetchGarages(): List<ParkingLocation> {
        val text = OpenDataHttp.getText(GARAGES_URL, 15000)
        return parseGarages(text)
    }

    fun parseGarages(json: String): List<ParkingLocation> {
        val arr = JSONArray(json)
        val out = ArrayList<ParkingLocation>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val loc = o.optJSONObject("location") ?: continue
            val lat = loc.optString("latitude", "").toDoubleOrNull() ?: continue
            val lon = loc.optString("longitude", "").toDoubleOrNull() ?: continue
            val name = o.optString("areadesc", "").ifBlank { "Parking ${o.optString("areaid", "")}" }
            out.add(
                ParkingLocation(
                    id = "${o.optString("areamanagerid")}_${o.optString("areaid")}",
                    name = name,
                    usage = usageLabel(o.optString("usageid", "")),
                    lat = lat,
                    lon = lon
                )
            )
        }
        return out
    }
}

/** In-memory index of RDW parking-zone polygons, built from cached Socrata JSON files. */
class RdwParkingZoneIndex(
    private val areaNames: Map<String, String>,
    private val areaUsage: Map<String, String>,
    private val areaRegulationId: Map<String, String>,
    private val regulationNames: Map<String, String>,
    private val usageNames: Map<String, String>,
    private val polygons: Map<String, List<List<LatLon>>>
) {
    fun areaCount(): Int = polygons.size

    fun findZone(lat: Double, lon: Double): ParkingZoneInfo? {
        for ((key, rings) in polygons) {
            // polygons stored as [outerRing, hole...]; treat holes as exclusions
            if (rings.isEmpty()) continue
            if (!GeoUtils.pointInPolygon(lat, lon, rings[0])) continue
            var inHole = false
            for (i in 1 until rings.size) {
                if (GeoUtils.pointInPolygon(lat, lon, rings[i])) { inHole = true; break }
            }
            if (inHole) continue
            val regId = areaRegulationId[key]
            return ParkingZoneInfo(
                areaName = areaNames[key] ?: "Parking zone",
                usage = areaUsage[key]?.let { usageNames[it] ?: RdwParkingClient.usageLabel(it) },
                regulation = regId?.let { regulationNames["${key.substringBefore('|')}|$it"] ?: it }
            )
        }
        return null
    }

    companion object {
        private const val CACHE_DIR = "open_data_cache"
        private const val MAX_AGE_MS = 7L * 24 * 3600 * 1000

        private data class Dataset(val file: String, val url: String)

        private val DATASETS = listOf(
            Dataset("rdw_zone_geometry.json", "https://opendata.rdw.nl/resource/nsk3-v9n7.json?%24limit=20000"),
            Dataset("rdw_zone_areas.json", "https://opendata.rdw.nl/resource/adw6-9hsg.json?%24limit=20000"),
            Dataset("rdw_zone_arearegulation.json", "https://opendata.rdw.nl/resource/qtex-qwd8.json?%24limit=30000"),
            Dataset("rdw_zone_regulations.json", "https://opendata.rdw.nl/resource/yefi-qfiq.json?%24limit=10000"),
            Dataset("rdw_zone_usage.json", "https://opendata.rdw.nl/resource/qidm-7mkf.json?%24limit=10000"),
            Dataset("rdw_zone_area_usage.json", "https://opendata.rdw.nl/resource/mz4f-59fw.json?%24limit=20000")
        )

        /** Loads the cached datasets (downloading when missing/stale) and builds the zone index. */
        fun load(context: Context, forceRefresh: Boolean = false): RdwParkingZoneIndex {
            val dir = File(context.filesDir, CACHE_DIR).apply { mkdirs() }
            val now = System.currentTimeMillis()
            val files = HashMap<String, File>()
            for (ds in DATASETS) {
                val f = File(dir, ds.file)
                val stale = !f.exists() || f.length() < 32 || (now - f.lastModified()) > MAX_AGE_MS
                if (forceRefresh || stale) {
                    try {
                        val text = OpenDataHttp.getText(ds.url, 40000)
                        val tmp = File(dir, ds.file + ".tmp")
                        tmp.writeText(text)
                        if (f.exists()) f.delete()
                        tmp.renameTo(f)
                    } catch (e: Exception) {
                        // Keep a stale cache when downloading fails; if there is none, propagate.
                        if (!f.exists() || f.length() < 32) throw e
                    }
                }
                files[ds.file] = f
            }
            return buildIndex(files)
        }

        fun buildIndex(files: Map<String, File>): RdwParkingZoneIndex {
            val areaNames = HashMap<String, String>()
            val areaUsage = HashMap<String, String>()
            val areaRegulationId = HashMap<String, String>()
            val regulationNames = HashMap<String, String>()
            val usageNames = HashMap<String, String>()
            val polygons = HashMap<String, List<List<LatLon>>>()

            files["rdw_zone_areas.json"]?.let { f ->
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val key = "${o.optString("areamanagerid")}|${o.optString("areaid")}"
                    areaNames[key] = o.optString("areadesc", "").ifBlank { "Parking zone" }
                }
            }
            files["rdw_zone_usage.json"]?.let { f ->
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("usageid", "")
                    val desc = o.optString("usageiddesc", "")
                    if (id.isNotEmpty() && desc.isNotEmpty() && !usageNames.containsKey(id)) usageNames[id] = desc
                }
            }
            files["rdw_zone_area_usage.json"]?.let { f ->
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val key = "${o.optString("areamanagerid")}|${o.optString("areaid")}"
                    areaUsage.putIfAbsent(key, o.optString("usageid", ""))
                }
            }
            files["rdw_zone_regulations.json"]?.let { f ->
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val key = "${o.optString("areamanagerid")}|${o.optString("regulationid")}"
                    regulationNames.putIfAbsent(key, o.optString("regulationdesc", ""))
                }
            }
            files["rdw_zone_arearegulation.json"]?.let { f ->
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val key = "${o.optString("areamanagerid")}|${o.optString("areaid")}"
                    areaRegulationId.putIfAbsent(key, o.optString("regulationid", ""))
                }
            }
            files["rdw_zone_geometry.json"]?.let { f ->
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val wkt = o.optString("areageometryastext", "")
                    if (!wkt.startsWith("POLYGON", ignoreCase = true) && !wkt.startsWith("MULTIPOLYGON", ignoreCase = true)) continue
                    val key = "${o.optString("areamanagerid")}|${o.optString("areaid")}"
                    val rings = parseWktPolygons(wkt)
                    if (rings.isNotEmpty()) polygons[key] = rings
                }
            }
            return RdwParkingZoneIndex(areaNames, areaUsage, areaRegulationId, regulationNames, usageNames, polygons)
        }

        /** Parses WKT POLYGON / MULTIPOLYGON into rings of LatLon (WKT is lon lat). */
        fun parseWktPolygons(wkt: String): List<List<LatLon>> {
            val rings = ArrayList<List<LatLon>>()
            // Split parenthesised coordinate groups: each (...) group that contains "," separated "x y" pairs.
            val groupRegex = Regex("\\(([^()]+)\\)")
            for (m in groupRegex.findAll(wkt)) {
                val body = m.groupValues[1].trim()
                if (body.isEmpty()) continue
                val pts = ArrayList<LatLon>()
                for (pair in body.split(',')) {
                    val nums = pair.trim().split(Regex("\\s+"))
                    if (nums.size < 2) continue
                    val lon = nums[0].toDoubleOrNull() ?: continue
                    val lat = nums[1].toDoubleOrNull() ?: continue
                    pts.add(LatLon(lat, lon))
                }
                if (pts.size >= 3) rings.add(pts)
            }
            return rings
        }
    }
}
