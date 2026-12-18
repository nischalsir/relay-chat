package com.talkora.ui.relay

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme

/** The admin panel's pieces: one look for every tab, so the screens read as one tool. */

internal fun AdminTab.icon(): ImageVector = when (this) {
    AdminTab.OVERVIEW -> TalkoraIcons.Info
    AdminTab.STARS -> TalkoraIcons.Star
    AdminTab.VERIFICATION -> TalkoraIcons.Shield
    AdminTab.INBOX -> TalkoraIcons.ChatBubble
    AdminTab.TICKETS -> TalkoraIcons.Flag
    AdminTab.CHANNELS -> TalkoraIcons.ChatBubble
    AdminTab.ANNOUNCEMENTS -> TalkoraIcons.Bell
    AdminTab.FESTIVALS -> TalkoraIcons.Star
    AdminTab.PACKS -> TalkoraIcons.Sticker
    AdminTab.FAQ -> TalkoraIcons.Search
    AdminTab.SETTINGS -> TalkoraIcons.Settings
    AdminTab.ADMINS -> TalkoraIcons.Friends
}

/** The sections as pills, each with how many things wait in it. The chosen one scrolls into view. */
@Composable
internal fun AdminNav(tabs: List<AdminTab>, current: AdminTab, badges: Map<AdminTab, Int?>, onPick: (AdminTab) -> Unit) {
    val colors = TalkoraTheme.colors
    val list = rememberLazyListState()
    LaunchedEffect(current, tabs) {
        val i = tabs.indexOf(current)
        if (i >= 0) list.animateScrollToItem((i - 1).coerceAtLeast(0))
    }
    LazyRow(
        state = list,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(tabs, key = { _, t -> t.name }) { _, t ->
            val chosen = t == current
            Surface(
                onClick = { onPick(t) },
                shape = CircleShape,
                color = if (chosen) colors.accent else colors.surfaceSubtle,
                contentColor = if (chosen) colors.onAccent else colors.textPrimary,
            ) {
                Row(
                    Modifier.padding(start = 12.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(t.icon(), contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(t.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    val n = badges[t] ?: 0
                    if (n > 0) {
                        Spacer(Modifier.width(6.dp))
                        CountBadge(n, onAccent = chosen)
                    }
                }
            }
        }
    }
}

@Composable
internal fun CountBadge(n: Int, onAccent: Boolean = false) {
    val colors = TalkoraTheme.colors
    Box(
        Modifier.defaultMinSize(minWidth = 20.dp, minHeight = 20.dp).clip(CircleShape)
            .background(if (onAccent) colors.onAccent else colors.destructive)
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (n > 99) "99+" else n.toString(),
            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
            color = if (onAccent) colors.accent else Color.White,
        )
    }
}

/** A small heading above a group, with an optional action on the right. */
@Composable
internal fun AdminSectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val colors = TalkoraTheme.colors
    Row(
        modifier.fillMaxWidth().padding(start = 22.dp, end = 12.dp, top = 18.dp, bottom = 6.dp).defaultMinSize(minHeight = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.textSecondary, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

/** Rows that belong together, on one rounded surface. */
@Composable
internal fun AdminGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = TalkoraTheme.colors.surfaceElevated,
        shape = RoundedCornerShape(20.dp),
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) { Column(content = content) }
}

/** One line in a group: what it is, a word about it, and what sits on the right. */
@Composable
internal fun AdminRow(
    title: String,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    divider: Boolean = false,
    subtitleLines: Int = 2,
    onClick: (() -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    Column {
        Row(
            Modifier.fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) { leading(); Spacer(Modifier.width(12.dp)) }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = subtitleLines, overflow = TextOverflow.Ellipsis)
                }
            }
            if (trailing != null) { Spacer(Modifier.width(10.dp)); trailing() }
        }
        if (divider) {
            HorizontalDivider(
                color = colors.divider.copy(alpha = 0.6f), thickness = 0.5.dp,
                modifier = Modifier.padding(start = if (leading != null) 64.dp else 16.dp),
            )
        }
    }
}

internal enum class Tone { ACCENT, GOOD, WARN, BAD, MUTED }

@Composable
internal fun toneColor(tone: Tone): Color {
    val colors = TalkoraTheme.colors
    return when (tone) {
        Tone.ACCENT -> colors.accent
        Tone.GOOD -> colors.online
        Tone.WARN -> colors.warning
        Tone.BAD -> colors.destructive
        Tone.MUTED -> colors.textMuted
    }
}

/** A word in a soft pill: Published, Sent, Scheduled, Open. */
@Composable
internal fun StatusPill(text: String, tone: Tone) {
    val c = toneColor(tone)
    Surface(shape = CircleShape, color = c.copy(alpha = 0.14f)) {
        Text(
            text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = c, maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
        )
    }
}

/** An icon on a soft tile of its colour, for the start of a row. */
@Composable
internal fun IconTile(icon: ImageVector, tone: Tone, size: Dp = 36.dp) {
    val c = toneColor(tone)
    Box(Modifier.size(size).clip(RoundedCornerShape(11.dp)).background(c.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = c, modifier = Modifier.size(size * 0.5f))
    }
}

/** A number and what it counts. Tinted when it needs someone. */
@Composable
internal fun StatTile(label: String, value: Int, tone: Tone, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val colors = TalkoraTheme.colors
    val urgent = tone != Tone.MUTED && value > 0
    Surface(
        color = if (urgent) toneColor(tone).copy(alpha = 0.12f) else colors.surfaceElevated,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier.then(if (onClick != null) Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick) else Modifier),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                value.toString(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                color = if (urgent) toneColor(tone) else colors.textPrimary,
            )
            Text(label, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary, maxLines = 2)
        }
    }
}

/** Nothing here yet: a calm line in the middle. */
@Composable
internal fun AdminEmpty(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodyMedium, color = TalkoraTheme.colors.textSecondary, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp),
    )
}

@Composable
internal fun AdminSpacer(height: Dp = 24.dp) = Spacer(Modifier.height(height))
