package com.github.trunone.drive_guard.ui.hud

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.github.trunone.drive_guard.Hazard
import com.github.trunone.drive_guard.R
import com.github.trunone.drive_guard.opendata.OpenDataSnapshot
import com.github.trunone.drive_guard.sensor.GForceData
import com.github.trunone.drive_guard.ui.TrafficLightViewModel
import com.github.trunone.drive_guard.ui.map.MapMarker
import com.github.trunone.drive_guard.ui.map.MarkerKind
import com.github.trunone.drive_guard.ui.map.OsmMapView
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import kotlin.math.roundToInt

private enum class HudTab(val label: String, @DrawableRes val iconRes: Int) {
    NOW("Now", R.drawable.ic_home),
    TRAFFIC("Traffic", R.drawable.ic_traffic),
    CAMERAS("Cameras", R.drawable.ic_camera),
    PARKING("Park & EV", R.drawable.ic_parking),
    ROUTE("Route", R.drawable.ic_navigation),
    DRIVE("Drive", R.drawable.ic_speed)
}

private val HudColorScheme = darkColorScheme(
    primary = HudColors.Accent,
    onPrimary = HudColors.OnAccent,
    primaryContainer = HudColors.Accent,
    onPrimaryContainer = HudColors.OnAccent,
    secondary = HudColors.Emerald,
    onSecondary = HudColors.OnAccent,
    background = HudColors.Bg,
    onBackground = HudColors.TextPrimary,
    surface = HudColors.Sheet,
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
    snap.speedSigns.filter { (it.distanceM ?: Float.MAX_VALUE) <= 1200f }.take(24).forEach { s ->
        out.add(MapMarker(s.lat, s.lon, MarkerKind.SPEED_SIGN, s.speedKph.toString()))
    }
    snap.speedCameras.forEach { c ->
        out.add(MapMarker(c.lat, c.lon, if (c.kind == com.github.trunone.drive_guard.opendata.CameraKind.AVERAGE_SPEED) MarkerKind.AVERAGE_SPEED else MarkerKind.CAMERA))
    }
    snap.parkingLocations.forEach { p -> out.add(MapMarker(p.lat, p.lon, MarkerKind.PARKING)) }
    snap.evChargers.take(45).forEach { e -> out.add(MapMarker(e.lat, e.lon, MarkerKind.EV)) }
    return out
}

@Composable
private fun hudTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = HudColors.TextPrimary,
    unfocusedTextColor = HudColors.TextPrimary,
    focusedContainerColor = HudColors.GlassSoft,
    unfocusedContainerColor = HudColors.GlassSoft,
    disabledContainerColor = HudColors.GlassSoft,
    cursorColor = HudColors.Accent,
    focusedBorderColor = HudColors.Accent,
    unfocusedBorderColor = HudColors.Border,
    focusedPlaceholderColor = HudColors.TextMuted,
    unfocusedPlaceholderColor = HudColors.TextMuted,
    focusedLeadingIconColor = HudColors.TextMuted,
    unfocusedLeadingIconColor = HudColors.TextMuted
)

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

    // Camera & Vision is off by default, so the open-data map is the default stage.
    var mapMode by rememberSaveable { mutableStateOf(!hud.visionEnabled) }
    var selectedTab by rememberSaveable { mutableStateOf(HudTab.NOW) }
    var sheetExpanded by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var mapView by remember { mutableStateOf<OsmMapView?>(null) }

    // Enabling Camera & Vision switches to the camera stage; disabling it falls back to the map.
    val toggleVision: (Boolean) -> Unit = { enabled ->
        actions.setVisionEnabled(enabled)
        mapMode = !enabled
    }

    BackHandler(enabled = settingsOpen) { settingsOpen = false }
    BackHandler(enabled = !settingsOpen && sheetExpanded) { sheetExpanded = false }

    val configuration = LocalConfiguration.current
    val portrait = configuration.screenHeightDp >= configuration.screenWidthDp
    val panelMaxHeight = (configuration.screenHeightDp * (if (portrait) 0.42f else 0.34f)).dp

    val lightName = driveState.visionResult?.active_color?.takeIf { it != "Unknown" }
        ?: driveState.activeState?.currentColor
    val liveStatus = remember(snap, hud.gForceEnabled, gForce.gXyMag, lightName) {
        val lastOk = snap.sources.values.filter { it.lastSuccessMs > 0 }.maxOfOrNull { it.lastSuccessMs } ?: 0L
        val updated = when {
            snap.loading && lastOk == 0L -> "Syncing open data…"
            lastOk == 0L -> "Waiting for data"
            else -> "Updated ${clockTime(lastOk)}"
        }
        val light = lightName?.let { it.lowercase().replaceFirstChar { c -> c.uppercase() } } ?: "—"
        val g = if (hud.gForceEnabled) String.format(Locale.US, "%.2fg", gForce.gXyMag) else "—"
        "$updated · Light: $light · G $g"
    }
    val tabSummary = when (selectedTab) {
        HudTab.NOW -> if (snap.events.isEmpty()) null else "${snap.events.size} events"
        HudTab.TRAFFIC -> "${snap.events.size} events"
        HudTab.CAMERAS -> "${snap.speedCameras.size} cameras"
        HudTab.PARKING -> "${snap.parkingLocations.size} P · ${snap.evChargers.size} EV"
        HudTab.ROUTE -> snap.route?.let { formatKm(it.distanceM) } ?: "OSRM"
        HudTab.DRIVE -> if (hud.visionEnabled) "Camera on" else "Camera off"
    }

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
                    onOpenWeather = {
                        selectedTab = HudTab.NOW
                        sheetExpanded = true
                    }
                )

                AlertBanner(
                    alert = hud.activeAlerts.firstOrNull(),
                    onClick = {
                        selectedTab = HudTab.NOW
                        sheetExpanded = true
                    }
                )

                // Stage overlay content (map controls, camera-off state, camera messages)
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (mapMode) {
                        GlassSurface(
                            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
                            cornerRadius = 22.dp,
                            color = HudColors.Glass,
                            contentPadding = PaddingValues(vertical = 2.dp)
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                MapControlButton(painterResource(R.drawable.ic_add), "Zoom in") { mapView?.zoomIn() }
                                ThinVerticalDivider()
                                MapControlButton(painterResource(R.drawable.ic_remove), "Zoom out") { mapView?.zoomOut() }
                                ThinVerticalDivider()
                                MapControlButton(painterResource(R.drawable.ic_my_location), "Recenter on my location") { mapView?.recenterOnUser() }
                            }
                        }
                        Text(
                            text = "© OpenStreetMap contributors",
                            color = HudColors.TextSecondary,
                            fontSize = 9.5.sp,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 12.dp, bottom = 8.dp)
                                .clip(RoundedCornerShape(50))
                                .background(HudColors.GlassSoft)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    } else if (!hud.visionEnabled) {
                        CameraOffCard(
                            hud = hud,
                            onEnable = { toggleVision(true) },
                            onUseMap = { mapMode = true },
                            modifier = Modifier.align(Alignment.Center).padding(horizontal = 24.dp)
                        )
                    }

                    val message = hud.cameraMessage
                    if (!mapMode && hud.visionEnabled && message != null) {
                        GlassSurface(
                            modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 8.dp),
                            cornerRadius = 14.dp,
                            color = HudColors.Glass,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            InlineMessage(message, HudColors.Amber)
                        }
                    } else if (!mapMode && hud.visionEnabled && hud.rtspMode && !hud.rtspConnected) {
                        GlassSurface(
                            modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 8.dp),
                            cornerRadius = 14.dp,
                            color = HudColors.Glass,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            InlineMessage("RTSP stream selected — connect in Settings or switch to the device camera", HudColors.Amber)
                        }
                    }
                }

                val selectTab: (HudTab) -> Unit = { tab ->
                    if (sheetExpanded && selectedTab == tab) {
                        sheetExpanded = false
                    } else {
                        selectedTab = tab
                        sheetExpanded = true
                    }
                }
                HudBottomSheet(
                    selectedTab = selectedTab,
                    sheetExpanded = sheetExpanded,
                    onSelectTab = selectTab,
                    onToggleSheet = { sheetExpanded = !sheetExpanded },
                    onCollapse = { sheetExpanded = false },
                    liveStatus = liveStatus,
                    tabSummary = tabSummary,
                    panelMaxHeight = panelMaxHeight
                ) {
                    when (selectedTab) {
                        HudTab.NOW -> NowPanel(snap, hud, actions, Modifier.fillMaxWidth())
                        HudTab.TRAFFIC -> TrafficPanel(snap, Modifier.fillMaxWidth())
                        HudTab.CAMERAS -> CamerasPanel(snap, Modifier.fillMaxWidth())
                        HudTab.PARKING -> ParkingPanel(snap, Modifier.fillMaxWidth())
                        HudTab.ROUTE -> RoutePanel(snap, actions, Modifier.fillMaxWidth())
                        HudTab.DRIVE -> DrivePanel(
                            trafficLightViewModel = trafficLightViewModel,
                            gForce = gForce,
                            hud = hud,
                            onEnableVision = { toggleVision(true) },
                            actions = actions,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            if (settingsOpen) {
                SettingsOverlay(
                    hud = hud,
                    snap = snap,
                    actions = actions,
                    onVisionToggle = toggleVision,
                    onClose = { settingsOpen = false }
                )
            }
        }
    }
}

@Composable
private fun ThinVerticalDivider() {
    Box(Modifier.width(18.dp).height(1.dp).background(HudColors.Divider))
}

// -------------------------------------------------------------------------------------------------
// Top bar
// -------------------------------------------------------------------------------------------------

@Composable
private fun TopBar(
    hud: HudUiState,
    snap: OpenDataSnapshot,
    mapMode: Boolean,
    onToggleMap: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenWeather: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlassSurface(
            cornerRadius = 18.dp,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = snap.speedKmh?.roundToInt()?.toString() ?: "--",
                        color = HudColors.TextPrimary,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Black,
                        lineHeight = 28.sp
                    )
                    Text("km/h", color = HudColors.TextSecondary, fontSize = 9.sp, letterSpacing = 0.8.sp)
                }
                Spacer(Modifier.width(10.dp))
                val limit = snap.currentSpeedLimitKph
                val speed = snap.speedKmh
                SpeedLimitBadge(limit, overLimit = limit != null && speed != null && speed > limit + 5f, size = 40.dp)
            }
        }

        Spacer(Modifier.weight(1f))

        val w = snap.weather
        val rain = w?.precipProbabilityNextHour?.takeIf { it >= 25 }?.let { " · $it%" } ?: ""
        val weatherText = when {
            w != null -> "${w.icon} ${w.temperatureC.roundToInt()}°C$rain"
            snap.loading -> "Loading…"
            else -> "Weather --"
        }
        GlassSurface(
            modifier = Modifier
                .widthIn(max = 124.dp)
                .clip(RoundedCornerShape(50))
                .clickable(onClick = onOpenWeather),
            cornerRadius = 50.dp,
            color = HudColors.Glass,
            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 9.dp)
        ) {
            Text(
                text = weatherText,
                color = if (w != null) HudColors.TextPrimary else HudColors.TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        IconCircleButton(
            painter = painterResource(if (mapMode) R.drawable.ic_camera else R.drawable.ic_map),
            contentDescription = if (mapMode) "Switch to camera" else "Switch to map",
            onClick = onToggleMap,
            active = mapMode
        )
        Spacer(Modifier.width(6.dp))
        IconCircleButton(
            painter = painterResource(R.drawable.ic_settings),
            contentDescription = "Settings",
            onClick = onOpenSettings,
            badgeColor = if (hud.modelError != null && hud.visionEnabled) HudColors.Red else null
        )
    }
}

@Composable
private fun AlertBanner(alert: Hazard?, onClick: () -> Unit) {
    AnimatedVisibility(
        visible = alert != null,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically()
    ) {
        val a = alert ?: return@AnimatedVisibility
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(50))
                .background(severityColor(a.severity).copy(alpha = 0.92f))
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(severityEmoji(a.severity), fontSize = 14.sp)
            Spacer(Modifier.width(8.dp))
            Text(
                text = a.message,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun CameraOffCard(
    hud: HudUiState,
    onEnable: () -> Unit,
    onUseMap: () -> Unit,
    modifier: Modifier = Modifier
) {
    GlassSurface(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 22.dp,
        color = HudColors.Glass,
        contentPadding = PaddingValues(20.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(HudColors.Accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_camera),
                    contentDescription = null,
                    tint = HudColors.Accent,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Camera & Vision is off",
                color = HudColors.TextPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (hud.rtspMode) {
                    "RTSP source is selected. Enable Camera & Vision and connect your stream in Settings, or switch back to the device camera."
                } else {
                    "Object detection, hazard warnings and traffic-light recognition are disabled by default. Enable the camera when you want them."
                },
                color = HudColors.TextSecondary,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                textAlign = TextAlign.Center
            )
            hud.cameraMessage?.let { msg ->
                Spacer(Modifier.height(10.dp))
                InlineMessage(msg, HudColors.Amber)
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onEnable,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_camera),
                    contentDescription = null,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("Enable Camera & Vision", fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Use the map instead",
                color = HudColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onUseMap)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}

// -------------------------------------------------------------------------------------------------
// Bottom sheet with fixed 6-tab navigation
// -------------------------------------------------------------------------------------------------

@Composable
private fun HudBottomSheet(
    selectedTab: HudTab,
    sheetExpanded: Boolean,
    onSelectTab: (HudTab) -> Unit,
    onToggleSheet: () -> Unit,
    onCollapse: () -> Unit,
    liveStatus: String,
    tabSummary: String?,
    panelMaxHeight: Dp,
    panel: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(HudColors.Sheet)
            .border(1.dp, HudColors.Border, shape),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onToggleSheet
                )
                .padding(top = 8.dp, bottom = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(width = 40.dp, height = 4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(HudColors.TextMuted.copy(alpha = 0.7f))
            )
        }

        if (sheetExpanded) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = selectedTab.label,
                            color = HudColors.TextPrimary,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        if (tabSummary != null) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = tabSummary,
                                color = HudColors.Accent,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                modifier = Modifier.padding(bottom = 1.dp)
                            )
                        }
                    }
                    Text(
                        text = liveStatus,
                        color = HudColors.TextMuted,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconCircleButton(
                    painter = painterResource(R.drawable.ic_chevron_down),
                    contentDescription = "Collapse panel",
                    onClick = onCollapse,
                    size = 34.dp
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HudTab.values().forEach { tab ->
                HudTabItem(
                    tab = tab,
                    selected = sheetExpanded && selectedTab == tab,
                    onClick = { onSelectTab(tab) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (sheetExpanded) {
            Box(modifier = Modifier.fillMaxWidth().height(panelMaxHeight)) {
                panel()
            }
        } else {
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun HudTabItem(
    tab: HudTab,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tint = if (selected) HudColors.Accent else HudColors.TextSecondary
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(if (selected) HudColors.Accent.copy(alpha = 0.16f) else Color.Transparent)
                .padding(horizontal = 12.dp, vertical = 4.dp)
        ) {
            Icon(
                painter = painterResource(tab.iconRes),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = tab.label,
            color = tint,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

// -------------------------------------------------------------------------------------------------
// Settings overlay
// -------------------------------------------------------------------------------------------------

@Composable
private fun SettingsOverlay(
    hud: HudUiState,
    snap: OpenDataSnapshot,
    actions: HudActions,
    onVisionToggle: (Boolean) -> Unit,
    onClose: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HudColors.Scrim)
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
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, top = 16.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Settings",
                    color = HudColors.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.weight(1f)
                )
                IconCircleButton(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = "Close settings",
                    onClick = onClose,
                    size = 36.dp
                )
            }
            ThinDivider()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(top = 2.dp, bottom = 24.dp)
            ) {
                SettingsBody(hud, snap, actions, onVisionToggle)
            }
        }
    }
}

@Composable
private fun SettingsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    GlassSurface(
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        cornerRadius = 18.dp,
        color = HudColors.Card,
        borderColor = HudColors.Border,
        contentPadding = PaddingValues(vertical = 2.dp)
    ) {
        Column(content = content)
    }
}

@Composable
private fun SettingsBody(
    hud: HudUiState,
    snap: OpenDataSnapshot,
    actions: HudActions,
    onVisionToggle: (Boolean) -> Unit
) {
    // ---- Camera & Vision ----
    SectionHeader("Camera & Vision")
    SettingsCard {
        SettingSwitchRow(
            title = "Camera & Vision",
            subtitle = if (hud.visionEnabled) {
                "Camera analysis, hazard warnings and traffic-light detection are active"
            } else {
                "Off by default · Object detection, hazards and traffic lights"
            },
            checked = hud.visionEnabled,
            onCheckedChange = onVisionToggle
        )
        hud.cameraMessage?.let { msg ->
            InlineMessage(msg, HudColors.Amber, Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
        }
        if (hud.visionEnabled) {
            RowDivider(start = 14.dp)
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ChoiceChip("Device camera", selected = !hud.rtspMode, onClick = { actions.setRtspMode(false) })
                ChoiceChip("RTSP stream", selected = hud.rtspMode, onClick = { actions.setRtspMode(true) })
            }
            if (hud.rtspMode) {
                RowDivider(start = 14.dp)
                val kb = LocalSoftwareKeyboardController.current
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    OutlinedTextField(
                        value = hud.rtspUrl,
                        onValueChange = actions.updateRtspUrl,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("rtsp://host:port/path", fontSize = 13.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = hudTextFieldColors(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { kb?.hide() })
                    )
                    Row(modifier = Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = { actions.setRtspConnected(!hud.rtspConnected) },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (hud.rtspConnected) HudColors.Red else HudColors.Accent,
                                contentColor = if (hud.rtspConnected) Color.White else HudColors.OnAccent
                            ),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            modifier = Modifier.height(38.dp)
                        ) {
                            Text(if (hud.rtspConnected) "Disconnect" else "Connect", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (hud.rtspConnected) "Connected – watchdog active" else "Not connected",
                            color = HudColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }

    // ---- AI models ----
    SectionHeader("AI models")
    SettingsCard {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(if (hud.modelsReady) R.drawable.ic_check_circle else R.drawable.ic_warning),
                    contentDescription = null,
                    tint = if (hud.modelsReady) HudColors.Emerald else HudColors.Red,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (hud.modelsReady) "Detector + traffic-state classifier loaded" else "Models missing or invalid",
                    color = HudColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
            }
            if (!hud.modelsReady && hud.modelError != null) {
                Text(
                    hud.modelError,
                    color = HudColors.TextSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = actions.importModel,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Text("Import model (.tflite)", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            }
        }
    }

    // ---- Hazard thresholds ----
    SectionHeader("Hazard thresholds")
    SettingsCard {
        val t = hud.thresholds
        SettingSliderRow("Safe headway", String.format(Locale.US, "%.1f s", t.safeHeadwayS), t.safeHeadwayS, 0.5f..5.0f) {
            actions.setThresholds(t.copy(safeHeadwayS = (it * 10).roundToInt() / 10f))
        }
        RowDivider(start = 14.dp)
        SettingSliderRow("Critical headway", String.format(Locale.US, "%.1f s", t.critHeadwayS), t.critHeadwayS, 0.2f..3.0f) {
            actions.setThresholds(t.copy(critHeadwayS = (it * 10).roundToInt() / 10f))
        }
        RowDivider(start = 14.dp)
        SettingSliderRow("Critical TTC", String.format(Locale.US, "%.1f s", t.critTtcS), t.critTtcS, 0.5f..5.0f) {
            actions.setThresholds(t.copy(critTtcS = (it * 10).roundToInt() / 10f))
        }
        RowDivider(start = 14.dp)
        SettingSliderRow("Critical alert cooldown", "${t.critCooldownS} s", t.critCooldownS.toFloat(), 1f..10f) {
            actions.setThresholds(t.copy(critCooldownS = it.roundToInt()))
        }
        RowDivider(start = 14.dp)
        SettingSliderRow("Warning alert cooldown", "${t.warnCooldownS} s", t.warnCooldownS.toFloat(), 1f..20f) {
            actions.setThresholds(t.copy(warnCooldownS = it.roundToInt()))
        }
        RowDivider(start = 14.dp)
        SettingSliderRow("Info alert cooldown", "${t.infoCooldownS} s", t.infoCooldownS.toFloat(), 5f..60f) {
            actions.setThresholds(t.copy(infoCooldownS = it.roundToInt()))
        }
    }

    // ---- G-Force ----
    SectionHeader("G-Force meter")
    SettingsCard {
        SettingSwitchRow(
            title = "G-Force meter",
            subtitle = "Radar chart, gravity-aligned Z bar and peak recording",
            checked = hud.gForceEnabled,
            onCheckedChange = actions.setGForceEnabled
        )
        RowDivider(start = 14.dp)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = actions.calibrateGForce,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, HudColors.Border),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                modifier = Modifier.height(36.dp)
            ) { Text("Calibrate orientation", fontSize = 12.sp) }
            OutlinedButton(
                onClick = actions.resetGForcePeaks,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, HudColors.Border),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                modifier = Modifier.height(36.dp)
            ) { Text("Reset peaks", fontSize = 12.sp) }
        }
    }

    // ---- Open data ----
    SectionHeader("Open data sources", trailing = "Keyless public feeds")
    SettingsCard {
        val c = hud.openDataConfig
        SettingSwitchRow("NDW live traffic & roadworks", "Incidents, jams, obstructions, closures, temp limits", c.trafficEnabled) {
            actions.setOpenDataConfig(c.copy(trafficEnabled = it))
        }
        RowDivider(start = 14.dp)
        SettingSwitchRow("NDW matrix signs", "Overhead variable message signs", c.matrixSignsEnabled) {
            actions.setOpenDataConfig(c.copy(matrixSignsEnabled = it))
        }
        RowDivider(start = 14.dp)
        SettingSwitchRow("NDW travel times", "Most delayed routes (60 s refresh)", c.travelTimesEnabled) {
            actions.setOpenDataConfig(c.copy(travelTimesEnabled = it))
        }
        RowDivider(start = 14.dp)
        SettingSwitchRow("NDW speed-limit signs", "Wegkenmerken A1 signs around you", c.speedSignsEnabled) {
            actions.setOpenDataConfig(c.copy(speedSignsEnabled = it))
        }
        RowDivider(start = 14.dp)
        SettingSwitchRow("Speed cameras (OSM)", "Fixed cameras & average-speed sections", c.speedCamerasEnabled) {
            actions.setOpenDataConfig(c.copy(speedCamerasEnabled = it))
        }
        RowDivider(start = 14.dp)
        SettingSwitchRow("EV chargers (OSM)", "Charging stations within 2.2 km", c.evChargersEnabled) {
            actions.setOpenDataConfig(c.copy(evChargersEnabled = it))
        }
        RowDivider(start = 14.dp)
        SettingSwitchRow("Parking (RDW)", "Garages, parking zones & regulations", c.parkingEnabled) {
            actions.setOpenDataConfig(c.copy(parkingEnabled = it))
        }
        RowDivider(start = 14.dp)
        SettingSwitchRow("Weather (Open-Meteo)", "Current conditions, hourly forecast, road risk", c.weatherEnabled) {
            actions.setOpenDataConfig(c.copy(weatherEnabled = it))
        }
        RowDivider(start = 14.dp)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = actions.refreshOpenData,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Icon(painterResource(R.drawable.ic_refresh), contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text("Refresh all data", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(10.dp))
            val errs = snap.sources.values.count { it.error != null }
            Text(
                if (errs == 0) "All sources OK" else "$errs source(s) unavailable",
                color = if (errs == 0) HudColors.Emerald else HudColors.Amber,
                fontSize = 12.sp
            )
        }
    }

    // ---- About & attribution ----
    SectionHeader("About & data attribution")
    SettingsCard {
        Text(
            "DriveGuard combines optional on-device Camera & Vision, iVRI MQTT signals and open data:\n" +
                "• NDW Open Data Portaal – DATEX II traffic, roadworks, closures, temp limits, matrix signs, travel times (opendata.ndw.nu)\n" +
                "• NDW Wegkenmerken – traffic sign API (A1 speed limits)\n" +
                "• © OpenStreetMap contributors (ODbL) – speed cameras, EV chargers, map tiles\n" +
                "• RDW Open Data Parkeren (CC0) – parking locations, zones, regulations\n" +
                "• Open-Meteo (CC BY 4.0) – weather forecast\n" +
                "• PDOK Locatieserver – place search; OSRM demo – route planning\n" +
                "Always stay attentive while driving.",
            color = HudColors.TextSecondary,
            fontSize = 11.sp,
            lineHeight = 15.5.sp,
            modifier = Modifier.padding(14.dp)
        )
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = HudColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    color = HudColors.TextSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.padding(top = 1.dp)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = HudColors.Accent,
                checkedBorderColor = HudColors.Accent,
                uncheckedThumbColor = HudColors.TextSecondary,
                uncheckedTrackColor = HudColors.Chip,
                uncheckedBorderColor = HudColors.Border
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
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = HudColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(valueText, color = HudColors.Accent, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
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
