package com.github.trunone.drive_guard.opendata

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.io.StringReader
import java.time.Instant
import javax.xml.parsers.SAXParserFactory

/**
 * Parses NDW `Matrixsignaalinformatie.xml.gz` (variable message sign events) into the active
 * (non-blank) displays. Each sign uuid can appear many times (location definition + every state
 * change); only the latest state per sign is kept.
 */
object MatrixSignsParser {

    data class MatrixSignsResult(val activeSigns: List<MatrixSignInfo>, val totalSigns: Int)

    private data class SignState(
        var road: String = "",
        var carriageway: String = "",
        var lane: String = "",
        var km: Double = 0.0,
        var displayType: String? = null,
        var displayText: String = "",
        var displayTs: Long = 0L,
        var updatedAt: Long = 0L
    )

    fun parse(input: InputStream): MatrixSignsResult {
        val handler = Handler()
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = false
        val parser = factory.newSAXParser().xmlReader
        parser.contentHandler = handler
        parser.entityResolver = org.xml.sax.EntityResolver { _, _ -> InputSource(StringReader("")) }
        parser.parse(InputSource(input))
        val active = handler.signs.values
            .filter { it.displayType != null && it.displayType != "blank" && it.displayType != "lane_open" }
            .map { s ->
                MatrixSignInfo(
                    id = s.hashCode().toString(),
                    road = s.road.ifEmpty { "?" },
                    carriageway = s.carriageway,
                    km = s.km,
                    displays = describe(s.displayType, s.displayText, s.lane),
                    speedLimitKph = if (s.displayType == "speedlimit") s.displayText.toIntOrNull() else null,
                    lanesClosed = if (s.displayType == "lane_closed" || s.displayType == "lane_closed_ahead") 1 else 0,
                    updatedAtMs = s.updatedAt
                )
            }
            .sortedWith(compareBy({ it.road }, { it.km }))
        return MatrixSignsResult(active.take(80), handler.signs.size)
    }

    private fun describe(type: String?, text: String, lane: String): String = when (type) {
        "speedlimit" -> if (text.isNotBlank()) "$text km/h" else "Speed limit"
        "lane_closed" -> "Lane closed"
        "lane_closed_ahead" -> "Lane closed ahead"
        "merge_left" -> "Merge left"
        "merge_right" -> "Merge right"
        "restriction_end" -> "End of restriction"
        "lane_open" -> "Lane open"
        "blank" -> "Blank"
        else -> text.ifBlank { type ?: "Sign" }
    }

    private fun local(qName: String): String = qName.substringAfterLast(':')

    private fun parseIso(s: String): Long = try {
        Instant.parse(s.trim()).toEpochMilli()
    } catch (e: Exception) {
        0L
    }

    private class Handler : DefaultHandler() {
        val signs = HashMap<String, SignState>()
        private val path = ArrayList<String>()
        private val text = StringBuilder()

        // current event
        private var uuid: String? = null
        private var tsEvent: Long = 0L
        private var tsState: Long = 0L
        private var evRoad: String? = null
        private var evCarriageway: String? = null
        private var evLane: String? = null
        private var evKm: Double? = null
        private var evDisplayType: String? = null
        private var evDisplayText: String = ""

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            val name = local(qName ?: localName ?: "")
            path.add(name)
            text.setLength(0)
            when (name) {
                "event" -> {
                    uuid = null; tsEvent = 0L; tsState = 0L
                    evRoad = null; evCarriageway = null; evLane = null; evKm = null
                    evDisplayType = null; evDisplayText = ""
                }
                "display" -> evDisplayType = null
                "blank", "lane_open", "lane_closed", "lane_closed_ahead", "merge_left", "merge_right", "restriction_end", "speedlimit" -> {
                    if (path.getOrNull(path.size - 2) == "display" || path.contains("display")) {
                        evDisplayType = name
                    }
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            text.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val name = local(qName ?: localName ?: "")
            val value = text.toString().trim()
            val parent = path.getOrNull(path.size - 2)
            when (name) {
                "ts_event" -> tsEvent = parseIso(value)
                "ts_state" -> tsState = parseIso(value)
                "uuid" -> if (parent == "sign_id") uuid = value
                "road" -> if (parent == "lanelocation") evRoad = value
                "carriageway" -> if (parent == "lanelocation") evCarriageway = value
                "lane" -> if (parent == "lanelocation") evLane = value
                "km" -> if (parent == "lanelocation") evKm = value.toDoubleOrNull()
                "speedlimit", "blank", "lane_open", "lane_closed", "lane_closed_ahead", "merge_left", "merge_right", "restriction_end" -> {
                    if (evDisplayType == name) evDisplayText = value
                }
                "event" -> commitEvent()
            }
            if (path.isNotEmpty()) path.removeAt(path.size - 1)
            text.setLength(0)
        }

        private fun commitEvent() {
            val id = uuid ?: return
            val state = signs.getOrPut(id) { SignState() }
            if (evRoad != null) {
                state.road = evRoad!!
                state.carriageway = evCarriageway ?: state.carriageway
                state.lane = evLane ?: state.lane
                state.km = evKm ?: state.km
            }
            val ts = if (tsState > 0) tsState else tsEvent
            if (evDisplayType != null && ts >= state.displayTs) {
                state.displayType = evDisplayType
                state.displayText = evDisplayText
                state.displayTs = ts
                state.updatedAt = ts
            }
        }
    }
}

object NdwMatrixSignsClient {
    const val URL = "https://opendata.ndw.nu/Matrixsignaalinformatie.xml.gz"

    fun fetch(): MatrixSignsParser.MatrixSignsResult = OpenDataHttp.openStream(URL, 25000).use { MatrixSignsParser.parse(it) }
}
