package com.talkora.ui.profile

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.talkora.ui.relay.VerifiedMark
import com.talkora.ui.theme.TalkoraDisplayFamily
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * Collector cards: an original take on the classic collectible-card layout (name bar with an emblem, a framed
 * picture window, a strip under it, a "move" box and a footer with set and rarity), plus three holographic
 * cards that each have their own layout: Rainbow (the collector layout in rainbow foil), Gold (a full-art card
 * in a gold foil frame) and Aurora (a night sky with aurora ribbons). Same 330 x 512 grid as the other cards.
 *
 * The holographic look is built from layers that read as foil in a still image too (iridescent gradients,
 * fine line textures, sparkles and a fixed highlight); [animated] only slides the light across them.
 */

/** Places a child at grid position ([x], [y]) with size [w] x [h]. */
internal fun Modifier.place(u: CardUnits, x: Float, y: Float, w: Float, h: Float) =
    this.offset(u.d(x), u.d(y)).size(u.d(w), u.d(h))

/** How far the light has travelled across a holographic card, 0..1. Still cards sit where the foil looks best. */
@Composable
internal fun lightPhase(animated: Boolean): State<Float> {
    if (!animated) return remember { mutableFloatStateOf(0.34f) }
    return rememberInfiniteTransition(label = "holo").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(6000, easing = LinearEasing), RepeatMode.Restart),
        label = "light",
    )
}

internal val Prism = listOf(
    Color(0xFFFF6B8B), Color(0xFFFFB36B), Color(0xFFFFF27A), Color(0xFF7CFFB2),
    Color(0xFF6BE4FF), Color(0xFF8C8BFF), Color(0xFFE38BFF), Color(0xFFFF6B8B),
)

private val GoldFoil = listOf(
    Color(0xFF7A5A14), Color(0xFFE9C766), Color(0xFFFFF5C8), Color(0xFFC99A2E),
    Color(0xFF8A6418), Color(0xFFF2D47A), Color(0xFFA97C22),
)

private val AuroraHues = listOf(Color(0xFF22D3EE), Color(0xFF3B82F6), Color(0xFFA855F7), Color(0xFFF472B6), Color(0xFF22D3EE))

// ---- Shared foil layers -------------------------------------------------------------------------

/** Rainbow foil: a repeating iridescent wash, at an angle, sliding with the light. */
internal fun DrawScope.prismWash(phase: Float, alpha: Float) {
    val w = size.width
    val shift = phase * w * 1.4f
    drawRect(
        Brush.linearGradient(
            Prism.map { it.copy(alpha = alpha) },
            start = Offset(shift - w * 0.7f, 0f), end = Offset(shift + w * 0.3f, size.height * 0.75f),
            tileMode = TileMode.Mirror,
        ),
    )
}

/** A band of light crossing the card diagonally. */
internal fun DrawScope.lightBand(phase: Float, color: Color, alpha: Float, width: Float = 0.28f) {
    val w = size.width
    val x = -w * 0.6f + phase * w * 2.2f
    drawRect(
        Brush.linearGradient(
            listOf(color.copy(alpha = 0f), color.copy(alpha = alpha), color.copy(alpha = 0f)),
            start = Offset(x, 0f), end = Offset(x + w * width, w * width),
        ),
    )
}

/** Fine diagonal lines, the etched texture of foil. */
internal fun DrawScope.etch(color: Color, gap: Float, angleUp: Boolean = true) {
    val h = size.height
    var x = -h
    while (x < size.width) {
        if (angleUp) drawLine(color, Offset(x, h), Offset(x + h, 0f), strokeWidth = 1f)
        else drawLine(color, Offset(x, 0f), Offset(x + h, h), strokeWidth = 1f)
        x += gap
    }
}

private fun sparklePath(c: Offset, r: Float): Path = Path().apply {
    val i = r * 0.22f
    moveTo(c.x, c.y - r)
    quadraticTo(c.x + i, c.y - i, c.x + r, c.y)
    quadraticTo(c.x + i, c.y + i, c.x, c.y + r)
    quadraticTo(c.x - i, c.y + i, c.x - r, c.y)
    quadraticTo(c.x - i, c.y - i, c.x, c.y - r)
    close()
}

/** Sparkles at fixed spots, each twinkling with the light. */
internal fun DrawScope.sparkles(spots: List<Triple<Float, Float, Float>>, phase: Float, color: Color) {
    val k = size.width / 330f
    spots.forEachIndexed { i, (x, y, r) ->
        val wave = 0.55f + 0.45f * ((sin(phase * 2 * PI * 2 + i * 1.7) + 1) / 2).toFloat()
        drawPath(sparklePath(Offset(x * k, y * k), r * k * wave), color.copy(alpha = 0.55f + 0.4f * wave))
    }
}

// ---- Element emblems ----------------------------------------------------------------------------

internal enum class Element(val label: String) { FLAME("Ember"), DROP("Tide"), LEAF("Grove"), PRISM("Prism") }

private fun elementPath(element: Element, c: Offset, r: Float): Path = Path().apply {
    when (element) {
        Element.FLAME -> {
            moveTo(c.x, c.y - r)
            cubicTo(c.x + r * 0.9f, c.y - r * 0.2f, c.x + r * 0.85f, c.y + r * 0.95f, c.x, c.y + r)
            cubicTo(c.x - r * 0.85f, c.y + r * 0.95f, c.x - r * 0.8f, c.y + r * 0.1f, c.x - r * 0.25f, c.y - r * 0.3f)
            cubicTo(c.x - r * 0.15f, c.y + r * 0.1f, c.x + r * 0.05f, c.y + r * 0.1f, c.x, c.y - r)
        }
        Element.DROP -> {
            moveTo(c.x, c.y - r)
            cubicTo(c.x + r * 0.35f, c.y - r * 0.4f, c.x + r * 0.8f, c.y + r * 0.05f, c.x + r * 0.8f, c.y + r * 0.35f)
            cubicTo(c.x + r * 0.8f, c.y + r * 0.85f, c.x + r * 0.4f, c.y + r, c.x, c.y + r)
            cubicTo(c.x - r * 0.4f, c.y + r, c.x - r * 0.8f, c.y + r * 0.85f, c.x - r * 0.8f, c.y + r * 0.35f)
            cubicTo(c.x - r * 0.8f, c.y + r * 0.05f, c.x - r * 0.35f, c.y - r * 0.4f, c.x, c.y - r)
        }
        Element.LEAF -> {
            moveTo(c.x - r * 0.85f, c.y + r * 0.85f)
            cubicTo(c.x - r, c.y - r * 0.3f, c.x - r * 0.1f, c.y - r, c.x + r * 0.9f, c.y - r * 0.9f)
            cubicTo(c.x + r, c.y + r * 0.1f, c.x + r * 0.3f, c.y + r, c.x - r * 0.85f, c.y + r * 0.85f)
        }
        Element.PRISM -> {
            for (i in 0 until 8) {
                val a = -PI / 2 + i * PI / 4
                val rr = if (i % 2 == 0) r else r * 0.42f
                val x = c.x + (rr * cos(a)).toFloat()
                val y = c.y + (rr * sin(a)).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
        }
    }
    close()
}

/** The element in a round badge, like an energy symbol. */
@Composable
private fun Emblem(element: Element, fill: Color, size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val r = this.size.minDimension / 2
        val c = center
        drawCircle(Color.Black.copy(alpha = 0.18f), r, c + Offset(0f, r * 0.08f))
        drawCircle(Brush.radialGradient(listOf(Color.White, fill.copy(alpha = 0.0f).compositeOver(Color.White)), c, r), r, c)
        drawCircle(Brush.verticalGradient(listOf(fill.copy(alpha = 0.85f), fill)), r * 0.86f, c)
        drawPath(elementPath(element, c, r * 0.52f), Color.White)
        drawCircle(Color.White.copy(alpha = 0.35f), r * 0.86f, c, style = Stroke(r * 0.08f))
    }
}

private fun Color.compositeOver(background: Color): Color {
    val a = alpha + background.alpha * (1 - alpha)
    if (a == 0f) return Color.Transparent
    return Color(
        (red * alpha + background.red * background.alpha * (1 - alpha)) / a,
        (green * alpha + background.green * background.alpha * (1 - alpha)) / a,
        (blue * alpha + background.blue * background.alpha * (1 - alpha)) / a,
        a,
    )
}

// ---- Collector layout: Ember, Tide, Grove and Rainbow Holo --------------------------------------

@Immutable
internal data class CollectorStyle(
    val face: List<Color>,
    val border: List<Color>,
    val panel: Color,
    val ink: Color,
    val soft: Color,
    val accent: Color,
    val element: Element,
    val holo: Boolean,
    val rarity: String,
)

internal val EmberStyle = CollectorStyle(
    face = listOf(Color(0xFFFFC27A), Color(0xFFF77B3C), Color(0xFFD9412A)),
    border = listOf(Color(0xFFB8892C), Color(0xFFFFF1B0), Color(0xFFC79A35), Color(0xFFF5DE8A), Color(0xFF9C7322)),
    panel = Color(0xFFFFF7EC), ink = Color(0xFF2B1306), soft = Color(0xFF8A4419), accent = Color(0xFFE8502A),
    element = Element.FLAME, holo = false, rarity = "◆",
)

internal val TideStyle = CollectorStyle(
    face = listOf(Color(0xFF9EE2FF), Color(0xFF3F8CF0), Color(0xFF1B4FB8)),
    border = listOf(Color(0xFF8994A1), Color(0xFFF7FAFC), Color(0xFF9AA6B2), Color(0xFFE3E8EE), Color(0xFF6F7A86)),
    panel = Color(0xFFF1F8FF), ink = Color(0xFF0B1E3A), soft = Color(0xFF2E5C9A), accent = Color(0xFF1F6FE0),
    element = Element.DROP, holo = false, rarity = "◆",
)

internal val GroveStyle = CollectorStyle(
    face = listOf(Color(0xFFD2F59A), Color(0xFF6CC761), Color(0xFF2B8A48)),
    border = listOf(Color(0xFF9C6E34), Color(0xFFF3D9A4), Color(0xFFB0823F), Color(0xFFE6C487), Color(0xFF7E5426)),
    panel = Color(0xFFF5FFEC), ink = Color(0xFF10290F), soft = Color(0xFF3D7A35), accent = Color(0xFF2E9D4F),
    element = Element.LEAF, holo = false, rarity = "◆◆",
)

internal val RainbowStyle = CollectorStyle(
    face = listOf(Color(0xFFF3F6FB), Color(0xFFDCE3EE), Color(0xFFC9D3E2)),
    border = Prism,
    panel = Color.White.copy(alpha = 0.86f), ink = Color(0xFF151A24), soft = Color(0xFF4B5568), accent = Color(0xFF7C3AED),
    element = Element.PRISM, holo = true, rarity = "★ H",
)

@Composable
internal fun CollectorCard(face: CardFace, qr: ImageBitmap, u: CardUnits, style: CollectorStyle, animated: Boolean) {
    val light by lightPhase(animated && style.holo)
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(u.d(18)))) {
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / 330f
            // The border: metal, or rainbow foil.
            if (style.holo) {
                drawRect(Brush.linearGradient(listOf(Color(0xFFE6ECF5), Color(0xFFB9C4D6), Color(0xFFF7F9FC))))
                prismWash(light, 0.75f)
                etch(Color.White.copy(alpha = 0.18f), 4f * k)
            } else {
                drawRect(Brush.linearGradient(style.border, start = Offset.Zero, end = Offset(size.width, size.height * 0.6f), tileMode = TileMode.Mirror))
            }
            // The face.
            val inset = 9f * k
            val faceRect = RoundRect(inset, inset, size.width - inset, size.height - inset, CornerRadius(11f * k))
            val facePath = Path().apply { addRoundRect(faceRect) }
            clipPath(facePath) {
                drawRect(Brush.verticalGradient(style.face))
                if (style.holo) {
                    prismWash(light + 0.2f, 0.32f)
                    etch(Color.White.copy(alpha = 0.22f), 6f * k, angleUp = false)
                }
                // The element, faint and large, behind everything.
                for ((x, y, r) in listOf(Triple(270f, 300f, 70f), Triple(50f, 470f, 46f), Triple(300f, 470f, 28f))) {
                    drawPath(elementPath(style.element, Offset(x * k, y * k), r * k), Color.White.copy(alpha = 0.13f))
                }
            }
            if (style.holo) {
                sparkles(listOf(Triple(30f, 30f, 6f), Triple(305f, 262f, 5f), Triple(22f, 300f, 4f), Triple(312f, 486f, 6f)), light, Color.White)
                lightBand(light, Color.White, 0.42f)
            }
        }

        // Name bar.
        Row(Modifier.place(u, 20f, 15f, 290f, 32f), verticalAlignment = Alignment.CenterVertically) {
            FitLine(face.name, cardText(u.s(18f), style.ink, FontWeight.ExtraBold, TalkoraDisplayFamily), min = u.s(10f), modifier = Modifier.weight(1f, fill = false))
            if (face.verified) {
                Spacer(Modifier.width(u.d(5)))
                VerifiedMark(size = u.d(15))
            }
            Spacer(Modifier.weight(1f))
            BasicText(style.element.label.uppercase(), style = cardText(u.s(8f), style.soft, FontWeight.Bold))
            Spacer(Modifier.width(u.d(5)))
            Emblem(style.element, style.accent, u.d(24))
        }

        // Picture window in a metal frame.
        val window = RoundedCornerShape(u.d(4))
        Box(
            Modifier.place(u, 18f, 50f, 294f, 198f)
                .clip(window)
                .background(Brush.linearGradient(if (style.holo) Prism else style.border, tileMode = TileMode.Mirror))
                .padding(u.d(4)),
        ) {
            CardPhoto(face, u, Brush.linearGradient(listOf(style.accent, style.ink)), Modifier.fillMaxSize().clip(RoundedCornerShape(u.d(2))))
            if (style.holo) {
                Canvas(Modifier.fillMaxSize()) {
                    prismWash(light + 0.5f, 0.16f)
                    lightBand(light, Color.White, 0.3f, width = 0.22f)
                }
            }
            // A soft inner shadow, so the picture sits behind the frame.
            Box(Modifier.fillMaxSize().border(u.d(1.5f), Color.Black.copy(alpha = 0.25f), RoundedCornerShape(u.d(2))))
        }

        // Strip under the picture.
        Box(
            Modifier.place(u, 44f, 250f, 242f, 17f)
                .clip(RoundedCornerShape(u.d(3)))
                .background(Brush.horizontalGradient(if (style.holo) Prism.map { it.copy(alpha = 0.9f) } else style.border)),
            contentAlignment = Alignment.Center,
        ) {
            FitLine("@${face.username} · Relay member", cardText(u.s(8.5f), style.ink, FontWeight.SemiBold, italic = true), min = u.s(6f))
        }

        // The "move" box: how to connect, and the code.
        Row(
            Modifier.place(u, 18f, 276f, 294f, 150f)
                .clip(RoundedCornerShape(u.d(10)))
                .background(style.panel)
                .border(u.d(1), style.ink.copy(alpha = 0.12f), RoundedCornerShape(u.d(10)))
                .padding(u.d(12)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(u.d(3))) {
                    repeat(3) { Emblem(style.element, style.accent, u.d(14)) }
                }
                Spacer(Modifier.height(u.d(8)))
                BasicText("Scan to connect", style = cardText(u.s(15f), style.ink, FontWeight.ExtraBold, TalkoraDisplayFamily))
                Spacer(Modifier.height(u.d(5)))
                BasicText("Point a camera at the code to add me on Relay.", style = cardText(u.s(9.5f), style.soft))
                Spacer(Modifier.height(u.d(8)))
                FitLine(linkLabel(face.link), cardText(u.s(7.5f), style.soft.copy(alpha = 0.85f)), min = u.s(5f))
            }
            Spacer(Modifier.width(u.d(10)))
            Box(
                Modifier.size(u.d(118)).clip(RoundedCornerShape(u.d(8)))
                    .background(Color.White)
                    .border(u.d(1.5f), style.ink.copy(alpha = 0.2f), RoundedCornerShape(u.d(8)))
                    .padding(u.d(6)),
            ) { QrTile(qr, u.d(106)) }
        }

        // Footer: set, type and rarity.
        Column(Modifier.place(u, 20f, 434f, 290f, 64f)) {
            Box(Modifier.fillMaxWidth().height(u.d(1)).background(style.ink.copy(alpha = 0.18f)))
            Spacer(Modifier.height(u.d(6)))
            Row(Modifier.fillMaxWidth()) {
                FooterCell("SET", "Relay", style, u, Modifier.weight(1f))
                FooterCell("TYPE", style.element.label, style, u, Modifier.weight(1f))
                FooterCell("RARITY", if (style.holo) "Holo rare" else "Rare", style, u, Modifier.weight(1f))
            }
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RelayMark(u.d(11), style.ink.copy(alpha = 0.7f))
                Spacer(Modifier.width(u.d(4)))
                BasicText("RELAY COLLECTION", style = cardText(u.s(7f), style.ink.copy(alpha = 0.7f), FontWeight.Bold))
                Spacer(Modifier.weight(1f))
                BasicText(style.rarity, style = cardText(u.s(9f), style.ink.copy(alpha = 0.8f), FontWeight.Bold))
            }
        }
    }
}

@Composable
private fun FooterCell(label: String, value: String, style: CollectorStyle, u: CardUnits, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        BasicText(label, style = cardText(u.s(6.5f), style.ink.copy(alpha = 0.6f), FontWeight.Bold))
        BasicText(value, style = cardText(u.s(9f), style.ink, FontWeight.SemiBold))
    }
}

// ---- Gold Holo: full art in a gold foil frame ---------------------------------------------------

@Composable
internal fun GoldHoloCard(face: CardFace, qr: ImageBitmap, u: CardUnits, animated: Boolean) {
    val light by lightPhase(animated)
    val goldBrush = { phase: Float, w: Float -> Brush.linearGradient(GoldFoil, start = Offset(phase * w, 0f), end = Offset(phase * w + w * 0.55f, w * 0.55f), tileMode = TileMode.Mirror) }
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(u.d(18)))) {
        CardPhoto(face, u, Brush.linearGradient(listOf(Color(0xFF6B4F12), Color(0xFF1E1606))), Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / 330f
            // Shade top and bottom so the plate and the panel read on any photo, and warm it all a little.
            drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.5f), 0.2f to Color.Transparent, 0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.88f)))
            drawRect(Brush.linearGradient(listOf(Color(0x00FFD36B), Color(0x2EFFD36B), Color(0x00FFD36B)), start = Offset.Zero, end = Offset(size.width, size.height)))
            // Gold foil frame with a brushed texture.
            val frame = Path().apply {
                fillType = PathFillType.EvenOdd
                addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(18f * k)))
                addRoundRect(RoundRect(12f * k, 12f * k, size.width - 12f * k, size.height - 12f * k, CornerRadius(9f * k)))
            }
            drawPath(frame, goldBrush(light - 0.3f, size.width))
            clipPath(frame) {
                var y = 0f
                while (y < size.height) {
                    drawLine(Color.White.copy(alpha = 0.10f), Offset(0f, y), Offset(size.width, y), strokeWidth = 0.8f)
                    y += 2.5f * k
                }
                lightBand(light, Color(0xFFFFF7D6), 0.8f, width = 0.18f)
            }
            // Inner hairline and corner ornaments.
            drawRoundRect(Color(0xFFFFF1B8).copy(alpha = 0.85f), Offset(16f * k, 16f * k), Size(size.width - 32f * k, size.height - 32f * k), CornerRadius(7f * k), style = Stroke(1.1f * k))
            for ((cx, cy) in listOf(16f to 16f, 314f to 16f, 16f to 496f, 314f to 496f)) {
                val c = Offset(cx * k, cy * k)
                val d = Path().apply {
                    moveTo(c.x, c.y - 7f * k); lineTo(c.x + 7f * k, c.y); lineTo(c.x, c.y + 7f * k); lineTo(c.x - 7f * k, c.y); close()
                }
                drawPath(d, goldBrush(light, size.width))
                drawPath(d, Color(0xFF5A420E), style = Stroke(0.8f * k))
                drawCircle(Color(0xFFFFF5C8), 1.6f * k, c)
            }
            // Warm foil over the picture: a gold wash and a passing light.
            clipPath(Path().apply { addRoundRect(RoundRect(12f * k, 12f * k, size.width - 12f * k, size.height - 12f * k, CornerRadius(9f * k))) }) {
                drawRect(Brush.linearGradient(listOf(Color(0x00FFE08A), Color(0x22FFE08A), Color(0x00FFE08A)), start = Offset(light * size.width, 0f), end = Offset(light * size.width + size.width * 0.6f, size.height), tileMode = TileMode.Mirror))
                lightBand(light, Color(0xFFFFF1C2), 0.28f, width = 0.35f)
                etch(Color(0xFFFFE6A0).copy(alpha = 0.05f), 5f * k)
            }
            sparkles(
                listOf(Triple(44f, 70f, 6f), Triple(286f, 96f, 5f), Triple(262f, 340f, 4f), Triple(60f, 320f, 5f), Triple(300f, 40f, 4f)),
                light, Color(0xFFFFF3C4),
            )
        }

        // Name plate.
        Row(
            Modifier.place(u, 40f, 24f, 250f, 34f)
                .clip(RoundedCornerShape(u.d(6)))
                .background(Brush.linearGradient(listOf(Color(0xFFF7E3A1), Color(0xFFD6AE4F), Color(0xFFFFF2C4), Color(0xFFC0912F))))
                .border(u.d(1.2f), Color(0xFF6B4E10), RoundedCornerShape(u.d(6)))
                .padding(horizontal = u.d(10)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            FitLine(face.name, cardText(u.s(17f), Color(0xFF3B2A06), FontWeight.ExtraBold, TalkoraDisplayFamily), min = u.s(9f), modifier = Modifier.weight(1f, fill = false))
            if (face.verified) {
                Spacer(Modifier.width(u.d(5)))
                VerifiedMark(size = u.d(15))
            }
        }

        // Panel with the code.
        Row(
            Modifier.place(u, 22f, 364f, 286f, 124f)
                .clip(RoundedCornerShape(u.d(12)))
                .background(Color.Black.copy(alpha = 0.55f))
                .border(u.d(1.5f), Brush.linearGradient(GoldFoil), RoundedCornerShape(u.d(12)))
                .padding(u.d(12)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                BasicText("GOLD HOLO", style = cardText(u.s(7.5f), Color(0xFFE9C766), FontWeight.Bold))
                Spacer(Modifier.height(u.d(4)))
                FitLine("@${face.username}", cardText(u.s(16f), Color(0xFFFFF1C2), FontWeight.ExtraBold, TalkoraDisplayFamily), min = u.s(9f))
                Spacer(Modifier.height(u.d(4)))
                BasicText("Scan to add me on Relay", style = cardText(u.s(9.5f), Color.White.copy(alpha = 0.85f)))
                Spacer(Modifier.height(u.d(6)))
                FitLine(linkLabel(face.link), cardText(u.s(7.5f), Color.White.copy(alpha = 0.6f)), min = u.s(5f))
            }
            Spacer(Modifier.width(u.d(8)))
            Box(
                Modifier.size(u.d(100)).clip(RoundedCornerShape(u.d(10)))
                    .background(Brush.linearGradient(GoldFoil))
                    .padding(u.d(4))
                    .clip(RoundedCornerShape(u.d(7)))
                    .background(Color.White)
                    .padding(u.d(4)),
            ) { QrTile(qr, u.d(84)) }
        }

        Row(Modifier.place(u, 20f, 492f, 290f, 12f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            BasicText("◆  RELAY COLLECTION  ·  ★ GOLD  ◆", style = cardText(u.s(6.5f), Color(0xFF3B2A06), FontWeight.Bold))
        }
    }
}

// ---- Aurora Holo: a night sky with aurora ribbons -----------------------------------------------

@Composable
internal fun AuroraHoloCard(face: CardFace, qr: ImageBitmap, u: CardUnits, animated: Boolean) {
    val light by lightPhase(animated)
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(u.d(22)))) {
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / 330f
            drawRect(Brush.verticalGradient(listOf(Color(0xFF050817), Color(0xFF0C0B2A), Color(0xFF170A31))))
            // Stars.
            for (i in 0 until 46) {
                val x = ((i * 73) % 330).toFloat()
                val y = ((i * 131) % 512).toFloat()
                val tw = 0.4f + 0.6f * ((sin(light * 2 * PI * 3 + i) + 1) / 2).toFloat()
                drawCircle(Color.White.copy(alpha = 0.25f + 0.5f * tw), (0.6f + (i % 3) * 0.35f) * k, Offset(x * k, y * k))
            }
            // Aurora ribbons: soft layered bands that drift with the light.
            for (band in 0 until 3) {
                val baseY = (110f + band * 70f) * k
                val amp = (26f - band * 5f) * k
                val shift = light * 2 * PI + band * 1.3
                for (layer in 0 until 4) {
                    val thick = (34f - layer * 7f) * k
                    val path = Path().apply {
                        val steps = 24
                        for (s in 0..steps) {
                            val x = size.width * s / steps
                            val y = baseY + amp * sin(s / steps.toFloat() * 2 * PI * 1.2 + shift).toFloat()
                            if (s == 0) moveTo(x, y - thick) else lineTo(x, y - thick)
                        }
                        for (s in steps downTo 0) {
                            val x = size.width * s / steps
                            val y = baseY + amp * sin(s / steps.toFloat() * 2 * PI * 1.2 + shift).toFloat()
                            lineTo(x, y + thick * 0.4f)
                        }
                        close()
                    }
                    drawPath(path, Brush.horizontalGradient(AuroraHues.drop(band % 2).map { it.copy(alpha = 0.10f + layer * 0.05f) }))
                }
            }
            // Holographic grid over the sky.
            val step = 14f * k
            var gx = 0f
            while (gx < size.width) {
                drawLine(Color(0xFF9EE7FF).copy(alpha = 0.05f), Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 0.8f)
                gx += step
            }
            var gy = 0f
            while (gy < size.height) {
                drawLine(Color(0xFFE0A8FF).copy(alpha = 0.05f), Offset(0f, gy), Offset(size.width, gy), strokeWidth = 0.8f)
                gy += step
            }
            prismWash(light, 0.10f)
            lightBand(light, Color(0xFFBFF6FF), 0.22f)
            // Glowing edges.
            val edge = Brush.sweepGradient(AuroraHues, center)
            drawRoundRect(edge, cornerRadius = CornerRadius(22f * k), style = Stroke(7f * k), alpha = 0.35f)
            drawRoundRect(edge, topLeft = Offset(2f * k, 2f * k), size = Size(size.width - 4f * k, size.height - 4f * k), cornerRadius = CornerRadius(20f * k), style = Stroke(2.2f * k))
            // The glow ring behind the photo.
            val ring = Offset(165f * k, 148f * k)
            drawCircle(Brush.radialGradient(listOf(Color(0xFFA855F7).copy(alpha = 0.55f), Color.Transparent), ring, 112f * k), 112f * k, ring)
            drawCircle(Brush.sweepGradient(AuroraHues, ring), 80f * k, ring, style = Stroke(5f * k))
            drawCircle(Color.White.copy(alpha = 0.5f), 84f * k, ring, style = Stroke(0.8f * k))
            sparkles(listOf(Triple(250f, 74f, 6f), Triple(84f, 210f, 5f), Triple(276f, 236f, 4f), Triple(40f, 60f, 4f)), light, Color.White)
        }

        CardPhoto(face, u, Brush.linearGradient(listOf(Color(0xFF3B82F6), Color(0xFFA855F7))), Modifier.place(u, 90f, 73f, 150f, 150f).clip(CircleShape))

        Column(Modifier.place(u, 20f, 236f, 290f, 52f), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FitLine(face.name, cardText(u.s(20f), Color.White, FontWeight.ExtraBold, TalkoraDisplayFamily).copy(textAlign = TextAlign.Center), min = u.s(10f), modifier = Modifier.weight(1f, fill = false))
                if (face.verified) {
                    Spacer(Modifier.width(u.d(5)))
                    VerifiedMark(size = u.d(16))
                }
            }
            Spacer(Modifier.height(u.d(3)))
            BasicText("@${face.username}", style = cardText(u.s(11f), Color(0xFFA5F3FC), FontWeight.SemiBold))
        }
        Box(Modifier.place(u, 70f, 292f, 190f, 1.5f).background(Brush.horizontalGradient(listOf(Color.Transparent) + AuroraHues + listOf(Color.Transparent))))

        Row(
            Modifier.place(u, 26f, 306f, 278f, 168f)
                .clip(RoundedCornerShape(u.d(16)))
                .background(Color.White.copy(alpha = 0.08f))
                .border(u.d(1.2f), Brush.linearGradient(AuroraHues), RoundedCornerShape(u.d(16)))
                .padding(u.d(14)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(u.d(124)).clip(RoundedCornerShape(u.d(12))).background(Color.White).padding(u.d(6))) { QrTile(qr, u.d(112)) }
            Spacer(Modifier.width(u.d(12)))
            Column(Modifier.weight(1f)) {
                BasicText("SCAN", style = cardText(u.s(8f), Color(0xFF67E8F9), FontWeight.Bold))
                Spacer(Modifier.height(u.d(4)))
                BasicText("Connect with me on Relay", style = cardText(u.s(12f), Color.White, FontWeight.Bold))
                Spacer(Modifier.height(u.d(6)))
                FitLine(linkLabel(face.link), cardText(u.s(7f), Color.White.copy(alpha = 0.6f)), min = u.s(5f))
            }
        }

        Row(Modifier.place(u, 20f, 484f, 290f, 14f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            RelayMark(u.d(10), Color.White.copy(alpha = 0.6f))
            Spacer(Modifier.width(u.d(5)))
            BasicText("RELAY COLLECTION  ·  ★ AURORA", style = cardText(u.s(6.5f), Color.White.copy(alpha = 0.6f), FontWeight.Bold))
        }
    }
}
