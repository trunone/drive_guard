package com.github.trunone.drive_guard.ui.hud

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.trunone.drive_guard.sensor.GForceData
import com.github.trunone.drive_guard.ui.GForceMeterCard
import com.github.trunone.drive_guard.ui.TrafficLightDashboard
import com.github.trunone.drive_guard.ui.TrafficLightViewModel
import com.github.trunone.drive_guard.opendata.CameraKind
import com.github.trunone.drive_guard.opendata.OpenDataSnapshot
import com.github.trunone.drive_guard.opendata.RoadEventCategory
import com.github.trunone.drive_guard.opendata.SourceStatus
import java.util.Locale
import kotlin.math.roundToInt

private val panelPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 14.dp)

@Composable
fun NowPanel(snap: OpenDataSnapshot, hud: HudUiState, actions: HudActions, modifier: Modifier = Modifier) {
    LazyColumn(modifier = modifier, contentPadding = panelPadding) {
        if (hud.modelError != null && hud.visionEnabled) {
            item {
                GlassSurface(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    cornerRadius = 16.dp,
                    color = Color(0x33EF4444),
                    borderColor = Color(0x80EF4444),
                    contentPadding = PaddingValues(12.dp)
                ) {
                    Column {
                        Text("AI models missing", color = HudColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            text = hud.modelError,
                            color = HudColors.TextSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = actions.importModel,
                            colors = ButtonDefaults.buttonColors(containerColor = HudColors.Red, contentColor = Color.White),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp)
                        ) { Text("Import model (.tflite)", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }

        // Weather card
        val w = snap.weather
        if (w != null) {
            item {
                GlassSurface(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    cornerRadius = 18.dp,
                    color = HudColors.GlassSoft,
                    contentPadding = PaddingValues(14.dp)
                ) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(w.icon, fontSize = 36.sp)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(
                                        "${w.temperatureC.roundToInt()}°C",
                                        color = HudColors.TextPrimary,
                                        fontSize = 26.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        w.description,
                                        color = HudColors.TextSecondary,
                                        fontSize = 14.sp,
                                        modifier = Modifier.padding(bottom = 3.dp)
                                    )
                                }
                                Text(
                                    "Feels like ${w.apparentC.roundToInt()}°C · Wind ${w.windKmh.roundToInt()} km/h ${windDirectionLabel(w.windDirectionDeg)} · Gusts ${w.windGustKmh.roundToInt()} km/h",
                                    color = HudColors.TextSecondary,
                                    fontSize = 11.5.sp
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            w.precipProbabilityNextHour?.let { MiniStat("☔", "$it%", "next hour") }
                            w.humidity?.let { MiniStat("💧", "$it%", "humidity") }
                            w.visibilityM?.let { MiniStat("👁", formatVis(it), "visibility") }
                        }
                        if (w.roadRisk != null) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(HudColors.Amber.copy(alpha = 0.18f))
                                    .border(1.dp, HudColors.Amber.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("⚠️", fontSize = 14.sp)
                                Spacer(Modifier.width(8.dp))
                                Text("Road weather: ${w.roadRisk}", color = HudColors.Amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (w.hourly.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                w.hourly.forEach { h ->
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(HudColors.Chip)
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Text(h.timeLabel, color = HudColors.TextSecondary, fontSize = 10.sp)
                                        Text(com.github.trunone.drive_guard.opendata.OpenMeteoClient.icon(h.weatherCode, true), fontSize = 16.sp)
                                        Text("${h.tempC.roundToInt()}°", color = HudColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        Text("💧${h.precipProbability}%", color = HudColors.Accent, fontSize = 9.5.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Speed limit + active alerts
        item {
            val limit = snap.currentSpeedLimitKph
            val speed = snap.speedKmh
            val over = limit != null && speed != null && speed > limit + 5f
            GlassSurface(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                cornerRadius = 18.dp,
                color = HudColors.GlassSoft,
                contentPadding = PaddingValues(14.dp)
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SpeedLimitBadge(limit, over, size = 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                if (limit != null) "Current limit $limit km/h" else "Speed limit unknown",
                                color = HudColors.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                when {
                                    snap.speedLimitSources.isNotEmpty() -> snap.speedLimitSources.joinToString(" · ")
                                    else -> "Needs nearby NDW A1 signs or temporary limits"
                                },
                                color = HudColors.TextSecondary,
                                fontSize = 11.5.sp
                            )
                        }
                        if (speed != null) {
                            Text(
                                "${speed.roundToInt()} km/h",
                                color = if (over) HudColors.Red else HudColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    ThinDivider()
                    Spacer(Modifier.height(8.dp))
                    val alerts = hud.activeAlerts
                    if (alerts.isEmpty()) {
                        Text("No active alerts", color = HudColors.TextSecondary, fontSize = 12.5.sp)
                    } else {
                        alerts.take(4).forEach { a ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(severityEmoji(a.severity), fontSize = 14.sp)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    a.message,
                                    color = severityColor(a.severity),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Nearest events
        val nearest = snap.events.filter { it.distanceM != null }.sortedBy { it.distanceM }.take(4)
        if (nearest.isNotEmpty()) {
            item { SectionHeader("Nearest traffic", trailing = "${snap.events.size} NDW events") }
            items(nearest) { ev ->
                ListItemRow(
                    emoji = categoryEmoji(ev.category),
                    accent = categoryColor(ev.category),
                    title = ev.title,
                    subtitle = ev.detail,
                    trailing = formatDistance(ev.distanceM),
                    trailingColor = HudColors.Accent
                )
            }
        }

        // Data sources footer
        item {
            SectionHeader("Open data sources", trailing = "Updated ${clockTime(System.currentTimeMillis())}")
            Column(modifier = Modifier.fillMaxWidth()) {
                val order = listOf(
                    "ndw_actueel", "ndw_temp_speed", "ndw_closures", "ndw_matrix", "ndw_travel",
                    "ndw_signs", "osm_overpass", "rdw_parking", "rdw_zones", "open_meteo", "osrm_route"
                )
                order.mapNotNull { snap.sources[it] }.chunked(2).forEach { rowItems ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        rowItems.forEach { src ->
                            SourceChip(src, Modifier.weight(1f))
                        }
                        if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Data: NDW Open Data (DATEX II, Wegkenmerken), © OpenStreetMap contributors (ODbL), RDW Open Data Parkeren (CC0), Open-Meteo (CC BY 4.0), PDOK, OSRM.",
                    color = HudColors.TextMuted,
                    fontSize = 10.sp,
                    lineHeight = 13.sp
                )
            }
        }
    }
}

@Composable
private fun MiniStat(emoji: String, value: String, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(emoji, fontSize = 13.sp)
        Spacer(Modifier.width(4.dp))
        Column {
            Text(value, color = HudColors.TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            Text(label, color = HudColors.TextMuted, fontSize = 9.sp)
        }
    }
}

private fun formatVis(m: Double): String =
    if (m >= 1000.0) String.format(Locale.US, "%.0f km", m / 1000.0) else "${m.roundToInt()} m"

@Composable
private fun SourceChip(src: SourceStatus, modifier: Modifier = Modifier) {
    val color = when {
        src.error != null -> HudColors.Red
        src.ok -> HudColors.Green
        else -> HudColors.TextMuted
    }
    Row(modifier = modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(
            text = src.name + if (src.error != null) " – ${src.error}" else if (src.ok) " (${src.itemCount})" else "",
            color = if (src.error != null) HudColors.Red.copy(alpha = 0.9f) else HudColors.TextSecondary,
            fontSize = if (src.error != null) 9.sp else 10.5.sp,
            lineHeight = 11.5.sp,
            maxLines = if (src.error != null) 2 else 1
        )
    }
}

@Composable
fun TrafficPanel(snap: OpenDataSnapshot, modifier: Modifier = Modifier) {
    LazyColumn(modifier = modifier, contentPadding = panelPadding) {
        val events = snap.events.filter { it.distanceM != null }.sortedBy { it.distanceM }
        val near = events.take(60)
        if (near.isEmpty()) {
            item { EmptyHint("No NDW traffic events loaded yet. Pull 'Refresh all' in Settings if this persists.") }
        } else {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RoadEventCategory.values().forEach { cat ->
                        val count = events.count { it.category == cat }
                        if (count > 0) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(categoryColor(cat).copy(alpha = 0.18f))
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(categoryEmoji(cat), fontSize = 11.sp)
                                Spacer(Modifier.width(4.dp))
                                Text("$count", color = HudColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            items(near) { ev ->
                ListItemRow(
                    emoji = categoryEmoji(ev.category),
                    accent = categoryColor(ev.category),
                    title = ev.title,
                    subtitle = buildString {
                        if (ev.detail.isNotBlank()) append(ev.detail)
                        val q = ev.queueLengthM
                        if (q != null && q > 0 && !ev.detail.contains("Queue")) {
                            if (isNotEmpty()) append(" · ")
                            append(if (q >= 1000) "Queue ${String.format(Locale.US, "%.1f", q / 1000.0)} km" else "Queue $q m")
                        }
                        if (ev.endTimeMs != null && isNotEmpty()) append(" · until ${clockTime(ev.endTimeMs)}")
                    },
                    trailing = formatDistance(ev.distanceM),
                    trailingColor = HudColors.Accent
                )
            }
        }
        if (snap.matrixSigns.isNotEmpty()) {
            item { SectionHeader("Matrix signs", trailing = "${snap.matrixSigns.size} active") }
            items(snap.matrixSigns.take(24)) { m ->
                ListItemRow(
                    emoji = if (m.lanesClosed > 0) "⛔" else "📟",
                    accent = if (m.lanesClosed > 0) HudColors.Red else HudColors.Amber,
                    title = "${m.road} ${m.carriageway} · km ${String.format(Locale.US, "%.1f", m.km)}" + if (m.displays.contains("closed", true)) "" else "",
                    subtitle = m.displays,
                    trailing = m.speedLimitKph?.let { "$it km/h" }
                )
            }
        }
        if (snap.travelTimes.isNotEmpty()) {
            item { SectionHeader("Biggest travel-time delays", trailing = "NDW · ${snap.travelTimeTotalSites} routes") }
            items(snap.travelTimes) { t ->
                ListItemRow(
                    emoji = "⏱️",
                    accent = HudColors.Orange,
                    title = t.name,
                    subtitle = "Now ${formatMinutes(t.currentSec)} · normally ${formatMinutes(t.referenceSec)}",
                    trailing = "+${formatMinutes(t.delaySec.toDouble())}",
                    trailingColor = if (t.delayPercent >= 50) HudColors.Red else HudColors.Orange
                )
            }
        }
    }
}

@Composable
fun CamerasPanel(snap: OpenDataSnapshot, modifier: Modifier = Modifier) {
    LazyColumn(modifier = modifier, contentPadding = panelPadding) {
        val cams = snap.speedCameras.filter { it.distanceM != null }.sortedBy { it.distanceM }
        item { SectionHeader("Speed cameras nearby", trailing = "OpenStreetMap · ${cams.size}") }
        if (cams.isEmpty()) {
            item { EmptyHint("No speed cameras or average-speed checks mapped within range.") }
        } else {
            items(cams) { cam ->
                val avg = cam.kind == CameraKind.AVERAGE_SPEED
                ListItemRow(
                    emoji = if (avg) "🎯" else "📷",
                    accent = if (avg) HudColors.Purple else HudColors.Pink,
                    title = cam.name,
                    subtitle = (if (avg) "Average-speed section" else "Fixed speed camera") +
                        (cam.maxSpeedKph?.let { " · $it km/h" } ?: ""),
                    trailing = formatDistance(cam.distanceM),
                    trailingColor = HudColors.Accent
                )
            }
        }
    }
}

@Composable
fun ParkingPanel(snap: OpenDataSnapshot, modifier: Modifier = Modifier) {
    LazyColumn(modifier = modifier, contentPadding = panelPadding) {
        item {
            val zone = snap.parkingZone
            GlassSurface(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                cornerRadius = 16.dp,
                color = if (zone != null) HudColors.Blue.copy(alpha = 0.18f) else HudColors.GlassSoft,
                borderColor = if (zone != null) HudColors.Blue.copy(alpha = 0.5f) else HudColors.Border,
                contentPadding = PaddingValues(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (zone != null) "🅿️" else "🚗", fontSize = 20.sp)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (zone != null) "Parking zone: ${zone.areaName}" else "Not inside a mapped paid parking zone",
                            color = HudColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        val sub = listOfNotNull(zone?.usage, zone?.regulation).joinToString(" · ")
                        Text(
                            if (sub.isNotBlank()) sub else "RDW Open Data Parkeren (zones & regulations)",
                            color = HudColors.TextSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                }
            }
        }
        item { SectionHeader("Parking garages & locations", trailing = "RDW · nearest ${snap.parkingLocations.size}") }
        if (snap.parkingLocations.isEmpty()) {
            item { EmptyHint("No RDW parking locations loaded yet.") }
        } else {
            items(snap.parkingLocations) { p ->
                ListItemRow(
                    emoji = "🅿️",
                    accent = HudColors.Blue,
                    title = p.name,
                    subtitle = p.usage,
                    trailing = formatDistance(p.distanceM),
                    trailingColor = HudColors.Accent
                )
            }
        }
        item { SectionHeader("EV charging stations", trailing = "OpenStreetMap · nearest ${snap.evChargers.size}") }
        if (snap.evChargers.isEmpty()) {
            item { EmptyHint("No EV charging stations mapped within range.") }
        } else {
            items(snap.evChargers.take(14)) { ev ->
                val sub = listOfNotNull(
                    ev.operator,
                    ev.capacity?.let { "$it sockets" },
                    ev.powerKw?.let { "${it.roundToInt()} kW" }
                ).joinToString(" · ")
                ListItemRow(
                    emoji = "⚡",
                    accent = HudColors.Emerald,
                    title = ev.name,
                    subtitle = sub,
                    trailing = formatDistance(ev.distanceM),
                    trailingColor = HudColors.Accent
                )
            }
        }
    }
}

@Composable
fun RoutePanel(snap: OpenDataSnapshot, actions: HudActions, modifier: Modifier = Modifier) {
    var query by rememberSaveable { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    LazyColumn(modifier = modifier, contentPadding = panelPadding) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        if (it.length >= 2) actions.searchDestination(it) else if (it.isEmpty()) actions.searchDestination("")
                    },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Search destination (PDOK)…", fontSize = 13.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        keyboard?.hide()
                        actions.searchDestination(query)
                    })
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        keyboard?.hide()
                        actions.searchDestination(query)
                    },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.height(48.dp)
                ) { Text("Go", fontWeight = FontWeight.Bold) }
            }
        }
        if (snap.searchLoading) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = HudColors.Accent)
                    Spacer(Modifier.width(8.dp))
                    Text("Searching PDOK…", color = HudColors.TextSecondary, fontSize = 12.sp)
                }
            }
        }
        snap.searchError?.let { err ->
            item { Text(err, color = HudColors.Red, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp)) }
        }
        if (snap.searchResults.isNotEmpty()) {
            item { SectionHeader("Search results") }
            items(snap.searchResults) { place ->
                ListItemRow(
                    emoji = "📍",
                    accent = HudColors.Blue,
                    title = place.name,
                    subtitle = place.type,
                    trailing = "Route",
                    trailingColor = HudColors.Accent,
                    onClick = { actions.selectPlace(place) }
                )
            }
        }
        item { SectionHeader("Active route", trailing = "OSRM") }
        if (snap.routeLoading) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = HudColors.Accent)
                    Spacer(Modifier.width(8.dp))
                    Text("Calculating route…", color = HudColors.TextSecondary, fontSize = 12.sp)
                }
            }
        }
        snap.routeError?.let { err ->
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                    Text(err, color = HudColors.Red, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    OutlinedButton(
                        onClick = actions.retryRoute,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                        modifier = Modifier.height(32.dp)
                    ) { Text("Retry", fontSize = 12.sp) }
                }
            }
        }
        val route = snap.route
        if (route != null) {
            item {
                GlassSurface(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    cornerRadius = 16.dp,
                    color = HudColors.Accent.copy(alpha = 0.12f),
                    borderColor = HudColors.Accent.copy(alpha = 0.4f),
                    contentPadding = PaddingValues(12.dp)
                ) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("🧭", fontSize = 20.sp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                route.destinationName,
                                color = HudColors.TextPrimary,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = actions.clearRoute,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp)
                            ) { Text("Clear", fontSize = 11.sp) }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                            RouteMetric(formatKm(route.distanceM), "distance")
                            RouteMetric(formatMinutes(route.durationSec), "duration")
                            RouteMetric(etaClock(System.currentTimeMillis(), route.durationSec), "ETA")
                        }
                    }
                }
            }
            if (route.steps.isNotEmpty()) {
                item { SectionHeader("Directions", trailing = "${route.steps.size} steps") }
                items(route.steps.take(18).mapIndexed { i, s -> i to s }) { (idx, step) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp, horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(HudColors.Chip),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("${idx + 1}", color = HudColors.Accent, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            step.instruction,
                            color = HudColors.TextPrimary,
                            fontSize = 12.5.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(formatKm(step.distanceM), color = HudColors.TextSecondary, fontSize = 11.5.sp)
                    }
                }
            }
        } else if (!snap.routeLoading && snap.routeError == null) {
            item { EmptyHint("Search a destination above to plan a route with OSRM.") }
        }
    }
}

@Composable
private fun RouteMetric(value: String, label: String) {
    Column {
        Text(value, color = HudColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
        Text(label, color = HudColors.TextSecondary, fontSize = 10.sp)
    }
}

@Composable
fun DrivePanel(
    trafficLightViewModel: TrafficLightViewModel,
    gForce: GForceData,
    actions: HudActions,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TrafficLightDashboard(viewModel = trafficLightViewModel)
        Spacer(Modifier.height(10.dp))
        GForceMeterCard(
            data = gForce,
            onCalibrate = actions.calibrateGForce,
            onResetPeaks = actions.resetGForcePeaks
        )
        Spacer(Modifier.height(8.dp))
    }
}
