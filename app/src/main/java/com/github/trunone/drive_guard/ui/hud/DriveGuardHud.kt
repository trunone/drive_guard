package com.github.trunone.drive_guard.ui.hud

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.github.trunone.drive_guard.Hazard
import com.github.trunone.drive_guard.opendata.OpenDataConfig
import com.github.trunone.drive_guard.opendata.OpenDataSnapshot
import com.github.trunone.drive_guard.sensor.GForceData
import com.github.trunone.drive_guard.ui.TrafficLightViewModel
import com.github.trunone.drive_guard.ui.map.MapMarker
import com.github.trunone.drive_guard.ui.map.MarkerKind
import com.github.trunone.drive_guard.ui.map.OsmMapView
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import kotlin.math.roundToInt

private enum class HudTab(val label: String, val emoji: String) {
    NOW("Now", "🌤️"),
    TRAFFIC("Traffic", "🚦"),
    CAMERAS("Cameras", "📷"),
    PARKING("Parking & EV", "🅿️"),
    ROUTE("Route", "🧭"),
    DRIVE("Drive", "🏁")
}

private val HudColorScheme = darkColorScheme(
    primary = HudColors.Accent,
    onPrimary = Color(0xFF06121F),
    primaryContainer = HudColors.Accent,
    onPrimaryContainer = Color(0xFF06121F),
    secondary = HudColors.Emerald,
    onSecondary = Color(0xFF06121F),
    background = HudColors.Bg,
    onBackground = HudColors.TextPrimary,
    surface = HudColors.Glass,
    onSurface = HudColors.TextPrimary,
    surfaceVariant = HudColors.Chip,
    onSurfaceVariant = HudColors.TextSecondary,
    outline = HudColors.Border
)

private fun buildMarkers(snap: OpenDataSnapshot): List<MapMarker> {
    val out = ArrayList<MapMarker>()
    snap.events.filter { it.distanceM != null }.sortedBy { it.distanceM }.take(90).forEach { ev ->
        out.add(MapMarker(ev.lat, ev.lon, markerKindFor(ev.category)))
    }
    snap.speedSigns.filter { (it.distanceM ?: Float.MAX_VALUE) <= 1200f }.take(36).forEach { s ->
        out.add(MapMarker(s.lat, s.lon, MarkerKind.SPEED_SIGN, s.speedKph.toString()))
    }
    snap.speedCameras.forEach { c ->
        out.add(MapMarker(c.lat, c.lon, if (c.kind == com.github.trunone.drive_guard.opendata.CameraKind.AVERAGE_SPEED) MarkerKind.AVERAGE_SPEED else MarkerKind.CAMERA))
    }
    snap.parkingLocations.forEach { p -> out.add(MapMarker(p.lat, p.lon, MarkerKind.PARKING)) }
    snap.evChargers.take(45).forEach { e -> out.add(MapMarker(e.lat, e.lon, MarkerKind.EV)) }
    return out
}

private fun lightColor(colorName: String?): Color = when (colorName?.uppercase()) {
    "RED" -> HudColors.Red
    "AMBER", "YELLOW" -> HudColors.Amber
    "GREEN", "LEFT ARROW GREEN", "RIGHT ARROW GREEN" -> HudColors.Green
    else -> HudColors.TextMuted
}

@Composable
fun DriveGuardHud(
    hudStateFlow: StateFlow<HudUiState>,
    openDataFlow: StateFlow<OpenDataSnapshot>,
    gForceFlow: StateFlow<GForceData>,
    trafficLightViewModel: TrafficLightViewModel,
    actions: HudActions
) {
    val hud by hudStateFlow.collectAsState()
    val snap by openDataFlow.collectAsState()
    val gForce by gForceFlow.collectAsState()
    val driveState by trafficLightViewModel.uiState.collectAsState()

    var mapMode by rememberSaveable { mutableStateOf(false) }
    var selectedTab by rememberSaveable { mutableStateOf(HudTab.NOW) }
    var sheetExpanded by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var mapView by remember { mutableStateOf<OsmMapView?>(null) }

    BackHandler(enabled = settingsOpen) { settingsOpen = false }
    BackHandler(enabled = !settingsOpen && sheetExpanded) { sheetExpanded = false }

    val configuration = LocalConfiguration.current
    val portrait = configuration.screenHeightDp >= configuration.screenWidthDp
    val panelMaxHeight = (configuration.screenHeightDp * (if (portrait) 0.44f else 0.42f)).dp

    MaterialTheme(colorScheme = HudColorScheme) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (mapMode) {
                val markers = remember(snap) { buildMarkers(snap) }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx -> OsmMapView(ctx).also { mapView = it } },
                    update = { view ->
                        snap.userLat?.let { lat -> snap.userLon?.let { lon -> view.setUserLocation(lat, lon, snap.bearingDeg) } }
                        view.setOverlay(markers, snap.route?.geometry ?: emptyList(), snap.route?.destination)
                    },
                    onRelease = { view ->
                        view.release()
                        if (mapView === view) mapView = null
                    }
                )
                // Map controls on the right edge
                Box(
                    modifier = Modifier.fillMaxSize().navigationBarsPadding().padding(end = 10.dp),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircleIconButton("＋", "Zoom in", { mapView?.zoomIn() })
                        CircleIconButton("－", "Zoom out", { mapView?.zoomOut() })
                        CircleIconButton("◎", "Recenter", { mapView?.recenterOnUser() })
                    }
                }
            }

            // Foreground HUD layer
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                TopBar(
                    hud = hud,
                    snap = snap,
                    mapMode = mapMode,
                    onToggleMap = { mapMode = !mapMode },
                    onOpenSettings = { settingsOpen = true },
                    onOpenTab = { tab ->
                        selectedTab = tab
                        sheetExpanded = true
                        mapMode = tab == HudTab.ROUTE || mapMode
                    }
                )

                AlertBanner(hud.activeAlerts.firstOrNull())

                Spacer(Modifier.weight(1f))

                if (mapMode) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Text(
                            "© OpenStreetMap contributors",
                            color = HudColors.TextSecondary,
                            fontSize = 9.5.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(HudColors.GlassSoft)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                // Drive strip
                val lightName = driveState.visionResult?.active_color?.takeIf { it != "Unknown" }
                    ?: driveState.activeState?.currentColor
                val stripLightText = when {
                    lightName == null -> "iVRI searching"
                    else -> "Light: $lightName"
                }
                DriveStrip(
                    lightText = stripLightText,
                    lightDotColor = lightColor(lightName),
                    gForce = gForce,
                    gForceEnabled = hud.gForceEnabled,
                    snap = snap,
                    onOpenTab = { tab ->
                        selectedTab = tab
                        sheetExpanded = true
                    }
                )
                Spacer(Modifier.height(6.dp))

                // Bottom sheet
                val selectTab: (HudTab) -> Unit = { tab ->
                    if (sheetExpanded && selectedTab == tab) {
                        sheetExpanded = false
                    } else {
                        selectedTab = tab
                        sheetExpanded = true
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                        .background(HudColors.Glass)
                        .border(1.dp, HudColors.Border, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { sheetExpanded = !sheetExpanded }
                            .padding(top = 8.dp, bottom = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 42.dp, height = 4.dp)
                                .clip(RoundedCornerShape(50))
                                .background(HudColors.TextMuted)
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ChipButton(
                            emoji = "🌤️",
                            label = snap.weather?.let { "${it.temperatureC.roundToInt()}°C" } ?: "Now",
                            selected = sheetExpanded && selectedTab == HudTab.NOW,
                            accent = HudColors.Accent,
                            onClick = { selectTab(HudTab.NOW) }
                        )
                        ChipButton(
                            emoji = "🚦",
                            label = if (snap.events.isEmpty()) "Traffic" else "${snap.events.size} events",
                            selected = sheetExpanded && selectedTab == HudTab.TRAFFIC,
                            accent = HudColors.Amber,
                            onClick = { selectTab(HudTab.TRAFFIC) }
                        )
                        ChipButton(
                            emoji = "📷",
                            label = if (snap.speedCameras.isEmpty()) "Cameras" else "${snap.speedCameras.size}",
                            selected = sheetExpanded && selectedTab == HudTab.CAMERAS,
                            accent = HudColors.Pink,
                            onClick = { selectTab(HudTab.CAMERAS) }
                        )
                        ChipButton(
                            emoji = "🅿️",
                            label = "${snap.parkingLocations.size} · ⚡${snap.evChargers.size}",
                            selected = sheetExpanded && selectedTab == HudTab.PARKING,
                            accent = HudColors.Blue,
                            onClick = { selectTab(HudTab.PARKING) }
                        )
                        ChipButton(
                            emoji = "🧭",
                            label = snap.route?.let { formatKm(it.distanceM) } ?: "Route",
                            selected = sheetExpanded && selectedTab == HudTab.ROUTE,
                            accent = HudColors.Accent,
                            onClick = { selectTab(HudTab.ROUTE) }
                        )
                        ChipButton(
                            emoji = "🏁",
                            label = "Drive",
                            selected = sheetExpanded && selectedTab == HudTab.DRIVE,
                            accent = HudColors.Emerald,
                            onClick = { selectTab(HudTab.DRIVE) }
                        )
                    }
                    if (sheetExpanded) {
                        Box(modifier = Modifier.fillMaxWidth().heightIn(max = panelMaxHeight)) {
                            when (selectedTab) {
                                HudTab.NOW -> NowPanel(snap, hud, actions, Modifier.fillMaxWidth())
                                HudTab.TRAFFIC -> TrafficPanel(snap, Modifier.fillMaxWidth())
                                HudTab.CAMERAS -> CamerasPanel(snap, Modifier.fillMaxWidth())
                                HudTab.PARKING -> ParkingPanel(snap, Modifier.fillMaxWidth())
                                HudTab.ROUTE -> RoutePanel(snap, actions, Modifier.fillMaxWidth())
                                HudTab.DRIVE -> DrivePanel(trafficLightViewModel, gForce, actions, Modifier.fillMaxWidth())
                            }
                        }
                    } else {
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }

            if (settingsOpen) {
                SettingsOverlay(hud = hud, snap = snap, actions = actions, onClose = { settingsOpen = false })
            }
        }
    }
}

@Composable
private fun TopBar(
    hud: HudUiState,
    snap: OpenDataSnapshot,
    mapMode: Boolean,
    onToggleMap: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenTab: (HudTab) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlassSurface(
            cornerRadius = 20.dp,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = snap.speedKmh?.roundToInt()?.toString() ?: "--",
                        color = HudColors.TextPrimary,
                        fontSize = 31.sp,
                        fontWeight = FontWeight.Black,
                        lineHeight = 31.sp
                    )
                    Text("km/h", color = HudColors.TextSecondary, fontSize = 9.sp, letterSpacing = 1.sp)
                }
                Spacer(Modifier.width(10.dp))
                val limit = snap.currentSpeedLimitKph
                val speed = snap.speedKmh
                SpeedLimitBadge(limit, overLimit = limit != null && speed != null && speed > limit + 5f, size = 46.dp)
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            val (dot, label) = when {
                !hud.visionEnabled -> HudColors.TextMuted to "Vision off"
                !hud.modelsReady -> HudColors.Amber to "Models missing"
                hud.visionFps > 0f -> HudColors.Green to "Vision ${hud.visionFps.roundToInt()} fps"
                else -> HudColors.Green to "Vision ready"
            }
            StatusPill(
                text = label,
                dotColor = dot,
                maxWidth = 155.dp,
                onClick = { onOpenTab(if (!hud.modelsReady && hud.visionEnabled) HudTab.NOW else HudTab.DRIVE) }
            )
            Spacer(Modifier.height(4.dp))
            val w = snap.weather
            if (w != null) {
                val rain = w.precipProbabilityNextHour?.takeIf { it >= 25 }?.let { " · ☔$it%" } ?: ""
                StatusPill(
                    text = "${w.icon} ${w.temperatureC.roundToInt()}°C$rain",
                    dotColor = if (w.roadRisk != null) HudColors.Amber else HudColors.Accent,
                    maxWidth = 155.dp,
                    onClick = { onOpenTab(HudTab.NOW) }
                )
            } else {
                StatusPill(text = if (snap.loading) "Loading data…" else "Weather --", dotColor = HudColors.TextMuted, maxWidth = 155.dp, onClick = { onOpenTab(HudTab.NOW) })
            }
        }
        CircleIconButton(
            emoji = if (mapMode) "📷" else "🗺️",
            contentDescription = "Toggle map",
            onClick = onToggleMap,
            active = mapMode
        )
        Spacer(Modifier.width(6.dp))
        CircleIconButton(
            emoji = "⚙️",
            contentDescription = "Settings",
            onClick = onOpenSettings,
            badgeColor = if (hud.modelError != null && hud.visionEnabled) HudColors.Red else null
        )
    }
}

@Composable
private fun AlertBanner(alert: Hazard?) {
    AnimatedVisibility(
        visible = alert != null,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically()
    ) {
        val a = alert ?: return@AnimatedVisibility
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(severityColor(a.severity).copy(alpha = 0.93f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(severityEmoji(a.severity), fontSize = 18.sp)
                Spacer(Modifier.width(9.dp))
                Text(
                    text = a.message,
                    color = Color.White,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun DriveStrip(
    lightText: String,
    lightDotColor: Color,
    gForce: GForceData,
    gForceEnabled: Boolean,
    snap: OpenDataSnapshot,
    onOpenTab: (HudTab) -> Unit
) {
    val lastOk = snap.sources.values.filter { it.lastSuccessMs > 0 }.maxOfOrNull { it.lastSuccessMs } ?: 0L
    val statusText = when {
        snap.loading && lastOk == 0L -> "Syncing open data…"
        lastOk == 0L -> "Waiting for data"
        else -> "Updated ${clockTime(lastOk)}"
    }
    GlassSurface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
        cornerRadius = 16.dp,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier.weight(1.1f).clickable { onOpenTab(HudTab.DRIVE) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(lightDotColor))
                Spacer(Modifier.width(6.dp))
                Text(
                    lightText,
                    color = HudColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(Modifier.width(1.dp).height(18.dp).background(HudColors.Border))
            Row(
                modifier = Modifier.weight(0.9f).padding(horizontal = 8.dp).clickable { onOpenTab(HudTab.DRIVE) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    if (gForceEnabled) String.format(Locale.US, "G %.2fg · Z %.2fg", gForce.gXyMag, gForce.gz) else "G-force off",
                    color = HudColors.TextSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1
                )
            }
            Box(Modifier.width(1.dp).height(18.dp).background(HudColors.Border))
            Row(
                modifier = Modifier.padding(start = 8.dp).clickable { onOpenTab(HudTab.NOW) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("⟳ $statusText", color = HudColors.TextSecondary, fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}

// -------------------------------------------------------------------------------------------------
// Settings overlay
// -------------------------------------------------------------------------------------------------

@Composable
private fun SettingsOverlay(hud: HudUiState, snap: OpenDataSnapshot, actions: HudActions, onClose: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB3000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClose() }
    )
    Box(
        modifier = Modifier.fillMaxSize().navigationBarsPadding(),
        contentAlignment = Alignment.BottomCenter
    ) {
        val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .clip(shape)
                .background(HudColors.Bg)
                .border(1.dp, HudColors.Border, shape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Settings", color = HudColors.TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                CircleIconButton("✕", "Close settings", onClose, size = 36.dp)
            }
            ThinDivider()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 20.dp)
            ) {
                SettingsBody(hud, snap, actions)
            }
        }
    }
}

@Composable
private fun SettingsBody(hud: HudUiState, snap: OpenDataSnapshot, actions: HudActions) {
    // ---- Vision & video ----
    SectionHeader("Vision & video")
    SettingSwitchRow(
        title = "Vision AI",
        subtitle = if (hud.visionEnabled) "Camera analysis, hazards and traffic light pipeline active" else "Camera views and analysis are paused",
        checked = hud.visionEnabled,
        onCheckedChange = actions.setVisionEnabled
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ChipButton("📷", "Camera", selected = !hud.rtspMode, onClick = { actions.setRtspMode(false) })
        ChipButton("📡", "RTSP stream", selected = hud.rtspMode, onClick = { actions.setRtspMode(true) })
    }
    if (hud.rtspMode) {
        val kb = LocalSoftwareKeyboardController.current
        OutlinedTextField(
            value = hud.rtspUrl,
            onValueChange = actions.updateRtspUrl,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            placeholder = { Text("rtsp://host:port/path", fontSize = 13.sp) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { kb?.hide() })
        )
        Row(modifier = Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { actions.setRtspConnected(!hud.rtspConnected) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (hud.rtspConnected) HudColors.Red else HudColors.Accent,
                    contentColor = if (hud.rtspConnected) Color.White else Color(0xFF06121F)
                ),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                modifier = Modifier.height(38.dp)
            ) { Text(if (hud.rtspConnected) "Disconnect" else "Connect", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
            Spacer(Modifier.width(10.dp))
            Text(
                if (hud.rtspConnected) "Connected – watchdog active" else "Not connected",
                color = HudColors.TextSecondary,
                fontSize = 12.sp
            )
        }
    }
    hud.cameraMessage?.let { msg ->
        Text(msg, color = HudColors.Amber, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp))
    }

    // ---- AI models ----
    SectionHeader("AI models")
    GlassSurface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        cornerRadius = 16.dp,
        color = if (hud.modelsReady) HudColors.Emerald.copy(alpha = 0.12f) else HudColors.Red.copy(alpha = 0.14f),
        borderColor = (if (hud.modelsReady) HudColors.Emerald else HudColors.Red).copy(alpha = 0.45f),
        contentPadding = PaddingValues(12.dp)
    ) {
        Column {
            Text(
                text = if (hud.modelsReady) "✅ Detector + traffic-state classifier loaded" else "⚠️ Models missing or invalid",
                color = HudColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            if (!hud.modelsReady && hud.modelError != null) {
                Text(hud.modelError, color = HudColors.TextSecondary, fontSize = 11.5.sp, modifier = Modifier.padding(top = 2.dp))
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = actions.importModel,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                modifier = Modifier.height(36.dp)
            ) { Text("Import model (.tflite)", fontSize = 12.5.sp, fontWeight = FontWeight.Bold) }
        }
    }

    // ---- Hazard thresholds ----
    SectionHeader("Hazard thresholds")
    val t = hud.thresholds
    SettingSliderRow("Safe headway", String.format(Locale.US, "%.1f s", t.safeHeadwayS), t.safeHeadwayS, 0.5f..5.0f) {
        actions.setThresholds(t.copy(safeHeadwayS = (it * 10).roundToInt() / 10f))
    }
    SettingSliderRow("Critical headway", String.format(Locale.US, "%.1f s", t.critHeadwayS), t.critHeadwayS, 0.2f..3.0f) {
        actions.setThresholds(t.copy(critHeadwayS = (it * 10).roundToInt() / 10f))
    }
    SettingSliderRow("Critical TTC", String.format(Locale.US, "%.1f s", t.critTtcS), t.critTtcS, 0.5f..5.0f) {
        actions.setThresholds(t.copy(critTtcS = (it * 10).roundToInt() / 10f))
    }
    SettingSliderRow("Critical alert cooldown", "${t.critCooldownS} s", t.critCooldownS.toFloat(), 1f..10f) {
        actions.setThresholds(t.copy(critCooldownS = it.roundToInt()))
    }
    SettingSliderRow("Warning alert cooldown", "${t.warnCooldownS} s", t.warnCooldownS.toFloat(), 1f..20f) {
        actions.setThresholds(t.copy(warnCooldownS = it.roundToInt()))
    }
    SettingSliderRow("Info alert cooldown", "${t.infoCooldownS} s", t.infoCooldownS.toFloat(), 5f..60f) {
        actions.setThresholds(t.copy(infoCooldownS = it.roundToInt()))
    }

    // ---- G-Force ----
    SectionHeader("G-Force meter")
    SettingSwitchRow(
        title = "G-Force meter",
        subtitle = "Radar chart, gravity-aligned Z bar and peak recording",
        checked = hud.gForceEnabled,
        onCheckedChange = actions.setGForceEnabled
    )
    Row(modifier = Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = actions.calibrateGForce, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            Text("Calibrate orientation", fontSize = 12.sp)
        }
        OutlinedButton(onClick = actions.resetGForcePeaks, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            Text("Reset peaks", fontSize = 12.sp)
        }
    }

    // ---- Open data ----
    SectionHeader("Open data sources", trailing = "Keyless public feeds")
    val c = hud.openDataConfig
    SettingSwitchRow("NDW live traffic & roadworks", "Incidents, jams, obstructions, closures, temp limits", c.trafficEnabled) {
        actions.setOpenDataConfig(c.copy(trafficEnabled = it))
    }
    SettingSwitchRow("NDW matrix signs", "Overhead variable message signs", c.matrixSignsEnabled) {
        actions.setOpenDataConfig(c.copy(matrixSignsEnabled = it))
    }
    SettingSwitchRow("NDW travel times", "Most delayed routes (60 s refresh)", c.travelTimesEnabled) {
        actions.setOpenDataConfig(c.copy(travelTimesEnabled = it))
    }
    SettingSwitchRow("NDW speed-limit signs", "Wegkenmerken A1 signs around you", c.speedSignsEnabled) {
        actions.setOpenDataConfig(c.copy(speedSignsEnabled = it))
    }
    SettingSwitchRow("Speed cameras (OSM)", "Fixed cameras & average-speed sections", c.speedCamerasEnabled) {
        actions.setOpenDataConfig(c.copy(speedCamerasEnabled = it))
    }
    SettingSwitchRow("EV chargers (OSM)", "Charging stations within 2.2 km", c.evChargersEnabled) {
        actions.setOpenDataConfig(c.copy(evChargersEnabled = it))
    }
    SettingSwitchRow("Parking (RDW)", "Garages, parking zones & regulations", c.parkingEnabled) {
        actions.setOpenDataConfig(c.copy(parkingEnabled = it))
    }
    SettingSwitchRow("Weather (Open-Meteo)", "Current conditions, hourly forecast, road risk", c.weatherEnabled) {
        actions.setOpenDataConfig(c.copy(weatherEnabled = it))
    }
    Row(modifier = Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(
            onClick = actions.refreshOpenData,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
            modifier = Modifier.height(36.dp)
        ) { Text("⟳ Refresh all data", fontSize = 12.5.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(10.dp))
        val errs = snap.sources.values.count { it.error != null }
        Text(
            if (errs == 0) "All sources OK" else "$errs source(s) unavailable",
            color = if (errs == 0) HudColors.Emerald else HudColors.Amber,
            fontSize = 12.sp
        )
    }

    // ---- About & attribution ----
    SectionHeader("About & data attribution")
    Text(
        "DriveGuard combines on-device vision, iVRI MQTT signals and open data:\n" +
            "• NDW Open Data Portaal – DATEX II traffic, roadworks, closures, temp limits, matrix signs, travel times (opendata.ndw.nu)\n" +
            "• NDW Wegkenmerken – traffic sign API (A1 speed limits)\n" +
            "• © OpenStreetMap contributors (ODbL) – speed cameras, EV chargers, map tiles\n" +
            "• RDW Open Data Parkeren (CC0) – parking locations, zones, regulations\n" +
            "• Open-Meteo (CC BY 4.0) – weather forecast\n" +
            "• PDOK Locatieserver – place search; OSRM demo – route planning\n" +
            "Always stay attentive while driving.",
        color = HudColors.TextSecondary,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        modifier = Modifier.padding(top = 4.dp)
    )
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun SettingSwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = HudColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = HudColors.TextSecondary, fontSize = 11.sp)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = HudColors.Accent,
                uncheckedThumbColor = HudColors.TextSecondary,
                uncheckedTrackColor = HudColors.Chip
            )
        )
    }
}

@Composable
private fun SettingSliderRow(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = HudColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(valueText, color = HudColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = HudColors.Accent,
                activeTrackColor = HudColors.Accent,
                inactiveTrackColor = HudColors.Chip
            )
        )
    }
}
