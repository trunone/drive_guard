package com.github.trunone.drive_guard.ui.hud

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.trunone.drive_guard.R

/** Rounded translucent surface used for the top bar, map controls, sheet and cards. */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 18.dp,
    color: Color = HudColors.Glass,
    borderColor: Color = HudColors.Border,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(color)
            .border(1.dp, borderColor, shape)
            .padding(contentPadding)
    ) {
        content()
    }
}

/** Round monochrome icon button used for top-bar actions, map controls and sheet actions. */
@Composable
fun IconCircleButton(
    painter: Painter,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    active: Boolean = false,
    badgeColor: Color? = null
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(if (active) HudColors.Accent.copy(alpha = 0.18f) else HudColors.Glass)
            .border(1.dp, if (active) HudColors.Accent.copy(alpha = 0.7f) else HudColors.Border, CircleShape)
            .semantics { this.contentDescription = contentDescription }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painter,
            contentDescription = null,
            tint = if (active) HudColors.Accent else HudColors.TextPrimary,
            modifier = Modifier.size((size.value * 0.5f).dp)
        )
        if (badgeColor != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(size * 0.12f)
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(badgeColor)
            )
        }
    }
}

/** Flat map control inside the vertical map-control pill. */
@Composable
fun MapControlButton(painter: Painter, contentDescription: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(42.dp)
            .semantics { this.contentDescription = contentDescription }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painter,
            contentDescription = null,
            tint = HudColors.TextPrimary,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
fun SpeedLimitBadge(limitKph: Int?, overLimit: Boolean, modifier: Modifier = Modifier, size: Dp = 42.dp) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Color.White)
            .border(if (overLimit) 5.dp else 4.dp, if (overLimit) Color(0xFFFF2D2D) else Color(0xFFDC2626), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = limitKph?.toString() ?: "--",
            color = Color(0xFF0F172A),
            fontWeight = FontWeight.ExtraBold,
            fontSize = when {
                limitKph == null -> 14.sp
                limitKph >= 100 -> 14.sp
                else -> 17.sp
            },
            maxLines = 1
        )
    }
}

/** Compact selectable pill (e.g. Device camera / RTSP stream in Settings). */
@Composable
fun ChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (selected) HudColors.Accent.copy(alpha = 0.18f) else HudColors.Chip)
            .border(1.dp, if (selected) HudColors.Accent.copy(alpha = 0.7f) else HudColors.Border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) HudColors.TextPrimary else HudColors.TextSecondary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 4.dp, start = 2.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween
    ) {
        Text(
            text = title.uppercase(),
            color = HudColors.TextSecondary,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.9.sp
        )
        if (trailing != null) {
            Text(text = trailing, color = HudColors.TextMuted, fontSize = 10.5.sp, maxLines = 1)
        }
    }
}

/** Soft card that groups related rows inside sheets and settings. */
@Composable
fun ListCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    GlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        cornerRadius = 18.dp,
        color = HudColors.Card,
        borderColor = HudColors.Border,
        contentPadding = PaddingValues(vertical = 2.dp)
    ) {
        Column(content = content)
    }
}

/** Inset divider between rows of a [ListCard]. */
@Composable
fun RowDivider(modifier: Modifier = Modifier, start: Dp = 56.dp) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = start, end = 12.dp)
            .height(1.dp)
            .background(HudColors.Divider)
    )
}

@Composable
private fun BadgeBox(accent: Color, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
private fun LeadIcon(painter: Painter, accent: Color) {
    Icon(
        painter = painter,
        contentDescription = null,
        tint = accent,
        modifier = Modifier.size(18.dp)
    )
}

/**
 * Standard list row: tinted badge (emoji for map-marker categories, or a monochrome vector icon),
 * title + subtitle on the left and an optional trailing value.
 */
@Composable
fun ListItemRow(
    title: String,
    subtitle: String,
    accent: Color,
    modifier: Modifier = Modifier,
    emoji: String? = null,
    icon: Painter? = null,
    trailing: String? = null,
    trailingColor: Color = HudColors.Accent,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 9.dp, horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BadgeBox(accent) {
            when {
                emoji != null -> Text(text = emoji, fontSize = 15.sp)
                icon != null -> LeadIcon(icon, accent)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = HudColors.TextPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    color = HudColors.TextSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = trailing,
                color = trailingColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = HudColors.TextMuted,
        fontSize = 12.5.sp,
        lineHeight = 17.sp,
        modifier = modifier.padding(vertical = 12.dp, horizontal = 4.dp)
    )
}

@Composable
fun ThinDivider(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth().height(1.dp).background(HudColors.Divider))
}

/** Small inline status message with a leading icon. */
@Composable
fun InlineMessage(text: String, color: Color = HudColors.Amber, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painter = painterResource(R.drawable.ic_warning),
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(text = text, color = color, fontSize = 11.5.sp, lineHeight = 15.sp)
    }
}
