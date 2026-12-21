package com.github.trunone.drive_guard.opendata

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

/**
 * Streaming SAX parser for NDW travel-time feeds (`traveltime.xml.gz` DATEX II v2.3 and the
 * newer `reistijden_meetgegevens.xml.gz` v3). Both publish one `siteMeasurements` element per
 * route with the current travel time duration followed by the normally expected duration.
 * Only the most delayed routes are kept in memory so the 60 MB XML never has to be buffered.
 */
object TravelTimeParser {

    fun parse(input: InputStream, topCount: Int = 10): TravelTimeResult {
        val handler = Handler(topCount)
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = false
        val parser = factory.newSAXParser().xmlReader
        parser.contentHandler = handler
        parser.entityResolver = org.xml.sax.EntityResolver { _, _ -> InputSource(StringReader("")) }
        parser.parse(InputSource(input))
        return TravelTimeResult(handler.totalSites, handler.topDelays())
    }

    fun prettyName(id: String): String {
        val parts = id.split('_').filter { it.isNotBlank() }
        if (parts.isEmpty()) return id
        val rest = if (parts.size > 1 && parts[0].matches(Regex("[A-Z]{2,5}\\d{2,3}"))) parts.drop(1) else parts
        val cleaned = rest.joinToString(" ")
            .replace('_', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        return cleaned.ifEmpty { id }.take(48)
    }

    private data class Raw(val id: String, val cur: Double, val ref: Double) {
        val delay: Double get() = cur - ref
    }

    private class Handler(private val topCount: Int) : DefaultHandler() {
        var totalSites = 0
        private val kept = ArrayList<Raw>()
        private var siteId: String? = null
        private val durations = ArrayList<Double>()
        private var inSite = false
        private val text = StringBuilder()

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            val name = local(qName ?: localName ?: "")
            text.setLength(0)
            when (name) {
                "siteMeasurements" -> {
                    inSite = true
                    siteId = null
                    durations.clear()
                }
                "measurementSiteReference" -> if (inSite) {
                    siteId = attributes?.getValue("id")
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inSite) text.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val name = local(qName ?: localName ?: "")
            if (inSite && name == "duration") {
                text.toString().trim().toDoubleOrNull()?.let { if (durations.size < 2) durations.add(it) }
            }
            if (name == "siteMeasurements") {
                totalSites++
                val id = siteId
                if (id != null && durations.size >= 2) {
                    val cur = durations[0]
                    val ref = durations[1]
                    if (cur > 0.0 && ref > 0.0 && cur < 86_400.0 && ref < 86_400.0) {
                        val raw = Raw(id, cur, ref)
                        kept.add(raw)
                        if (kept.size > topCount * 4) prune()
                    }
                }
                inSite = false
            }
            text.setLength(0)
        }

        private fun prune() {
            kept.sortByDescending { it.delay }
            while (kept.size > topCount) kept.removeAt(kept.size - 1)
        }

        fun topDelays(): List<TravelTimeItem> {
            prune()
            return kept.map { r ->
                TravelTimeItem(
                    id = r.id,
                    name = prettyName(r.id),
                    currentSec = r.cur,
                    referenceSec = r.ref,
                    delaySec = Math.round(r.delay).toInt().coerceAtLeast(0),
                    delayPercent = if (r.ref > 0) Math.round((r.delay / r.ref) * 100.0).toInt().coerceAtLeast(0) else 0
                )
            }.sortedByDescending { it.delaySec }
        }

        private fun local(qName: String): String = qName.substringAfterLast(':')
    }
}

object NdwTravelTimeClient {
    const val URL_V3 = "https://opendata.ndw.nu/reistijden_meetgegevens.xml.gz"
    const val URL_V2 = "https://opendata.ndw.nu/traveltime.xml.gz"

    fun fetch(): TravelTimeResult = try {
        OpenDataHttp.openStream(URL_V3, 30000).use { TravelTimeParser.parse(it, 10) }
    } catch (e: Exception) {
        OpenDataHttp.openStream(URL_V2, 30000).use { TravelTimeParser.parse(it, 10) }
    }
}
