package com.github.trunone.drive_guard.ui.hud

import androidx.compose.foundation.background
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
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.trunone.drive_guard.R
import com.github.trunone.drive_guard.opendata.CameraKind
import com.github.trunone.drive_guard.opendata.OpenDataSnapshot
import com.github.trunone.drive_guard.opendata.RoadEventCategory
import com.github.trunone.drive_guard.opendata.SourceStatus
import com.github.trunone.drive_guard.opendata.WeatherInfo
import com.github.trunone.drive_guard.sensor.GForceData
import com.github.trunone.drive_guard.ui.GForceMeterCard
import com.github.trunone.drive_guard.ui.TrafficLightDashboard
import com.github.trunone.drive_guard.ui.TrafficLightViewModel
import java.util.Locale
import kotlin.math.roundToInt

private val panelPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp)

@Composable
private fun PanelCard(
    modifier: Modifier = Modifier,
    color: Color = HudColors.Card,
    borderColor: Color = HudColors.Border,
    content: @Composable () -> Unit
) {
    GlassSurface(
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        cornerRadius = 18.dp,
        color = color,
        borderColor = borderColor,
        contentPadding = PaddingValues(14.dp)
    ) {
        content()
    }
}

@Composable
private fun IconDisc(painter: androidx.compose.ui.graphics.painter.Painter, accent: Color, size: Int = 36) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painter,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size((size * 0.52f).dp)
        )
    }
}

// -------------------------------------------------------------------------------------------------
// Now
// -------------------------------------------------------------------------------------------------

@Composable
fun NowPanel(snap: OpenDataSnapshot, hud: HudUiState, actions: HudActions, modifier: Modifier = Modifier) {
    LazyColumn(modifier = modifier, contentPadding = panelPadding) {
        if (hud.modelError != null && hud.visionEnabled) {
            item {
                PanelCard(
                    color = HudColors.Red.copy(alpha = 0.12f),
                    borderColor = HudColors.Red.copy(alpha = 0.4f)
                ) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = painterResource(R.drawable.ic_warning),
                                contentDescription = null,
                                tint = HudColors.Red,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("AI models missing", color = HudColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                        Text(
                            text = hud.modelError,
                            color = HudColors.TextSecondary,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = actions.importModel,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = HudColors.Red, contentColor = Color.White),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp)
                        ) { Text("Import model (.tflite)", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }

        snap.weather?.let { w ->
            item { WeatherCard(w) }
        }

        item { SpeedAlertsCard(snap, hud) }

        val nearest = snap.events.filter { it.distanceM != null }.sortedBy { it.distanceM }.take(4)
        if (nearest.isNotEmpty()) {
            item { SectionHeader("Nearest traffic", trailing = "${snap.events.size} NDW events") }
            item {
                ListCard {
                    nearest.forEachIndexed { idx, ev ->
                        if (idx > 0) RowDivider()
                        ListItemRow(
                            emoji = categoryEmoji(ev.category),
                            accent = categoryColor(ev.category),
                            title = ev.title,
                            subtitle = ev.detail,
                            trailing = formatDistance(ev.distanceM)
                        )
                    }
                }
            }
        }

        item { SectionHeader("Open data sources", trailing = "Per-source status") }
        item { SourcesCard(snap) }
    }
}

@Composable
private fun WeatherCard(w: WeatherInfo) {
    PanelCard {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(w.icon, fontSize = 34.sp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            "${w.temperatureC.roundToInt()}°C",
                            color = HudColors.TextPrimary,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold,
                            lineHeight = 28.sp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            w.description,
                            color = HudColors.TextSecondary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }
                    Text(
                        "Feels like ${w.apparentC.roundToInt()}°C · Wind ${w.windKmh.roundToInt()} km/h ${windDirectionLabel(w.windDirectionDeg)} · Gusts ${w.windGustKmh.roundToInt()} km/h",
                        color = HudColors.TextSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                w.precipProbabilityNextHour?.let { MiniStat("$it%", "rain next hour") }
                w.humidity?.let { MiniStat("$it%", "humidity") }
                w.visibilityM?.let { MiniStat(formatVis(it), "visibility") }
            }
            if (w.roadRisk != null) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(HudColors.Amber.copy(alpha = 0.14f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_warning),
                        contentDescription = null,
                        tint = HudColors.Amber,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Road weather: ${w.roadRisk}", color = HudColors.Amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (w.hourly.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                            Text("${h.precipProbability}%", color = HudColors.Accent, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniStat(value: String, label: String) {
    Column {
        Text(value, color = HudColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(label, color = HudColors.TextMuted, fontSize = 9.5.sp)
    }
}

private fun formatVis(m: Double): String =
    if (m >= 1000.0) String.format(Locale.US, "%.0f km", m / 1000.0) else "${m.roundToInt()} m"

@Composable
private fun SpeedAlertsCard(snap: OpenDataSnapshot, hud: HudUiState) {
    PanelCard {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val limit = snap.currentSpeedLimitKph
                val speed = snap.speedKmh
                SpeedLimitBadge(limit, overLimit = limit != null && speed != null && speed > limit + 5f, size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (limit != null) "Speed limit $limit km/h" else "Speed limit unknown",
                        color = HudColors.TextPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        when {
                            snap.speedLimitSources.isNotEmpty() -> snap.speedLimitSources.joinToString(" · ")
                            else -> "Needs nearby NDW A1 signs or temporary limits"
                        },
                        color = HudColors.TextSecondary,
                        fontSize = 11.sp,
                        lineHeight = 14.sp
                    )
                }
                if (speed != null) {
                    val over = limit != null && speed > limit + 5f
                    Text(
                        "${speed.roundToInt()} km/h",
                        color = if (over) HudColors.Red else HudColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            ThinDivider()
            Spacer(Modifier.height(10.dp))
            val alerts = hud.activeAlerts
            if (alerts.isEmpty()) {
                Text("No active alerts", color = HudColors.TextSecondary, fontSize = 12.5.sp)
            } else {
                alerts.take(4).forEach { a ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(severityColor(a.severity)))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            a.message,
                            color = HudColors.TextPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 16.sp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SourcesCard(snap: OpenDataSnapshot) {
    PanelCard {
        Column {
            val order = listOf(
                "ndw_actueel", "ndw_temp_speed", "ndw_closures", "ndw_matrix", "ndw_travel",
                "ndw_signs", "osm_overpass", "rdw_parking", "rdw_zones", "open_meteo", "osrm_route"
            )
            order.mapNotNull { snap.sources[it] }.chunked(2).forEach { rowItems ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    rowItems.forEach { src -> SourceItem(src, Modifier.weight(1f)) }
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

@Composable
private fun SourceItem(src: SourceStatus, modifier: Modifier = Modifier) {
    val color = when {
        src.error != null -> HudColors.Red
        src.ok -> HudColors.Green
        else -> HudColors.TextMuted
    }
    Column(modifier = modifier.padding(top = 3.dp, bottom = 3.dp, end = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(6.dp))
            Text(
                text = src.name + if (src.ok && src.error == null) " · ${src.itemCount}" else "",
                color = if (src.error != null) HudColors.Red.copy(alpha = 0.9f) else HudColors.TextSecondary,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (src.error != null) {
            Text(
                text = src.error,
                color = HudColors.Red.copy(alpha = 0.8f),
                fontSize = 9.5.sp,
                lineHeight = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// -------------------------------------------------------------------------------------------------
// Traffic
// -------------------------------------------------------------------------------------------------

@Composable
fun TrafficPanel(snap: OpenDataSnapshot, modifier: Modifier = Modifier) {
    LazyColumn(modifier = modifier, contentPadding = panelPadding) {
        val events = snap.events.filter { it.distanceM != null }.sortedBy { it.distanceM }
        val near = events.take(60)
        if (near.isEmpty()) {
            item { EmptyHint("No NDW traffic events loaded yet. Pull 'Refresh all data' in Settings if this persists.") }
        } else {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RoadEventCategory.values().forEach { cat ->
                        val count = events.count { it.category == cat }
                        if (count > 0) CategoryCountPill(cat, count)
                    }
                }
            }
            items(near.chunked(6)) { chunk ->
                ListCard {
                    chunk.forEachIndexed { idx, ev ->
                        if (idx > 0) RowDivider()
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
                            trailing = formatDistance(ev.distanceM)
                        )
                    }
                }
            }
        }
        if (snap.matrixSigns.isNotEmpty()) {
            item { SectionHeader("Matrix signs", trailing = "${snap.matrixSigns.size} active") }
            items(snap.matrixSigns.take(24).chunked(6)) { chunk ->
                ListCard {
                    chunk.forEachIndexed { idx, m ->
                        if (idx > 0) RowDivider()
                        ListItemRow(
                            title = "${m.road} ${m.carriageway} · km ${String.format(Locale.US, "%.1f", m.km)}",
                            subtitle = m.displays,
                            accent = if (m.lanesClosed > 0) HudColors.Red else HudColors.Amber,
                            emoji = if (m.lanesClosed > 0) "⛔" else null,
                            icon = if (m.lanesClosed > 0) null else painterResource(R.drawable.ic_traffic),
                            trailing = m.speedLimitKph?.let { "$it km/h" }
                        )
                    }
                }
            }
        }
        if (snap.travelTimes.isNotEmpty()) {
            item { SectionHeader("Biggest travel-time delays", trailing = "NDW · ${snap.travelTimeTotalSites} routes") }
            items(snap.travelTimes.chunked(6)) { chunk ->
                ListCard {
                    chunk.forEachIndexed { idx, t ->
                        if (idx > 0) RowDivider()
                        ListItemRow(
                            icon = painterResource(R.drawable.ic_schedule),
                            accent = if (t.delayPercent >= 50) HudColors.Red else HudColors.Orange,
                            title = t.name,
                            subtitle = "Now ${formatMinutes(t.currentSec)} · normally ${formatMinutes(t.referenceSec)}",
                            trailing = "+${formatMinutes(t.delaySec.toDouble())}",
                            trailingColor = if (t.delayPercent >= 50) HudColors.Red else HudColors.Orange
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryCountPill(cat: RoadEventCategory, count: Int) {
    val color = categoryColor(cat)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(5.dp))
        Text(categoryLabel(cat), color = HudColors.TextPrimary, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Spacer(Modifier.width(4.dp))
        Text("$count", color = color, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

// -------------------------------------------------------------------------------------------------
// Cameras
// -------------------------------------------------------------------------------------------------

@Composable
fun CamerasPanel(snap: OpenDataSnapshot, modifier: Modifier = Modifier) {
    LazyColumn(modifier = modifier, contentPadding = panelPadding) {
        val cams = snap.speedCameras.filter { it.distanceM != null }.sortedBy { it.distanceM }
        item { SectionHeader("Speed cameras nearby", trailing = "OpenStreetMap · ${cams.size}") }
        if (cams.isEmpty()) {
            item { EmptyHint("No speed cameras or average-speed checks mapped within range.") }
        } else {
            items(cams.chunked(8)) { chunk ->
                ListCard {
                    chunk.forEachIndexed { idx, cam ->
                        if (idx > 0) RowDivider()
                        val avg = cam.kind == CameraKind.AVERAGE_SPEED
                        ListItemRow(
                            icon = painterResource(R.drawable.ic_camera),
                            accent = if (avg) HudColors.Purple else HudColors.Pink,
                            title = cam.name,
                            subtitle = (if (avg) "Average-speed section" else "Fixed speed camera") +
                                (cam.maxSpeedKph?.let { " · $it km/h" } ?: ""),
                            trailing = formatDistance(cam.distanceM)
                        )
                    }
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------------------
// Parking & EV
// -------------------------------------------------------------------------------------------------

@Composable
fun ParkingPanel(snap: OpenDataSnapshot, modifier: Modifier = Modifier) {
    LazyColumn(modifier = modifier, contentPadding = panelPadding) {
        item {
            val zone = snap.parkingZone
            PanelCard(
                color = if (zone != null) HudColors.Blue.copy(alpha = 0.14f) else HudColors.Card,
                borderColor = if (zone != null) HudColors.Blue.copy(alpha = 0.35f) else HudColors.Border
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconDisc(painterResource(R.drawable.ic_parking), if (zone != null) HudColors.Blue else HudColors.TextSecondary)
                    Spacer(Modifier.width(12.dp))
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
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            modifier = Modifier.padding(top = 1.dp)
                        )
                    }
                }
            }
        }
        item { SectionHeader("Parking garages & locations", trailing = "RDW · nearest ${snap.parkingLocations.size}") }
        if (snap.parkingLocations.isEmpty()) {
            item { EmptyHint("No RDW parking locations loaded yet.") }
        } else {
            items(snap.parkingLocations.chunked(8)) { chunk ->
                ListCard {
                    chunk.forEachIndexed { idx, p ->
                        if (idx > 0) RowDivider()
                        ListItemRow(
                            icon = painterResource(R.drawable.ic_parking),
                            accent = HudColors.Blue,
                            title = p.name,
                            subtitle = p.usage,
                            trailing = formatDistance(p.distanceM)
                        )
                    }
                }
            }
        }
        item { SectionHeader("EV charging stations", trailing = "OpenStreetMap · nearest ${snap.evChargers.size}") }
        if (snap.evChargers.isEmpty()) {
            item { EmptyHint("No EV charging stations mapped within range.") }
        } else {
            items(snap.evChargers.take(14).chunked(8)) { chunk ->
                ListCard {
                    chunk.forEachIndexed { idx, ev ->
                        if (idx > 0) RowDivider()
                        val sub = listOfNotNull(
                            ev.operator,
                            ev.capacity?.let { "$it sockets" },
                            ev.powerKw?.let { "${it.roundToInt()} kW" }
                        ).joinToString(" · ")
                        ListItemRow(
                            icon = painterResource(R.drawable.ic_bolt),
                            accent = HudColors.Emerald,
                            title = ev.name,
                            subtitle = sub,
                            trailing = formatDistance(ev.distanceM)
                        )
                    }
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------------------
// Route
// -------------------------------------------------------------------------------------------------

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
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_search),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = HudColors.TextPrimary,
                        unfocusedTextColor = HudColors.TextPrimary,
                        focusedContainerColor = HudColors.Card,
                        unfocusedContainerColor = HudColors.Card,
                        cursorColor = HudColors.Accent,
                        focusedBorderColor = HudColors.Accent,
                        unfocusedBorderColor = HudColors.Border,
                        focusedPlaceholderColor = HudColors.TextMuted,
                        unfocusedPlaceholderColor = HudColors.TextMuted,
                        focusedLeadingIconColor = HudColors.TextMuted,
                        unfocusedLeadingIconColor = HudColors.TextMuted
                    ),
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
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
                    modifier = Modifier.height(54.dp)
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
            item { InlineMessage(err, HudColors.Red, Modifier.padding(vertical = 4.dp)) }
        }
        if (snap.searchResults.isNotEmpty()) {
            item { SectionHeader("Search results") }
            items(snap.searchResults.chunked(6)) { chunk ->
                ListCard {
                    chunk.forEachIndexed { idx, place ->
                        if (idx > 0) RowDivider()
                        ListItemRow(
                            icon = painterResource(R.drawable.ic_place),
                            accent = HudColors.Blue,
                            title = place.name,
                            subtitle = place.type,
                            trailing = "Route",
                            trailingColor = HudColors.Accent,
                            onClick = { actions.selectPlace(place) }
                        )
                    }
                }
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
                    InlineMessage(err, HudColors.Red, Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = actions.retryRoute,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                        modifier = Modifier.height(32.dp)
                    ) { Text("Retry", fontSize = 12.sp) }
                }
            }
        }
        val route = snap.route
        if (route != null) {
            item {
                PanelCard(
                    color = HudColors.Accent.copy(alpha = 0.10f),
                    borderColor = HudColors.Accent.copy(alpha = 0.35f)
                ) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconDisc(painterResource(R.drawable.ic_navigation), HudColors.Accent)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                route.destinationName,
                                color = HudColors.TextPrimary,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = actions.clearRoute,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp)
                            ) { Text("Clear", fontSize = 11.sp) }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                            RouteMetric(formatKm(route.distanceM), "distance")
                            RouteMetric(formatMinutes(route.durationSec), "duration")
                            RouteMetric(etaClock(System.currentTimeMillis(), route.durationSec), "ETA")
                        }
                    }
                }
            }
            if (route.steps.isNotEmpty()) {
                item { SectionHeader("Directions", trailing = "${route.steps.size} steps") }
                items(route.steps.take(18).mapIndexed { i, s -> i to s }.chunked(10)) { chunk ->
                    ListCard {
                        chunk.forEachIndexed { idx, (stepIdx, step) ->
                            if (idx > 0) RowDivider(start = 44.dp)
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp, horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(HudColors.Chip),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("${stepIdx + 1}", color = HudColors.Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    step.instruction,
                                    color = HudColors.TextPrimary,
                                    fontSize = 12.5.sp,
                                    lineHeight = 16.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(formatKm(step.distanceM), color = HudColors.TextSecondary, fontSize = 11.5.sp, maxLines = 1)
                            }
                        }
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

// -------------------------------------------------------------------------------------------------
// Drive
// -------------------------------------------------------------------------------------------------

@Composable
fun DrivePanel(
    trafficLightViewModel: TrafficLightViewModel,
    gForce: GForceData,
    hud: HudUiState,
    onEnableVision: () -> Unit,
    actions: HudActions,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (!hud.visionEnabled) {
            PanelCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconDisc(painterResource(R.drawable.ic_camera), HudColors.Accent)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Camera & Vision is off", color = HudColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "iVRI signals still work. Enable the camera for traffic-light recognition and hazard detection.",
                            color = HudColors.TextSecondary,
                            fontSize = 11.sp,
                            lineHeight = 14.5.sp
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    TextButton(onClick = onEnableVision) {
                        Text("Enable", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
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
