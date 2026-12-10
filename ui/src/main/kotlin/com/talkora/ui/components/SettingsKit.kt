package com.talkora.ui.components

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.getValue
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

/** True on a [GroupedPage]: cards there turn white on the grey page, as in the kit's grouped lists. */
val LocalGroupedPage = compositionLocalOf { false }

/** The colour a page should paint behind its content: grey on a [GroupedPage], else the plain background. */
val pageBackground: Color
    @Composable get() = if (LocalGroupedPage.current) TalkoraTheme.colors.groupedBackground else TalkoraTheme.colors.background

/**
 * A grouped page: the kit's grey ground with white cards on it (settings, info pages). Wraps a whole screen;
 * every [SettingsSectionCard] inside picks the card colour.
 */
@Composable
fun GroupedPage(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalGroupedPage provides true) {
        Box(modifier.fillMaxSize().background(TalkoraTheme.colors.groupedBackground)) { content() }
    }
}

/** The kit's grouped-card corner. */
val GroupedCardShape = RoundedCornerShape(26.dp)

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
            shape = GroupedCardShape,
            color = if (LocalGroupedPage.current) colors.groupedCard else colors.surfaceSubtle,
            modifier = Modifier.fillMaxWidth(),
        ) {
            CompositionLocalProvider(LocalInCard provides true) {
                Column(content = content)
            }
        }
        if (footer != null) {
            Text(
                text = footer,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
            )
        }
    }
}

/** The heading over a group: the kit's sentence-case section title, in a quiet grey. */
@Composable
fun SettingsHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = TalkoraTheme.colors.textSecondary,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, bottom = 7.dp),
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
                .heightIn(min = 52.dp)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowIcon(icon, inCard, destructive, tone)
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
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
                .heightIn(min = 52.dp)
                .clickable(enabled = enabled) { onCheckedChange(!checked) }
                .semantics {
                    role = Role.Switch
                    stateDescription = if (checked) "On" else "Off"
                }
                .padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp)
                .alpha(if (enabled) 1f else 0.45f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowIcon(icon, inCard, destructive = false, tone = tone)
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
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
            IosSwitch(checked = checked, onCheckedChange = null, enabled = enabled)
        }
        if (showDivider) RowDivider(inCard)
    }
}

/**
 * The kit's switch: a 64×28 capsule with a 39×24 pill knob that slides across, green when on.
 * With [onCheckedChange] null the row around it takes the tap.
 */
@Composable
fun IosSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onColor: Color = TalkoraTheme.colors.toggleOn,
) {
    val colors = TalkoraTheme.colors
    val progress by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.75f, stiffness = 600f),
        label = "switch",
    )
    val off = if (colors.isDark) Color(0xFF787880).copy(alpha = 0.36f) else Color(0xFF787880).copy(alpha = 0.2f)
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .size(width = 64.dp, height = 28.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(lerp(off, onColor, progress))
            .then(
                if (onCheckedChange != null) Modifier
                    .clickable(enabled = enabled) { onCheckedChange(!checked) }
                    .semantics {
                        role = Role.Switch
                        stateDescription = if (checked) "On" else "Off"
                    }
                else Modifier,
            )
            .padding(2.dp),
    ) {
        Box(
            Modifier
                .offset(x = (21.dp) * progress)
                .size(width = 39.dp, height = 24.dp)
                .shadow(1.5.dp, androidx.compose.foundation.shape.CircleShape)
                .background(Color.White, androidx.compose.foundation.shape.CircleShape),
        )
    }
}

/**
 * The kit's action row ("Set Emoji Status", "Add Account"): an accent icon and an accent label, no chevron.
 * A short [value] can sit on the right.
 */
@Composable
fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    showDivider: Boolean = false,
    value: String? = null,
) {
    val colors = TalkoraTheme.colors
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(23.dp))
            }
            Spacer(Modifier.width(16.dp))
            Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.accent, modifier = Modifier.weight(1f))
            if (value != null) {
                Text(value, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, maxLines = 1)
            }
        }
        if (showDivider) RowDivider(inCard = true)
    }
}

/** In a card, a small coloured tile; elsewhere, a plain icon. */
/**
 * The kit's settings icon: a white glyph on a coloured iOS squircle, lit from the top with a fine highlight along its
 * upper edge. The glyph is drawn a little bolder than elsewhere so it reads at this size.
 */
@Composable
fun SettingsTile(icon: ImageVector, tone: Color, size: androidx.compose.ui.unit.Dp = 30.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(SquircleShape)
            .background(Brush.verticalGradient(listOf(lerp(tone, Color.White, 0.2f), tone, lerp(tone, Color.Black, 0.08f))))
            .border(0.6.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.32f), Color.Transparent)), SquircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = boldGlyph(icon), contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.6f))
    }
}

/** iOS's continuous-corner tile: a superellipse, smoother than a rounded square. */
val SquircleShape: androidx.compose.ui.graphics.Shape = androidx.compose.foundation.shape.GenericShape { size, _ ->
    val n = 4.2
    val a = size.width / 2f
    val b = size.height / 2f
    for (i in 0..96) {
        val t = 2 * Math.PI * i / 96
        val c = kotlin.math.cos(t); val s = kotlin.math.sin(t)
        val x = a + a * Math.signum(c) * Math.pow(kotlin.math.abs(c), 2 / n)
        val y = b + b * Math.signum(s) * Math.pow(kotlin.math.abs(s), 2 / n)
        if (i == 0) moveTo(x.toFloat(), y.toFloat()) else lineTo(x.toFloat(), y.toFloat())
    }
    close()
}

private val boldGlyphs = java.util.concurrent.ConcurrentHashMap<ImageVector, ImageVector>()

/** The same icon with its lines a third thicker: the thin icon set is drawn for 24dp, the tiles show it at 18dp. */
private fun boldGlyph(icon: ImageVector): ImageVector = boldGlyphs.getOrPut(icon) {
    fun copy(builder: ImageVector.Builder, group: androidx.compose.ui.graphics.vector.VectorGroup) {
        group.forEach { node ->
            when (node) {
                is androidx.compose.ui.graphics.vector.VectorPath -> builder.addPath(
                    pathData = node.pathData, pathFillType = node.pathFillType, name = node.name,
                    fill = node.fill, fillAlpha = node.fillAlpha, stroke = node.stroke, strokeAlpha = node.strokeAlpha,
                    strokeLineWidth = node.strokeLineWidth * 1.3f, strokeLineCap = node.strokeLineCap,
                    strokeLineJoin = node.strokeLineJoin, strokeLineMiter = node.strokeLineMiter,
                )
                is androidx.compose.ui.graphics.vector.VectorGroup -> {
                    builder.addGroup(
                        node.name, node.rotation, node.pivotX, node.pivotY, node.scaleX, node.scaleY,
                        node.translationX, node.translationY, node.clipPathData,
                    )
                    copy(builder, node)
                    builder.clearGroup()
                }
            }
        }
    }
    ImageVector.Builder(
        name = icon.name + "Bold", defaultWidth = icon.defaultWidth, defaultHeight = icon.defaultHeight,
        viewportWidth = icon.viewportWidth, viewportHeight = icon.viewportHeight,
    ).apply { copy(this, icon.root) }.build()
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
        color = if (TalkoraTheme.colors.isDark) TalkoraTheme.colors.surfaceBorder.copy(alpha = 0.8f) else TalkoraTheme.colors.surfaceBorder,
        thickness = 0.5.dp,
        modifier = Modifier.padding(start = if (inCard) 62.dp else 54.dp),
    )
}

/** The tile colours: iOS's system colours, as the kit's settings use them. They read on light and dark pages alike. */
object SettingsTones {
    val Blue = Color(0xFF0A84FF)
    val Green = Color(0xFF34C759)
    val Mint = Color(0xFF00C7BE)
    val Teal = Color(0xFF30B0C7)
    val Cyan = Color(0xFF32ADE6)
    val Sky = Color(0xFF1C9BF0)
    val Indigo = Color(0xFF5856D6)
    val Violet = Color(0xFF7D5CF0)
    val Purple = Color(0xFFAF52DE)
    val Pink = Color(0xFFFF2D55)
    val Red = Color(0xFFFF3B30)
    val Orange = Color(0xFFFF9500)
    val Amber = Color(0xFFFFB000)
    val Slate = Color(0xFF8E8E93)
    val Stone = Color(0xFFA2845E)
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
            TalkoraIcons.CloudUp to Sky,
            TalkoraIcons.Image to Purple,
            TalkoraIcons.Palette to Purple,
            TalkoraIcons.Sticker to Orange,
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

/** The kit's round tick: an empty ring, or a filled accent circle with a white tick that pops in. */
@androidx.compose.runtime.Composable
fun IosCheck(checked: Boolean, modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier) {
    val colors = com.talkora.ui.theme.TalkoraTheme.colors
    val shown by androidx.compose.animation.core.animateFloatAsState(
        if (checked) 1f else 0f,
        androidx.compose.animation.core.spring(dampingRatio = 0.6f, stiffness = 700f),
        label = "iosCheck",
    )
    androidx.compose.foundation.layout.Box(
        modifier
            .size(24.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .border(1.5.dp, if (checked) androidx.compose.ui.graphics.Color.Transparent else colors.textMuted, androidx.compose.foundation.shape.CircleShape),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        androidx.compose.foundation.layout.Box(
            androidx.compose.ui.Modifier
                .size(24.dp)
                .graphicsLayer { scaleX = shown; scaleY = shown; alpha = shown }
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(colors.accent),
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) {
            androidx.compose.material3.Icon(
                com.talkora.ui.icons.TalkoraIcons.Check, contentDescription = null,
                tint = colors.onAccent, modifier = androidx.compose.ui.Modifier.size(15.dp),
            )
        }
    }
}
