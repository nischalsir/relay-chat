package com.talkora.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.talkora.core.contracts.ChatLook
import java.io.File

/** My bubbles: one gradient down the whole screen, so each bubble takes its colour from where it is. */
@Immutable
data class ChatTheme(
    val id: String, val name: String, val from: Color, val to: Color, val text: Color = Color.White,
    /** Buttons and links in the chat; worked out from [from] when null. */
    val accent: Color? = null,
    /** How it looks in dark mode, when different. */
    val darkFrom: Color? = null, val darkTo: Color? = null, val darkText: Color = Color.White,
    val darkAccent: Color? = null,
    /** Unlocked by an active Relay Verified pass. */
    val verifiedOnly: Boolean = false,
) {
    fun resolve(isDark: Boolean): ChatTheme = if (isDark && darkFrom != null) {
        copy(
            from = darkFrom,
            to = darkTo ?: darkFrom,
            text = darkText,
            accent = darkAccent ?: accent,
        )
    } else {
        this
    }
}

object ChatThemes {
    private val ink = Color(0xFF14130F)

    val all = listOf(
        ChatTheme(
            "talkora", "Relay", Color(0xFFDCF6E8), Color(0xFFD3F1E3), ink, accent = Color(0xFF128F67),
            darkFrom = Color(0xFF14503C), darkTo = Color(0xFF124636), darkText = Color(0xFFF1F7F4),
            darkAccent = Color(0xFF2CC48E),
        ),
        ChatTheme("classic", "Classic blue", Color(0xFF0A6BD6), Color(0xFF0A55B8)),
        ChatTheme("lagoon", "Lagoon", Color(0xFF0F6E73), Color(0xFF15508A)),
        ChatTheme("forest", "Forest", Color(0xFF17643A), Color(0xFF0F5257)),
        ChatTheme("mint", "Mint", Color(0xFF9BE8C4), Color(0xFF8FD3F0), ink),
        ChatTheme("sky", "Sky", Color(0xFFBFE3FF), Color(0xFFA7D3FF), ink),
        ChatTheme("sage", "Sage", Color(0xFFD3EAD8), Color(0xFFBFDFC9), ink),
        ChatTheme("sand", "Sand", Color(0xFFF2E3C6), Color(0xFFE9D3A8), ink),
        ChatTheme("midnight", "Midnight", Color(0xFF2B3A55), Color(0xFF1E2433), verifiedOnly = true),
        ChatTheme("gold", "Gold", Color(0xFFFFD54F), Color(0xFFFFB300), ink, verifiedOnly = true),
        ChatTheme("ember", "Ember", Color(0xFFC2352B), Color(0xFF8E2A5B), verifiedOnly = true),
        ChatTheme("sunset", "Sunset", Color(0xFFC63D14), Color(0xFFAD1457), verifiedOnly = true),
        ChatTheme("plum", "Plum", Color(0xFF7A2E8E), Color(0xFF4B2E83), verifiedOnly = true),
        ChatTheme("rose", "Rose", Color(0xFFB8325F), Color(0xFF9A3B1F), verifiedOnly = true),
        ChatTheme("indigo", "Indigo", Color(0xFF4F46E5), Color(0xFF3730A3), verifiedOnly = true),
        ChatTheme("ocean", "Ocean", Color(0xFF1565C0), Color(0xFF283593), verifiedOnly = true),
        ChatTheme("berry", "Berry", Color(0xFFC2185B), Color(0xFF8E24AA), verifiedOnly = true),
        ChatTheme("grape", "Grape", Color(0xFF8E24AA), Color(0xFF5E35B1), verifiedOnly = true),
        ChatTheme("aqua", "Aqua", Color(0xFF00798A), Color(0xFF00695C), verifiedOnly = true),
        ChatTheme("coral", "Coral", Color(0xFFC6401A), Color(0xFFA5300F), verifiedOnly = true),
        ChatTheme("cocoa", "Cocoa", Color(0xFF6E4A33), Color(0xFF4A3B34), verifiedOnly = true),
        ChatTheme("slate", "Slate", Color(0xFF546E7A), Color(0xFF37474F), verifiedOnly = true),
        ChatTheme("marigold", "Marigold", Color(0xFFFFC53D), Color(0xFFFFA65C), ink, verifiedOnly = true),
        ChatTheme("peach", "Peach", Color(0xFFFFC2A8), Color(0xFFFFA9BF), ink, verifiedOnly = true),
        ChatTheme("lilac", "Lilac", Color(0xFFD5C7FF), Color(0xFFB9CCFF), ink, verifiedOnly = true),
        ChatTheme("rosewater", "Rosewater", Color(0xFFFFD6E0), Color(0xFFFFC1D3), ink, verifiedOnly = true),
        ChatTheme("teal", "Teal", Color(0xFF00796B), Color(0xFF00695C)),
        ChatTheme("charcoal", "Charcoal", Color(0xFF37474F), Color(0xFF263238)),
        ChatTheme("crimson", "Crimson", Color(0xFFD32F2F), Color(0xFFB71C1C)),
        ChatTheme("violet", "Violet", Color(0xFF7E57C2), Color(0xFF5E35B1)),
        ChatTheme("orange", "Orange", Color(0xFFC2410C), Color(0xFFB23A0A)),
        ChatTheme("pink", "Pink", Color(0xFFC2185B), Color(0xFFAD1457)),
        ChatTheme("lime", "Lime", Color(0xFFD4EE8A), Color(0xFFB9E06A), ink),
        ChatTheme("lemon", "Lemon", Color(0xFFFFF59D), Color(0xFFFFEB6B), ink),
        ChatTheme("aurora", "Aurora", Color(0xFF00796B), Color(0xFF6A45B0), verifiedOnly = true),
        ChatTheme("neon", "Neon", Color(0xFF00727D), Color(0xFF1E50D8), verifiedOnly = true),
        ChatTheme("candy", "Candy", Color(0xFFB0278A), Color(0xFF5A1FD1), verifiedOnly = true),
        ChatTheme("galaxy", "Galaxy", Color(0xFF41295A), Color(0xFF2F0743), verifiedOnly = true),
        ChatTheme("tropical", "Tropical", Color(0xFFFFD86B), Color(0xFFFF8A80), ink, verifiedOnly = true),
        ChatTheme("emerald", "Emerald", Color(0xFF0B6E64), Color(0xFF15803D), verifiedOnly = true),
        ChatTheme("royal", "Royal", Color(0xFF1F3B63), Color(0xFF141E30), verifiedOnly = true),
        ChatTheme("flamingo", "Flamingo", Color(0xFFFFB3C1), Color(0xFFFF9AAE), ink, verifiedOnly = true),
    )
    val default = all.first()

    /** Themes from downloaded packs, kept current at the app's root. */
    var downloaded by androidx.compose.runtime.mutableStateOf<List<ChatTheme>>(emptyList())

    /** A removed pack's theme falls back to the default. */
    fun of(id: String?): ChatTheme = all.firstOrNull { it.id == id } ?: downloaded.firstOrNull { it.id == id } ?: default
}

enum class BackdropPattern { NONE, DOTS, WAVES, DOODLES, STARS, GRID, HEARTS, BUBBLES, LEAVES, CONFETTI, ZIGZAG, CROSSES }

@Immutable
data class ChatBackdrop(
    val id: String, val name: String, val light: List<Color>, val dark: List<Color>,
    val pattern: BackdropPattern = BackdropPattern.NONE,
) {
    fun colors(isDark: Boolean) = if (isDark) dark else light
}

object ChatBackdrops {
    const val NONE = "none"
    /** What a chat shows until something else is chosen. */
    const val DEFAULT = "doodles"
    const val PHOTO = "photo:"

    val all = listOf(
        ChatBackdrop(NONE, "Plain", listOf(Color.Transparent, Color.Transparent), listOf(Color.Transparent, Color.Transparent)),
        ChatBackdrop("doodles", "Doodles", listOf(Color(0xFFF3EEE4), Color(0xFFEDE6D8)), listOf(Color(0xFF10151A), Color(0xFF0C1014)), BackdropPattern.DOODLES),
        ChatBackdrop("dots", "Dots", listOf(Color(0xFFEFF4F3), Color(0xFFE4EEEC)), listOf(Color(0xFF101817), Color(0xFF0D1413)), BackdropPattern.DOTS),
        ChatBackdrop("waves", "Waves", listOf(Color(0xFFE3EEF7), Color(0xFFD3E5F2)), listOf(Color(0xFF0D1722), Color(0xFF0A121B)), BackdropPattern.WAVES),
        ChatBackdrop("grid", "Grid", listOf(Color(0xFFF6F3F8), Color(0xFFEFEAF4)), listOf(Color(0xFF15121A), Color(0xFF100E14)), BackdropPattern.GRID),
        ChatBackdrop("dusk", "Dusk", listOf(Color(0xFFFFE3D3), Color(0xFFE5D3F2)), listOf(Color(0xFF2A1620), Color(0xFF141026))),
        ChatBackdrop("meadow", "Meadow", listOf(Color(0xFFE3F3DC), Color(0xFFD2EBE6)), listOf(Color(0xFF11201A), Color(0xFF0C1A1C))),
        ChatBackdrop("night", "Night sky", listOf(Color(0xFFDDE4F5), Color(0xFFCBD3EC)), listOf(Color(0xFF0B1030), Color(0xFF070A1C)), BackdropPattern.STARS),
        ChatBackdrop("hearts", "Hearts", listOf(Color(0xFFFCE8EE), Color(0xFFF7DCE6)), listOf(Color(0xFF22121A), Color(0xFF1A0E14)), BackdropPattern.HEARTS),
        ChatBackdrop("bubbles", "Bubbles", listOf(Color(0xFFE6F3FA), Color(0xFFDCEEF8)), listOf(Color(0xFF0E1820), Color(0xFF0A1218)), BackdropPattern.BUBBLES),
        ChatBackdrop("leaves", "Leaves", listOf(Color(0xFFEAF3E2), Color(0xFFDFEDD5)), listOf(Color(0xFF121A10), Color(0xFF0D140B)), BackdropPattern.LEAVES),
        ChatBackdrop("confetti", "Confetti", listOf(Color(0xFFFFF6E5), Color(0xFFFBEBD2)), listOf(Color(0xFF1E170C), Color(0xFF161008)), BackdropPattern.CONFETTI),
        ChatBackdrop("zigzag", "Zigzag", listOf(Color(0xFFF1EEF8), Color(0xFFE7E2F4)), listOf(Color(0xFF14111C), Color(0xFF0F0C16)), BackdropPattern.ZIGZAG),
        ChatBackdrop("crosses", "Crosses", listOf(Color(0xFFEEF1F4), Color(0xFFE4E8ED)), listOf(Color(0xFF111417), Color(0xFF0C0E11)), BackdropPattern.CROSSES),
        ChatBackdrop("ocean", "Ocean", listOf(Color(0xFFD7ECFF), Color(0xFFB8D8F5)), listOf(Color(0xFF0A1A2E), Color(0xFF06111F))),
        ChatBackdrop("sunset", "Sunset", listOf(Color(0xFFFFE0C7), Color(0xFFFFC2C7)), listOf(Color(0xFF2B1414), Color(0xFF1F0E18))),
        ChatBackdrop("lavender", "Lavender", listOf(Color(0xFFEDE4FF), Color(0xFFDCD0FF)), listOf(Color(0xFF1A1430), Color(0xFF120E22))),
        ChatBackdrop("sand", "Sand", listOf(Color(0xFFF5ECDC), Color(0xFFEBDDC4)), listOf(Color(0xFF1E1912), Color(0xFF16120C))),
        ChatBackdrop("seafoam", "Seafoam", listOf(Color(0xFFDDF7EE), Color(0xFFC8EEE2)), listOf(Color(0xFF0C1E19), Color(0xFF08150F))),
        ChatBackdrop("blush", "Blush", listOf(Color(0xFFFFE4EC), Color(0xFFFFD3E0)), listOf(Color(0xFF26131A), Color(0xFF1C0D13))),
        ChatBackdrop("graphite", "Graphite", listOf(Color(0xFFE6E8EB), Color(0xFFD5D9DE)), listOf(Color(0xFF15181C), Color(0xFF0E1013))),
        ChatBackdrop("solid_cream", "Cream", List(2) { Color(0xFFF7F1E3) }, List(2) { Color(0xFF1C1913) }),
        ChatBackdrop("solid_mist", "Mist", List(2) { Color(0xFFE8EEF3) }, List(2) { Color(0xFF12171C) }),
        ChatBackdrop("solid_mint", "Mint", List(2) { Color(0xFFE0F5EC) }, List(2) { Color(0xFF0E1A16) }),
        ChatBackdrop("solid_peach", "Peach", List(2) { Color(0xFFFFE8DA) }, List(2) { Color(0xFF22160F) }),
        ChatBackdrop("solid_lilac", "Lilac", List(2) { Color(0xFFEEE6FA) }, List(2) { Color(0xFF18131F) }),
        ChatBackdrop("solid_sky", "Sky", List(2) { Color(0xFFDDEFFF) }, List(2) { Color(0xFF0C1622) }),
        ChatBackdrop("solid_black", "Black", List(2) { Color(0xFF2A2D31) }, List(2) { Color(0xFF000000) }),
    )

    /** Wallpaper groups for the picker, in order. */
    fun categories(): List<Pair<String, List<ChatBackdrop>>> = listOf(
        "Patterns" to all.filter { it.pattern != BackdropPattern.NONE },
        "Gradients" to all.filter { it.pattern == BackdropPattern.NONE && it.id != NONE && !it.id.startsWith("solid_") },
        "Solid colours" to all.filter { it.id.startsWith("solid_") },
    )

    fun of(id: String): ChatBackdrop = all.firstOrNull { it.id == id } ?: all.first()
}

fun contrast(a: Color, b: Color): Float {
    val x = a.luminance() + 0.05f
    val y = b.luminance() + 0.05f
    return maxOf(x, y) / minOf(x, y)
}

/** The theme's own colour, moved only as far as needed to be read on [background]. */
internal fun readable(color: Color, background: Color): Color {
    val towards = if (background.luminance() > 0.4f) Color.Black else Color.White
    var step = 0f
    while (step < 1f) {
        val shade = lerp(color, towards, step)
        if (contrast(shade, background) >= 4.5f) return shade
        step += 0.05f
    }
    return towards
}

val LocalChatTheme = compositionLocalOf { ChatThemes.default }

/** Whether something other than the plain background is behind the messages. */
val LocalHasBackdrop = staticCompositionLocalOf { false }

/** Colours a chat. Everything inside that uses the accent follows its theme. */
@Composable
fun ChatTheming(look: ChatLook?, content: @Composable () -> Unit) {
    val base = TalkoraTheme.colors
    val chosen = ChatThemes.of(look?.theme)
    val wanted = chosen.resolve(base.isDark)
    // A new theme washes in instead of blinking.
    val from by animateColorAsState(wanted.from, tween(420), label = "bubbleFrom")
    val to by animateColorAsState(wanted.to, tween(420), label = "bubbleTo")
    val backdrop = (look?.background ?: ChatBackdrops.DEFAULT) != ChatBackdrops.NONE
    // A chosen theme colours the whole chat a little: the top bar, the message bar, the other person's bubbles,
    // date chips and cards take a hint of it, so a red festival theme never sits beside plain grey. The default theme keeps neutral greys.
    val themed = chosen.id != ChatThemes.default.id
    val hue = lerp(wanted.from, wanted.to, 0.5f)
    fun tint(c: Color, dark: Float, light: Float) = if (!themed) c else lerp(c, hue, if (base.isDark) dark else light)
    // Solid on a picture, so words never compete with it.
    val incoming = tint(if (!backdrop) base.bubbleIncoming else if (base.isDark) Color(0xFF20242C) else Color.White, 0.2f, 0.07f)
    // Links sit inside the other person's bubbles, so they must read on those.
    val accent = remember(wanted, base, incoming) { readable(wanted.accent ?: wanted.from, incoming) }
    val onAccent = if (contrast(Color.White, accent) >= contrast(Color.Black, accent)) Color.White else Color.Black
    val colors = base.copy(
        accent = accent,
        accentSoft = accent.copy(alpha = if (base.isDark) 0.18f else 0.12f),
        onAccent = onAccent,
        bubbleOutgoing = wanted.from,
        bubbleOutgoingText = wanted.text,
        bubbleOutgoingMeta = wanted.text.copy(alpha = 0.62f),
        bubbleIncoming = incoming,
        // The chat's top bar and message bar sit on this, so they take the theme's shade too.
        background = tint(base.background, 0.14f, 0.05f),
        surfaceElevated = tint(base.surfaceElevated, 0.16f, 0.05f),
        surfaceSubtle = tint(base.surfaceSubtle, 0.16f, 0.06f),
        groupedBackground = tint(base.groupedBackground, 0.14f, 0.06f),
        groupedCard = tint(base.groupedCard, 0.16f, 0.05f),
        glass = tint(base.glass, 0.16f, 0.05f),
    )
    CompositionLocalProvider(
        LocalTalkoraColors provides colors,
        LocalChatTheme provides wanted.copy(from = from, to = to),
        LocalHasBackdrop provides backdrop,
        content = content,
    )
}

/** Paints a bubble with the part of the screen-high gradient it stands in. */
fun Modifier.chatBubble(theme: ChatTheme, shape: Shape): Modifier = composed {
    var top by remember { mutableFloatStateOf(0f) }
    // On a picture, a faint edge keeps a bubble apart from a wallpaper of the same colour.
    val edge = if (!LocalHasBackdrop.current) Color.Transparent
        else if (TalkoraTheme.colors.isDark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.08f)
    val height = LocalWindowInfo.current.containerSize.height.toFloat().coerceAtLeast(1f)
    // Drawn as a shape rather than clipped to it: clipping leaves rough corners.
    onGloballyPositioned { top = it.positionInWindow().y }
        .drawBehind {
            drawOutline(
                shape.createOutline(size, layoutDirection, this),
                Brush.verticalGradient(listOf(theme.to, theme.from), startY = -top, endY = height - top),
            )
            if (edge != Color.Transparent) {
                drawOutline(shape.createOutline(size, layoutDirection, this), edge, style = Stroke(width = 1.dp.toPx()))
            }
        }
}

/** Small text on a busy background gets a soft plate. */
@Composable
fun Modifier.onBackdrop(): Modifier =
    if (!LocalHasBackdrop.current) this
    else clip(CircleShape).background(TalkoraTheme.colors.surfaceElevated.copy(alpha = 0.88f)).padding(horizontal = 9.dp, vertical = 3.dp)

@Composable
fun ChatBackdropView(background: String, modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    if (background.startsWith(ChatBackdrops.PHOTO)) {
        Box(modifier) {
            AsyncImage(
                model = File(background.removePrefix(ChatBackdrops.PHOTO)),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (colors.isDark) 0.38f else 0.08f)))
        }
        return
    }
    val backdrop = ChatBackdrops.of(background)
    if (backdrop.id == ChatBackdrops.NONE) return
    val shades = backdrop.colors(colors.isDark)
    val line = (if (colors.isDark) Color.White else Color.Black).copy(alpha = if (colors.isDark) 0.055f else 0.06f)
    Box(
        modifier.clipToBounds().drawWithCache {
            val fill = Brush.verticalGradient(shades)
            onDrawBehind {
                drawRect(fill)
                drawPattern(backdrop.pattern, line)
            }
        },
    )
}

private fun DrawScope.drawPattern(pattern: BackdropPattern, color: Color) {
    val unit = 1.dp.toPx()
    when (pattern) {
        BackdropPattern.NONE -> Unit
        BackdropPattern.DOTS -> cells(26 * unit) { x, y, _ -> drawCircle(color, 2.1f * unit, Offset(x, y)) }
        BackdropPattern.GRID -> {
            val step = 34 * unit
            var x = 0f
            while (x < size.width) { drawLine(color, Offset(x, 0f), Offset(x, size.height), unit); x += step }
            var y = 0f
            while (y < size.height) { drawLine(color, Offset(0f, y), Offset(size.width, y), unit); y += step }
        }
        BackdropPattern.WAVES -> {
            val step = 46 * unit
            val length = 60 * unit
            var y = step / 2
            var shift = 0f
            while (y < size.height + step) {
                val path = Path().apply {
                    moveTo(-length + shift, y)
                    var x = -length + shift
                    while (x < size.width + length) {
                        quadraticTo(x + length / 4, y - 14 * unit, x + length / 2, y)
                        quadraticTo(x + length * 3 / 4, y + 14 * unit, x + length, y)
                        x += length
                    }
                }
                drawPath(path, color, style = Stroke(1.8f * unit))
                shift = if (shift == 0f) length / 2 else 0f
                y += step
            }
        }
        BackdropPattern.STARS -> cells(54 * unit) { x, y, n ->
            val dx = ((n * 37) % 41 - 20) * unit
            val dy = ((n * 53) % 43 - 21) * unit
            drawCircle(color.copy(alpha = color.alpha * (3 + n % 5)), (0.7f + (n % 4) * 0.4f) * unit, Offset(x + dx, y + dy))
        }
        BackdropPattern.HEARTS -> cells(48 * unit) { x, y, n ->
            val r = (6 + n % 4) * unit
            rotate(((n * 31) % 40 - 20).toFloat(), Offset(x, y)) {
                val path = Path().apply {
                    moveTo(x, y + r)
                    cubicTo(x - r * 1.8f, y - r * 0.2f, x - r * 0.8f, y - r * 1.4f, x, y - r * 0.4f)
                    cubicTo(x + r * 0.8f, y - r * 1.4f, x + r * 1.8f, y - r * 0.2f, x, y + r)
                }
                drawPath(path, color.copy(alpha = color.alpha * 1.4f))
            }
        }
        BackdropPattern.BUBBLES -> cells(44 * unit) { x, y, n ->
            val r = (3 + (n * 7) % 11) * unit
            drawCircle(color.copy(alpha = color.alpha * 1.3f), r, Offset(x + ((n * 13) % 17 - 8) * unit, y), style = Stroke(1.5f * unit))
        }
        BackdropPattern.LEAVES -> cells(56 * unit) { x, y, n ->
            val r = 12 * unit
            rotate(((n * 53) % 120 - 60).toFloat(), Offset(x, y)) {
                val path = Path().apply {
                    moveTo(x, y - r)
                    quadraticTo(x + r * 0.9f, y, x, y + r)
                    quadraticTo(x - r * 0.9f, y, x, y - r)
                }
                drawPath(path, color, style = Stroke(1.6f * unit))
                drawLine(color, Offset(x, y - r * 0.8f), Offset(x, y + r * 1.3f), 1.2f * unit)
            }
        }
        BackdropPattern.CONFETTI -> cells(34 * unit) { x, y, n ->
            rotate(((n * 67) % 180).toFloat(), Offset(x, y)) {
                if (n % 3 == 0) drawCircle(color.copy(alpha = color.alpha * 1.6f), 2.4f * unit, Offset(x, y))
                else drawRoundRect(color.copy(alpha = color.alpha * 1.6f), Offset(x - 5 * unit, y - 1.5f * unit), Size(10 * unit, 3 * unit), CornerRadius(1.5f * unit))
            }
        }
        BackdropPattern.ZIGZAG -> {
            val step = 30 * unit
            val half = 9 * unit
            var y = step / 2
            while (y < size.height + step) {
                val path = Path().apply {
                    moveTo(0f, y)
                    var x = 0f
                    var up = true
                    while (x < size.width + half) {
                        x += half
                        lineTo(x, if (up) y - half / 1.5f else y)
                        up = !up
                    }
                }
                drawPath(path, color, style = Stroke(1.5f * unit))
                y += step
            }
        }
        BackdropPattern.CROSSES -> cells(30 * unit) { x, y, _ ->
            val r = 4 * unit
            drawLine(color, Offset(x - r, y), Offset(x + r, y), 1.6f * unit)
            drawLine(color, Offset(x, y - r), Offset(x, y + r), 1.6f * unit)
        }
        BackdropPattern.DOODLES -> cells(66 * unit) { x, y, n ->
            val stroke = Stroke(1.7f * unit)
            val r = 11 * unit
            rotate(((n * 47) % 60 - 30).toFloat(), Offset(x, y)) {
                when (n % 6) {
                    0 -> { // a speech bubble
                        drawRoundRect(color, Offset(x - r, y - r * 0.8f), Size(r * 2, r * 1.4f), CornerRadius(r * 0.6f), stroke)
                        drawLine(color, Offset(x - r * 0.4f, y + r * 0.6f), Offset(x - r * 0.7f, y + r * 1.1f), 1.7f * unit)
                    }
                    1 -> { // a heart
                        val path = Path().apply {
                            moveTo(x, y + r)
                            cubicTo(x - r * 1.8f, y - r * 0.2f, x - r * 0.8f, y - r * 1.4f, x, y - r * 0.4f)
                            cubicTo(x + r * 0.8f, y - r * 1.4f, x + r * 1.8f, y - r * 0.2f, x, y + r)
                        }
                        drawPath(path, color, style = stroke)
                    }
                    2 -> drawCircle(color, r * 0.75f, Offset(x, y), style = stroke)
                    3 -> { // a star
                        val path = Path().apply {
                            for (i in 0 until 10) {
                                val angle = Math.toRadians((i * 36 - 90).toDouble())
                                val radius = if (i % 2 == 0) r else r * 0.45f
                                val px = x + (radius * kotlin.math.cos(angle)).toFloat()
                                val py = y + (radius * kotlin.math.sin(angle)).toFloat()
                                if (i == 0) moveTo(px, py) else lineTo(px, py)
                            }
                            close()
                        }
                        drawPath(path, color, style = stroke)
                    }
                    4 -> { // a smile
                        drawArc(color, 20f, 140f, false, Offset(x - r * 0.8f, y - r * 0.8f), Size(r * 1.6f, r * 1.6f), style = stroke)
                        drawCircle(color, 1.6f * unit, Offset(x - r * 0.4f, y - r * 0.3f))
                        drawCircle(color, 1.6f * unit, Offset(x + r * 0.4f, y - r * 0.3f))
                    }
                    else -> { // a spark
                        drawLine(color, Offset(x - r * 0.8f, y), Offset(x + r * 0.8f, y), 1.7f * unit)
                        drawLine(color, Offset(x, y - r * 0.8f), Offset(x, y + r * 0.8f), 1.7f * unit)
                    }
                }
            }
        }
    }
}

/** A staggered grid. [n] differs from cell to cell and never changes between frames. */
private inline fun DrawScope.cells(step: Float, draw: (x: Float, y: Float, n: Int) -> Unit) {
    var row = 0
    var y = step / 2
    while (y < size.height + step / 2) {
        var x = if (row % 2 == 0) step / 2 else 0f
        var column = 0
        while (x < size.width + step / 2) {
            draw(x, y, row * 31 + column * 17)
            x += step
            column++
        }
        y += step
        row++
    }
}
