package com.talkora.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme

/*
 * Settings, the way Relay draws them: rows gathered into rounded cards, each row led by a small coloured tile so the
 * eye finds "Privacy" by its green before it reads the word. Outside a card (a long-press sheet, say) the same row
 * stays quiet, with a plain icon.
 */

/** True inside a [SettingsSectionCard]: rows there wear coloured tiles. */
private val LocalInCard = compositionLocalOf { false }

/** A group of settings: a small heading, then its rows on one rounded card. */
@Composable
fun SettingsSectionCard(
    title: String? = null,
    modifier: Modifier = Modifier,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = TalkoraTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        if (title != null) SettingsHeading(title)
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = colors.surfaceSubtle,
            modifier = Modifier.fillMaxWidth(),
        ) {
            CompositionLocalProvider(LocalInCard provides true) {
                Column(Modifier.padding(vertical = 4.dp), content = content)
            }
        }
        if (footer != null) {
            Text(
                text = footer,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            )
        }
    }
}

/** The small capital heading over a group. */
@Composable
fun SettingsHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.1.sp),
        fontWeight = FontWeight.SemiBold,
        color = TalkoraTheme.colors.textMuted,
        modifier = modifier.padding(start = 16.dp, bottom = 8.dp),
    )
}

@Composable
fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    destructive: Boolean = false,
    showChevron: Boolean = true,
    showDivider: Boolean = false,
    /** A short value on the right, before the chevron: "Off", "3", "Everyone". */
    value: String? = null,
    /** The tile's colour; by default each icon has its own. */
    tone: Color? = null,
) {
    val colors = TalkoraTheme.colors
    val inCard = LocalInCard.current
    val titleColor = if (destructive) colors.destructive else colors.textPrimary
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (inCard) 58.dp else 52.dp)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowIcon(icon, inCard, destructive, tone)
            Spacer(Modifier.width(if (inCard) 14.dp else 16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = titleColor,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                }
            }
            if (value != null) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp).widthIn(max = 120.dp),
                )
            }
            if (showChevron && onClick != null) {
                Icon(
                    imageVector = TalkoraIcons.ChevronRight,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.padding(start = 6.dp).size(16.dp),
                )
            }
        }
        if (showDivider) RowDivider(inCard)
    }
}

@Composable
fun SettingsToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    showDivider: Boolean = false,
    enabled: Boolean = true,
    tone: Color? = null,
) {
    val colors = TalkoraTheme.colors
    val inCard = LocalInCard.current
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (inCard) 58.dp else 52.dp)
                .clickable(enabled = enabled) { onCheckedChange(!checked) }
                .semantics {
                    role = Role.Switch
                    stateDescription = if (checked) "On" else "Off"
                }
                .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)
                .alpha(if (enabled) 1f else 0.45f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowIcon(icon, inCard, destructive = false, tone = tone)
            Spacer(Modifier.width(if (inCard) 14.dp else 16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = colors.accent,
                    checkedBorderColor = Color.Transparent,
                    uncheckedThumbColor = Color.White,
                    uncheckedTrackColor = colors.dashedBorder,
                    uncheckedBorderColor = Color.Transparent,
                    disabledCheckedTrackColor = colors.accent.copy(alpha = 0.5f),
                    disabledUncheckedTrackColor = colors.dashedBorder.copy(alpha = 0.5f),
                    disabledUncheckedBorderColor = Color.Transparent,
                ),
            )
        }
        if (showDivider) RowDivider(inCard)
    }
}

/** In a card, a small coloured tile; elsewhere, a plain icon. */
@Composable
fun SettingsTile(icon: ImageVector, tone: Color, size: androidx.compose.ui.unit.Dp = 32.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.31f))
            .background(Brush.verticalGradient(listOf(lerp(tone, Color.White, 0.14f), tone))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.56f))
    }
}

@Composable
private fun RowIcon(icon: ImageVector, inCard: Boolean, destructive: Boolean, tone: Color?) {
    val colors = TalkoraTheme.colors
    if (inCard) {
        SettingsTile(icon, if (destructive) SettingsTones.Red else tone ?: settingsTone(icon))
    } else {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (destructive) colors.destructive else colors.textPrimary,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun RowDivider(inCard: Boolean) {
    HorizontalDivider(
        color = TalkoraTheme.colors.divider.copy(alpha = 0.7f),
        thickness = 0.75.dp,
        modifier = Modifier.padding(start = if (inCard) 62.dp else 54.dp),
    )
}

/** The tile colours. Picked to read on light and dark pages alike. */
object SettingsTones {
    val Blue = Color(0xFF3B82F6)
    val Green = Color(0xFF16A34A)
    val Mint = Color(0xFF10B981)
    val Teal = Color(0xFF0D9488)
    val Cyan = Color(0xFF0891B2)
    val Sky = Color(0xFF0EA5E9)
    val Indigo = Color(0xFF6366F1)
    val Violet = Color(0xFF8B5CF6)
    val Purple = Color(0xFFA855F7)
    val Pink = Color(0xFFEC4899)
    val Red = Color(0xFFEF4444)
    val Orange = Color(0xFFF97316)
    val Amber = Color(0xFFF59E0B)
    val Slate = Color(0xFF64748B)
    val Stone = Color(0xFF78716C)
}

private val toneByIcon: Map<ImageVector, Color> by lazy {
    with(SettingsTones) {
        mapOf(
            TalkoraIcons.Lock to Blue,
            TalkoraIcons.Shield to Mint,
            TalkoraIcons.Bell to Red,
            TalkoraIcons.BellOff to Slate,
            TalkoraIcons.Trash to Red,
            TalkoraIcons.Phone to Green,
            TalkoraIcons.Video to Sky,
            TalkoraIcons.Clock to Amber,
            TalkoraIcons.PinOutline to Orange,
            TalkoraIcons.Edit to Violet,
            TalkoraIcons.SignOut to Red,
            TalkoraIcons.ChatBubble to Cyan,
            TalkoraIcons.Archive to Stone,
            TalkoraIcons.PersonCircle to Indigo,
            TalkoraIcons.PersonAdd to Indigo,
            TalkoraIcons.Friends to Indigo,
            TalkoraIcons.Check to Green,
            TalkoraIcons.Refresh to Teal,
            TalkoraIcons.Eye to Sky,
            TalkoraIcons.EyeOff to Slate,
            TalkoraIcons.DoubleCheck to Blue,
            TalkoraIcons.Block to Slate,
            TalkoraIcons.AlertCircle to Amber,
            TalkoraIcons.Download to Teal,
            TalkoraIcons.Image to Purple,
            TalkoraIcons.Palette to Purple,
            TalkoraIcons.Sticker to Pink,
            TalkoraIcons.Star to Amber,
            TalkoraIcons.Settings to Slate,
            TalkoraIcons.Plus to Indigo,
            TalkoraIcons.QrCode to Slate,
            TalkoraIcons.MusicNote to Pink,
            TalkoraIcons.Mic to Orange,
            TalkoraIcons.Camera to Stone,
            TalkoraIcons.Info to Sky,
            TalkoraIcons.Flag to Orange,
            TalkoraIcons.Speaker to Violet,
            TalkoraIcons.Folder to Blue,
            TalkoraIcons.Document to Blue,
        )
    }
}

/** Each icon keeps one colour everywhere, so Privacy is always green and Notifications always red. */
fun settingsTone(icon: ImageVector): Color = toneByIcon[icon] ?: run {
    val all = with(SettingsTones) { listOf(Blue, Mint, Cyan, Indigo, Violet, Pink, Orange, Teal) }
    all[(icon.name.hashCode() and 0x7fffffff) % all.size]
}
