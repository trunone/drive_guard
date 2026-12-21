package com.github.trunone.drive_guard.ui.hud

import androidx.compose.ui.graphics.Color
import com.github.trunone.drive_guard.Severity
import com.github.trunone.drive_guard.opendata.RoadEventCategory
import com.github.trunone.drive_guard.ui.map.MarkerKind
import java.util.Locale
import kotlin.math.roundToInt

/** Single dark palette for the whole HUD: one cyan accent, semantic status colours, soft surfaces. */
object HudColors {
    val Bg = Color(0xFF0B1220)
    val Glass = Color(0xF2141B2D)
    val GlassSoft = Color(0xE60F172A)
    val Sheet = Color(0xF7141B2D)
    val Card = Color(0xFF1A2438)
    val Chip = Color(0xFF1E293B)
    val Border = Color(0x26FFFFFF)
    val Divider = Color(0x1AFFFFFF)
    val Scrim = Color(0xB3000000)
    val OnAccent = Color(0xFF06121F)
    val Accent = Color(0xFF38BDF8)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)
    val Green = Color(0xFF22C55E)
    val Emerald = Color(0xFF10B981)
    val Amber = Color(0xFFF59E0B)
    val Orange = Color(0xFFF97316)
    val Red = Color(0xFFEF4444)
    val RedDark = Color(0xFFDC2626)
    val Purple = Color(0xFFA855F7)
    val Blue = Color(0xFF3B82F6)
    val Cyan = Color(0xFF06B6D4)
    val Pink = Color(0xFFEC4899)
}

fun categoryEmoji(cat: RoadEventCategory): String = when (cat) {
    RoadEventCategory.ACCIDENT -> "💥"
    RoadEventCategory.JAM -> "🚗"
    RoadEventCategory.OBSTRUCTION -> "⚠️"
    RoadEventCategory.ROADWORKS -> "🚧"
    RoadEventCategory.CLOSURE -> "⛔"
    RoadEventCategory.TEMP_SPEED_LIMIT -> "🔢"
    RoadEventCategory.SHOULDER_RUNNING -> "➡️"
    RoadEventCategory.REROUTING -> "↪️"
    RoadEventCategory.WEATHER -> "🌧️"
    RoadEventCategory.OTHER -> "ℹ️"
}

fun categoryColor(cat: RoadEventCategory): Color = when (cat) {
    RoadEventCategory.ACCIDENT -> HudColors.Red
    RoadEventCategory.JAM -> HudColors.Orange
    RoadEventCategory.OBSTRUCTION -> Color(0xFFEAB308)
    RoadEventCategory.ROADWORKS -> HudColors.Amber
    RoadEventCategory.CLOSURE -> HudColors.RedDark
    RoadEventCategory.TEMP_SPEED_LIMIT -> Color(0xFF8B5CF6)
    RoadEventCategory.SHOULDER_RUNNING -> HudColors.Cyan
    RoadEventCategory.REROUTING -> HudColors.Blue
    RoadEventCategory.WEATHER -> HudColors.Accent
    RoadEventCategory.OTHER -> HudColors.TextMuted
}

fun categoryLabel(cat: RoadEventCategory): String = when (cat) {
    RoadEventCategory.ACCIDENT -> "Accidents"
    RoadEventCategory.JAM -> "Traffic jams"
    RoadEventCategory.OBSTRUCTION -> "Obstructions"
    RoadEventCategory.ROADWORKS -> "Roadworks"
    RoadEventCategory.CLOSURE -> "Closures"
    RoadEventCategory.TEMP_SPEED_LIMIT -> "Speed limits"
    RoadEventCategory.SHOULDER_RUNNING -> "Hard shoulder"
    RoadEventCategory.REROUTING -> "Detours"
    RoadEventCategory.WEATHER -> "Weather"
    RoadEventCategory.OTHER -> "Other"
}

fun markerKindFor(cat: RoadEventCategory): MarkerKind = when (cat) {
    RoadEventCategory.ACCIDENT -> MarkerKind.ACCIDENT
    RoadEventCategory.JAM -> MarkerKind.JAM
    RoadEventCategory.OBSTRUCTION -> MarkerKind.OBSTRUCTION
    RoadEventCategory.ROADWORKS -> MarkerKind.ROADWORKS
    RoadEventCategory.CLOSURE -> MarkerKind.CLOSURE
    RoadEventCategory.TEMP_SPEED_LIMIT -> MarkerKind.TEMP_SPEED
    RoadEventCategory.SHOULDER_RUNNING -> MarkerKind.SHOULDER
    RoadEventCategory.REROUTING -> MarkerKind.REROUTING
    else -> MarkerKind.OTHER_EVENT
}

fun severityColor(severity: Severity): Color = when (severity) {
    Severity.CRITICAL -> HudColors.Red
    Severity.WARNING -> HudColors.Amber
    Severity.INFO -> HudColors.Emerald
}

fun severityEmoji(severity: Severity): String = when (severity) {
    Severity.CRITICAL -> "🚨"
    Severity.WARNING -> "⚠️"
    Severity.INFO -> "ℹ️"
}

fun formatDistance(meters: Float?): String {
    if (meters == null) return ""
    return if (meters >= 1000f) String.format(Locale.US, "%.1f km", meters / 1000f)
    else "${(meters / 10f).roundToInt().coerceAtLeast(1) * 10} m"
}

fun formatKm(meters: Double): String =
    if (meters >= 1000.0) String.format(Locale.US, "%.1f km", meters / 1000.0) else "${meters.roundToInt()} m"

fun formatMinutes(seconds: Double): String {
    val totalMin = (seconds / 60.0).roundToInt().coerceAtLeast(1)
    return if (totalMin >= 60) "${totalMin / 60} h ${totalMin % 60} min" else "$totalMin min"
}

fun clockTime(epochMs: Long): String {
    val cal = java.util.Calendar.getInstance()
    cal.timeInMillis = epochMs
    return String.format(Locale.US, "%02d:%02d", cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE))
}

fun etaClock(nowMs: Long, durationSec: Double): String = clockTime(nowMs + (durationSec * 1000).toLong())

fun windDirectionLabel(deg: Int): String {
    val dirs = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    return dirs[(((deg % 360) + 360) % 360 + 22) / 45 % 8]
}
