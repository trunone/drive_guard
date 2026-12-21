package com.github.trunone.drive_guard.opendata

import com.github.trunone.drive_guard.Severity
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

/**
 * Streaming SAX parser for NDW DATEX II v3 situation publications (`actueel_beeld.xml.gz`,
 * `tijdelijke_verkeersmaatregelen_maximum_snelheden.xml.gz`,
 * `tijdelijke_verkeersmaatregelen_afsluitingen.xml.gz`).
 *
 * Only one RoadEvent per <situation> is emitted (the primary situationRecord), which keeps the
 * event list free of per-lane duplicates.
 */
object DatexParser {

    private data class Record(
        val type: String,
        var lat: Double? = null,
        var lon: Double? = null,
        var speedLimit: Int? = null,
        var queueLength: Int? = null,
        var abnormalTrafficType: String? = null,
        var vehicleObstructionType: String? = null,
        var accidentType: String? = null,
        var managementType: String? = null,
        var generalObstructionType: String? = null,
        var reroutingType: String? = null,
        var causeType: String? = null,
        var causeDescription: String? = null,
        var comment: String? = null,
        var reroutingDescription: String? = null,
        var lanesRestricted: Int? = null,
        var lanesOperational: Int? = null,
        var originalLanes: Int? = null,
        var endTime: String? = null,
        var road: String? = null,
        var compliance: String? = null
    )

    private data class Situation(val id: String) {
        var overallSeverity: String? = null
        val records = ArrayList<Record>()
    }

    fun parse(input: InputStream): List<RoadEvent> {
        val handler = Handler()
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = false
        val parser = factory.newSAXParser().xmlReader
        parser.contentHandler = handler
        parser.entityResolver = org.xml.sax.EntityResolver { _, _ -> InputSource(StringReader("")) }
        parser.parse(InputSource(input))
        return handler.events
    }

    private fun local(qName: String): String = qName.substringAfterLast(':')

    private class Handler : DefaultHandler() {
        val events = ArrayList<RoadEvent>()
        private var situation: Situation? = null
        private var record: Record? = null
        private val path = ArrayList<String>()
        private val text = StringBuilder()
        private var capture = false

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            val name = local(qName ?: localName ?: "")
            path.add(name)
            text.setLength(0)
            capture = true
            when (name) {
                "situation" -> {
                    val id = attributes?.getValue("id") ?: attributes?.getValue("Id") ?: "sit_${events.size}"
                    situation = Situation(id)
                }
                "situationRecord" -> {
                    val rawType = attributes?.getValue("xsi:type")
                        ?: attributes?.getValue("type")
                        ?: attributes?.getValue("xsi:type") ?: ""
                    val type = local(rawType)
                    record = Record(type)
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (capture) text.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val name = local(qName ?: localName ?: "")
            val value = text.toString().trim()
            val sit = situation
            val rec = record
            if (value.isNotEmpty()) {
                if (rec != null) {
                    val parent = path.getOrNull(path.size - 2)
                    val parent2 = path.getOrNull(path.size - 3)
                    when (name) {
                        "latitude" -> if (rec.lat == null) rec.lat = value.toDoubleOrNull()
                        "longitude" -> if (rec.lon == null) rec.lon = value.toDoubleOrNull()
                        "posList" -> if (rec.lat == null) {
                            val parts = value.split(Regex("\\s+"))
                            if (parts.size >= 2) {
                                val a = parts[0].toDoubleOrNull()
                                val b = parts[1].toDoubleOrNull()
                                if (a != null && b != null && a in 50.0..54.0 && b in 3.0..8.0) {
                                    rec.lat = a; rec.lon = b
                                } else if (a != null && b != null && b in 50.0..54.0 && a in 3.0..8.0) {
                                    rec.lat = b; rec.lon = a
                                }
                            }
                        }
                        "temporarySpeedLimit" -> rec.speedLimit = value.toFloatOrNull()?.toInt()
                        "queueLength" -> rec.queueLength = value.toFloatOrNull()?.toInt()
                        "abnormalTrafficType" -> rec.abnormalTrafficType = value
                        "vehicleObstructionType" -> rec.vehicleObstructionType = value
                        "accidentType" -> rec.accidentType = value
                        "roadOrCarriagewayOrLaneManagementType" -> rec.managementType = value
                        "generalObstructionType" -> rec.generalObstructionType = value
                        "reroutingManagementType" -> rec.reroutingType = value
                        "causeType" -> rec.causeType = value
                        "overallEndTime" -> if (rec.endTime == null) rec.endTime = value
                        "numberOfLanesRestricted" -> rec.lanesRestricted = value.toIntOrNull()
                        "numberOfOperationalLanes" -> rec.lanesOperational = value.toIntOrNull()
                        "originalNumberOfLanes" -> rec.originalLanes = value.toIntOrNull()
                        "complianceOption" -> rec.compliance = value
                        "roadName", "roadNumber", "roadOrJunctionNumber" -> if (rec.road == null) rec.road = value
                        "value" -> {
                            val inComment = path.contains("comment") || path.contains("generalPublicComment")
                            val inCauseDesc = path.contains("causeDescription")
                            val inRerouting = path.contains("reroutingItineraryDescription")
                            when {
                                inRerouting -> if (rec.reroutingDescription == null) rec.reroutingDescription = value
                                inCauseDesc -> if (rec.causeDescription == null) rec.causeDescription = value
                                inComment -> if (rec.comment == null || parent2 == "values") rec.comment = value
                            }
                        }
                    }
                } else if (sit != null && name == "overallSeverity") {
                    sit.overallSeverity = value
                }
            }
            if (name == "situationRecord") {
                rec?.let { sit?.records?.add(it) }
                record = null
            } else if (name == "situation") {
                sit?.let { buildEvent(it)?.let { ev -> events.add(ev) } }
                situation = null
            }
            if (path.isNotEmpty()) path.removeAt(path.size - 1)
            capture = path.isNotEmpty()
            text.setLength(0)
        }

        private fun buildEvent(sit: Situation): RoadEvent? {
            if (sit.records.isEmpty()) return null
            val primary = sit.records.maxByOrNull { categoryOf(it).first.ordinal * 10 + if (it.lat != null) 1 else 0 }
                ?: return null
            val (category, title, detail) = categoryOf(primary)
            val withCoords = sit.records.firstOrNull { it.lat != null && it.lon != null }
            val lat = withCoords?.lat ?: return null
            val lon = withCoords?.lon ?: return null
            val severity = severityOf(sit.overallSeverity, category)
            val endMs = primary.endTime?.let { parseDateMs(it) }
            return RoadEvent(
                id = sit.id,
                category = category,
                title = title,
                detail = detail,
                lat = lat,
                lon = lon,
                severity = severity,
                speedLimitKph = primary.speedLimit ?: sit.records.firstNotNullOfOrNull { it.speedLimit },
                queueLengthM = primary.queueLength ?: sit.records.firstNotNullOfOrNull { it.queueLength },
                road = primary.road ?: sit.records.firstNotNullOfOrNull { it.road },
                endTimeMs = endMs
            )
        }

        private fun categoryOf(r: Record): Triple<RoadEventCategory, String, String> {
            val t = r.type
            val detailBits = ArrayList<String>()
            r.comment?.takeIf { it.isNotBlank() }?.let { detailBits.add(it) }
            r.causeDescription?.takeIf { it.isNotBlank() && it != r.comment }?.let { detailBits.add(it) }
            val lanes = when {
                r.lanesRestricted != null && r.lanesOperational != null && r.lanesRestricted!! > 0 ->
                    "${r.lanesRestricted} of ${r.lanesRestricted!! + r.lanesOperational!!} lanes closed"
                r.lanesRestricted != null && r.lanesRestricted!! > 0 -> "${r.lanesRestricted} lanes closed"
                r.lanesOperational != null && r.originalLanes != null && r.lanesOperational!! < r.originalLanes!! ->
                    "${r.lanesOperational} of ${r.originalLanes} lanes open"
                else -> null
            }
            lanes?.let { detailBits.add(0, it) }
            val detail = detailBits.distinct().joinToString(" · ").ifEmpty { defaultDetail(t) }

            return when {
                t.contains("Accident", true) || r.accidentType != null ->
                    Triple(RoadEventCategory.ACCIDENT, "Accident", detail.ifEmpty { "Collision reported" })
                r.speedLimit != null || t.contains("SpeedManagement", true) -> {
                    val limit = r.speedLimit
                    val title = if (limit != null) "Temporary speed limit $limit km/h" else "Temporary speed restriction"
                    Triple(RoadEventCategory.TEMP_SPEED_LIMIT, title, detail.ifEmpty { "Temporary traffic measure" })
                }
                t.contains("AbnormalTraffic", true) -> {
                    val title = when (r.abnormalTrafficType) {
                        "stationaryTraffic" -> "Stationary traffic"
                        "queuingTraffic" -> "Queuing traffic"
                        "slowTraffic" -> "Slow traffic"
                        else -> "Traffic jam"
                    }
                    val q = r.queueLength?.takeIf { it > 0 }?.let {
                        if (it >= 1000) "Queue ${"%.1f".format(java.util.Locale.US, it / 1000.0)} km" else "Queue $it m"
                    }
                    Triple(RoadEventCategory.JAM, title, q ?: detail)
                }
                t.contains("VehicleObstruction", true) || t.contains("GeneralObstruction", true) -> {
                    val title = when {
                        r.vehicleObstructionType == "brokenDownVehicle" -> "Broken-down vehicle"
                        r.vehicleObstructionType == "vehicleOnTheWrongWayOrCarriageway" -> "Wrong-way driver"
                        r.vehicleObstructionType != null -> "Vehicle obstruction"
                        else -> "Obstruction on the road"
                    }
                    Triple(RoadEventCategory.OBSTRUCTION, title, detail.ifEmpty { "Obstruction on the road" })
                }
                t.contains("RoadOrCarriagewayOrLaneManagement", true) -> {
                    val mg = r.managementType.orEmpty()
                    val isMaintenance = r.causeType.equals("roadMaintenance", true)
                    when {
                        mg.contains("hardShoulder", true) ->
                            Triple(RoadEventCategory.SHOULDER_RUNNING, "Hard shoulder open", detail.ifEmpty { "Spitsstrook in use" })
                        mg.contains("roadClosed", true) || mg.contains("carriagewayClosure", true) || mg.contains("laneClosures", true) || mg.contains("other", true) -> {
                            val title = when {
                                mg.contains("laneClosures", true) && isMaintenance -> "Roadworks – lane closure"
                                mg.contains("laneClosures", true) -> "Lane closure"
                                isMaintenance -> "Roadworks – road closed"
                                else -> "Road closed"
                            }
                            val cat = if (mg.contains("laneClosures", true) && isMaintenance) RoadEventCategory.ROADWORKS else RoadEventCategory.CLOSURE
                            Triple(cat, title, detail.ifEmpty { "Road authority measure" })
                        }
                        isMaintenance -> Triple(RoadEventCategory.ROADWORKS, "Roadworks", detail.ifEmpty { "Roadworks" })
                        else -> Triple(RoadEventCategory.OTHER, "Road measure", detail.ifEmpty { mg.ifEmpty { "Traffic measure" } })
                    }
                }
                t.contains("MaintenanceWorks", true) || t.contains("ConstructionWorks", true) || r.causeType.equals("roadMaintenance", true) ->
                    Triple(RoadEventCategory.ROADWORKS, "Roadworks", detail.ifEmpty { "Roadworks" })
                t.contains("ReroutingManagement", true) ->
                    Triple(
                        RoadEventCategory.REROUTING,
                        "Detour",
                        r.reroutingDescription ?: detail.ifEmpty { "Follow the detour" }
                    )
                t.contains("Weather", true) ->
                    Triple(RoadEventCategory.WEATHER, "Weather hazard", detail.ifEmpty { "Weather-related road condition" })
                else ->
                    Triple(RoadEventCategory.OTHER, humanize(t).ifEmpty { "Traffic situation" }, detail.ifEmpty { "Traffic situation" })
            }
        }

        private fun defaultDetail(type: String): String = when {
            type.contains("Accident", true) -> "Collision reported"
            else -> ""
        }

        private fun humanize(type: String): String {
            if (type.isBlank()) return ""
            return type.replace(Regex("([a-z])([A-Z])"), "$1 $2").replaceFirstChar { it.uppercase() }
        }

        private fun severityOf(overall: String?, category: RoadEventCategory): Severity {
            val o = overall?.lowercase().orEmpty()
            if (o == "highest" || o == "high") return Severity.CRITICAL
            return when (category) {
                RoadEventCategory.ACCIDENT -> Severity.WARNING
                RoadEventCategory.CLOSURE -> Severity.WARNING
                RoadEventCategory.JAM -> Severity.WARNING
                RoadEventCategory.OBSTRUCTION -> Severity.WARNING
                RoadEventCategory.TEMP_SPEED_LIMIT -> Severity.WARNING
                RoadEventCategory.ROADWORKS -> Severity.WARNING
                RoadEventCategory.SHOULDER_RUNNING -> Severity.INFO
                RoadEventCategory.REROUTING -> Severity.INFO
                RoadEventCategory.WEATHER -> Severity.WARNING
                RoadEventCategory.OTHER -> Severity.INFO
            }
        }

        private fun parseDateMs(iso: String): Long? = try {
            java.time.Instant.parse(iso).toEpochMilli()
        } catch (e: Exception) {
            null
        }
    }
}
