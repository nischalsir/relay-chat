package com.talkora.ui.wallet

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class StarStickerSpec(
    val id: String,
    val label: String,
    val stars: Long,
    val emoji: String,
    val primary: Color,
    val secondary: Color,
)

/** The old animated Star stickers. Gifts (RelayGifts.kt) replaced them in 2.5.0; these stay so older chats still show them. */
object RelayStarSticker {
    private const val PREFIX = "[[RELAY_STAR_STICKER:"
    private const val SUFFIX = "]]"

    val all: List<StarStickerSpec> = listOf(
        StarStickerSpec("golden_star", "Golden Star", 10L, "⭐", Color(0xFFFFD54F), Color(0xFFF59E0B)),
        StarStickerSpec("lucky_star", "Lucky Star", 25L, "🍀", Color(0xFF34D399), Color(0xFFFBBF24)),
        StarStickerSpec("star_heart", "Star Heart", 50L, "💖", Color(0xFFEC4899), Color(0xFFFDE047)),
        StarStickerSpec("shooting_star", "Shooting Star", 100L, "🌠", Color(0xFFFDE047), Color(0xFFF97316)),
        StarStickerSpec("star_burst", "Star Burst", 150L, "💥", Color(0xFFF43F5E), Color(0xFFF59E0B)),
        StarStickerSpec("star_crown", "Star Crown", 250L, "👑", Color(0xFFFACC15), Color(0xFFD97706)),
        StarStickerSpec("galaxy_star", "Galaxy Star", 500L, "🌌", Color(0xFF6366F1), Color(0xFFEC4899)),
        StarStickerSpec("supernova", "Supernova", 1000L, "✨", Color(0xFFA855F7), Color(0xFF38BDF8)),
    )

    fun byId(id: String): StarStickerSpec? = all.firstOrNull { it.id == id }

    fun defaultGiftCatalog(): List<com.talkora.core.contracts.GiftItem> = all.map {
        com.talkora.core.contracts.GiftItem(
            id = it.id,
            name = it.label,
            emoji = it.emoji,
            stars = it.stars,
            accentHex = when (it.id) {
                "golden_star" -> "#F59E0B"
                "lucky_star" -> "#10B981"
                "star_heart" -> "#EC4899"
                "shooting_star" -> "#F97316"
                "star_burst" -> "#F43F5E"
                "star_crown" -> "#EAB308"
                "galaxy_star" -> "#6366F1"
                "supernova" -> "#A855F7"
                else -> "#F59E0B"
            },
        )
    }

    fun encode(id: String): String = "$PREFIX$id$SUFFIX"

    fun parse(raw: String): StarStickerSpec? {
        if (!raw.startsWith(PREFIX) || !raw.endsWith(SUFFIX)) return null
        val id = raw.removePrefix(PREFIX).removeSuffix(SUFFIX).trim()
        return all.firstOrNull { it.id == id }
    }

    fun previewSummary(raw: String): String? {
        val spec = parse(raw) ?: return null
        return "✨ ${spec.label} sticker"
    }
}

/**
 * One of Relay's animated Star stickers, drawn like a die-cut vinyl sticker: a white border with a soft shadow,
 * a faceted, glossy body lit from the top left, a shine that sweeps across it, and twinkling sparkles.
 * Used in the Stickers panel ("Stars"), the gift picker and full size in chat.
 */
@Composable
fun AnimatedStarSticker(
    spec: StarStickerSpec,
    size: Dp = 136.dp,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "starSticker_${spec.id}")
    val tilt by transition.animateFloat(
        initialValue = -5f, targetValue = 5f,
        animationSpec = infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "tilt",
    )
    val breathe by transition.animateFloat(
        initialValue = 0.96f, targetValue = 1.03f,
        animationSpec = infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breathe",
    )
    val shine by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2800, delayMillis = 700, easing = LinearEasing), RepeatMode.Restart), label = "shine",
    )
    val twinkle by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart), label = "twinkle",
    )
    val spin by transition.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(12000, easing = LinearEasing), RepeatMode.Restart), label = "spin",
    )

    Canvas(modifier = modifier.size(size)) {
        val s = this.size.minDimension
        val c = Offset(this.size.width / 2f, this.size.height / 2f)
        val light = lerp(spec.primary, Color.White, 0.22f)
        val dark = lerp(spec.secondary, Color.Black, 0.12f)
        val gold = Color(0xFFFFE07A) to Color(0xFFD97706)

        rotate(tilt, pivot = c) {
            scale(breathe, pivot = c) {
                when (spec.id) {
                    "star_heart" -> {
                        val heart = heartPath(Offset(c.x, c.y + s * 0.02f), s * 0.30f)
                        stickerBase(heart, s)
                        drawPath(heart, Brush.linearGradient(listOf(light, spec.primary, dark), start = Offset(c.x - s * 0.3f, c.y - s * 0.3f), end = Offset(c.x + s * 0.3f, c.y + s * 0.35f)))
                        gloss(heart, c, s, shine)
                        val small = Offset(c.x + s * 0.22f, c.y + s * 0.20f)
                        val star = starPath(small, s * 0.14f, s * 0.07f, 5)
                        stickerBase(star, s * 0.55f)
                        facetedStar(small, s * 0.14f, s * 0.07f, 5, gold.first, gold.second)
                    }

                    "shooting_star" -> {
                        val head = Offset(c.x + s * 0.12f, c.y - s * 0.10f)
                        val trails = listOf(-0.07f to 0.30f, 0f to 0.40f, 0.07f to 0.30f)
                        for ((offset, length) in trails) {
                            val from = Offset(head.x - s * length + s * offset, head.y + s * length + s * offset)
                            drawLine(Color.White, from, head, strokeWidth = s * 0.10f, cap = StrokeCap.Round)
                        }
                        for ((offset, length) in trails) {
                            val from = Offset(head.x - s * length + s * offset, head.y + s * length + s * offset)
                            drawLine(Brush.linearGradient(listOf(spec.secondary.copy(alpha = 0f), spec.secondary, light), start = from, end = head), from, head, strokeWidth = s * 0.045f, cap = StrokeCap.Round)
                        }
                        val star = starPath(head, s * 0.25f, s * 0.12f, 5)
                        stickerBase(star, s)
                        facetedStar(head, s * 0.25f, s * 0.12f, 5, light, dark)
                        gloss(star, head, s * 0.75f, shine)
                    }

                    "star_burst" -> {
                        val burst = starPath(c, s * 0.40f, s * 0.29f, 12, rot = -PI / 2 + spin * PI / 180.0 * 0.25)
                        stickerBase(burst, s)
                        facetedStar(c, s * 0.40f, s * 0.29f, 12, light, dark, rot = -PI / 2 + spin * PI / 180.0 * 0.25)
                        gloss(burst, c, s, shine)
                        facetedStar(c, s * 0.20f, s * 0.095f, 5, gold.first, gold.second)
                    }

                    "star_crown" -> {
                        val crown = crownPath(c, s)
                        stickerBase(crown, s)
                        drawPath(crown, Brush.verticalGradient(listOf(light, spec.primary, dark), startY = c.y - s * 0.22f, endY = c.y + s * 0.2f))
                        drawRect(
                            Brush.verticalGradient(listOf(dark, lerp(dark, Color.Black, 0.2f))),
                            topLeft = Offset(c.x - s * 0.27f, c.y + s * 0.10f), size = Size(s * 0.54f, s * 0.08f),
                        )
                        val gems = listOf(Color(0xFFEF4444), Color(0xFF10B981), Color(0xFF3B82F6))
                        gems.forEachIndexed { i, gem ->
                            val at = Offset(c.x + (i - 1) * s * 0.16f, c.y + s * 0.14f)
                            drawCircle(Color.White, s * 0.034f, at)
                            drawCircle(Brush.radialGradient(listOf(lerp(gem, Color.White, 0.5f), gem), center = at - Offset(s * 0.01f, s * 0.01f), radius = s * 0.03f), s * 0.026f, at)
                        }
                        gloss(crown, c, s, shine)
                        val tip = Offset(c.x, c.y - s * 0.28f)
                        val star = starPath(tip, s * 0.10f, s * 0.05f, 5)
                        stickerBase(star, s * 0.5f)
                        facetedStar(tip, s * 0.10f, s * 0.05f, 5, Color(0xFFFFF3C4), gold.second)
                    }

                    "galaxy_star" -> {
                        val orb = Path().apply { addOval(Rect(c, s * 0.27f)) }
                        rotate(-22f, pivot = c) {
                            drawArc(Color.White, 180f, 180f, false, Offset(c.x - s * 0.43f, c.y - s * 0.11f), Size(s * 0.86f, s * 0.22f), style = Stroke(s * 0.075f))
                            drawArc(lerp(spec.secondary, Color.White, 0.3f), 180f, 180f, false, Offset(c.x - s * 0.43f, c.y - s * 0.11f), Size(s * 0.86f, s * 0.22f), style = Stroke(s * 0.03f))
                        }
                        stickerBase(orb, s)
                        drawPath(orb, Brush.radialGradient(listOf(light, spec.primary, dark), center = Offset(c.x - s * 0.09f, c.y - s * 0.1f), radius = s * 0.36f))
                        for (i in 0 until 5) {
                            val a = i * 1.7 + 0.4
                            val r = s * (0.08f + 0.03f * i)
                            drawCircle(Color.White.copy(alpha = 0.35f + 0.4f * ((sin(twinkle * 2 * PI + i) + 1) / 2).toFloat()), s * 0.012f, Offset(c.x + (r * cos(a)).toFloat(), c.y + (r * sin(a)).toFloat()))
                        }
                        gloss(orb, c, s, shine)
                        rotate(-22f, pivot = c) {
                            drawArc(Color.White, 0f, 180f, false, Offset(c.x - s * 0.43f, c.y - s * 0.11f), Size(s * 0.86f, s * 0.22f), style = Stroke(s * 0.075f))
                            drawArc(lerp(spec.secondary, Color.White, 0.3f), 0f, 180f, false, Offset(c.x - s * 0.43f, c.y - s * 0.11f), Size(s * 0.86f, s * 0.22f), style = Stroke(s * 0.03f))
                        }
                        val small = Offset(c.x + s * 0.24f, c.y - s * 0.24f)
                        val star = starPath(small, s * 0.11f, s * 0.055f, 5)
                        stickerBase(star, s * 0.5f)
                        facetedStar(small, s * 0.11f, s * 0.055f, 5, gold.first, gold.second)
                    }

                    "supernova" -> {
                        val rot = -PI / 2 + spin * PI / 180.0 * 0.5
                        val nova = starPath(c, s * 0.40f, s * 0.17f, 8, rot)
                        stickerBase(nova, s)
                        facetedStar(c, s * 0.40f, s * 0.17f, 8, light, dark, rot, alt = lerp(spec.secondary, Color.White, 0.55f) to lerp(spec.secondary, Color.Black, 0.15f))
                        gloss(nova, c, s, shine)
                        drawCircle(Brush.radialGradient(listOf(Color.White, Color.White.copy(alpha = 0f)), center = c, radius = s * 0.13f), s * 0.13f, c)
                    }

                    "lucky_star" -> {
                        val star = starPath(c, s * 0.37f, s * 0.20f, 5)
                        stickerBase(star, s)
                        facetedStar(c, s * 0.37f, s * 0.20f, 5, light, dark)
                        gloss(star, c, s, shine)
                        // A little clover leaf on its point.
                        val leaf = Offset(c.x + s * 0.20f, c.y + s * 0.20f)
                        for (k in 0 until 4) {
                            val a = k * PI / 2 + PI / 4
                            drawCircle(Color.White, s * 0.062f, Offset(leaf.x + (s * 0.045f * cos(a)).toFloat(), leaf.y + (s * 0.045f * sin(a)).toFloat()))
                        }
                        for (k in 0 until 4) {
                            val a = k * PI / 2 + PI / 4
                            drawCircle(Color(0xFF22C55E), s * 0.04f, Offset(leaf.x + (s * 0.045f * cos(a)).toFloat(), leaf.y + (s * 0.045f * sin(a)).toFloat()))
                        }
                    }

                    else -> {
                        // Golden Star
                        val star = starPath(c, s * 0.38f, s * 0.18f, 5)
                        stickerBase(star, s)
                        facetedStar(c, s * 0.38f, s * 0.18f, 5, light, dark)
                        gloss(star, c, s, shine)
                    }
                }
            }
        }

        // Sparkles twinkle around the sticker, outside the tilt so they feel like light, not part of it.
        val spots = listOf(Offset(0.16f, 0.20f) to 0.07f, Offset(0.86f, 0.30f) to 0.055f, Offset(0.80f, 0.86f) to 0.06f, Offset(0.12f, 0.74f) to 0.045f)
        spots.forEachIndexed { i, (at, r) ->
            val wave = ((sin(twinkle * 2 * PI + i * 1.6) + 1) / 2).toFloat()
            drawFourPointSparkle(Offset(at.x * s, at.y * s), s * r * wave, (if (i % 2 == 0) Color.White else light).copy(alpha = 0.5f + 0.5f * wave))
        }
    }
}

private fun starPath(c: Offset, outer: Float, inner: Float, points: Int, rot: Double = -PI / 2): Path = Path().apply {
    for (i in 0 until points * 2) {
        val r = if (i % 2 == 0) outer else inner
        val a = rot + i * PI / points
        val x = c.x + (r * cos(a)).toFloat()
        val y = c.y + (r * sin(a)).toFloat()
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

private fun heartPath(center: Offset, r: Float): Path = Path().apply {
    val topY = center.y - r * 0.35f
    moveTo(center.x, center.y + r * 0.95f)
    cubicTo(center.x - r * 1.45f, center.y + r * 0.15f, center.x - r * 1.15f, topY - r * 0.85f, center.x, topY + r * 0.05f)
    cubicTo(center.x + r * 1.15f, topY - r * 0.85f, center.x + r * 1.45f, center.y + r * 0.15f, center.x, center.y + r * 0.95f)
    close()
}

private fun crownPath(c: Offset, s: Float): Path = Path().apply {
    val w = s * 0.62f
    val h = s * 0.40f
    val left = c.x - w / 2f
    val right = c.x + w / 2f
    val bottom = c.y + h * 0.45f
    val top = c.y - h * 0.55f
    moveTo(left + w * 0.06f, bottom)
    lineTo(left, top + h * 0.22f)
    lineTo(left + w * 0.28f, c.y - h * 0.02f)
    lineTo(c.x, top)
    lineTo(right - w * 0.28f, c.y - h * 0.02f)
    lineTo(right, top + h * 0.22f)
    lineTo(right - w * 0.06f, bottom)
    close()
}

/** The sticker's white die-cut edge, with a soft shadow under it. */
private fun DrawScope.stickerBase(shape: Path, s: Float) {
    val edge = s * 0.075f
    translate(top = s * 0.03f) {
        drawPath(shape, Color.Black.copy(alpha = 0.22f), style = Stroke(edge, join = StrokeJoin.Round))
    }
    drawPath(shape, Color.White, style = Stroke(edge, join = StrokeJoin.Round))
    drawPath(shape, Color.White)
}

/** Each point split into two facets, shaded by how much they face a light at the top left. */
private fun DrawScope.facetedStar(
    c: Offset, outer: Float, inner: Float, points: Int, light: Color, dark: Color,
    rot: Double = -PI / 2, alt: Pair<Color, Color>? = null,
) {
    val lightDir = -3 * PI / 4
    for (i in 0 until points) {
        val (hi, lo) = if (alt != null && i % 2 == 1) alt else light to dark
        val tipA = rot + i * 2 * PI / points
        val tip = Offset(c.x + (outer * cos(tipA)).toFloat(), c.y + (outer * sin(tipA)).toFloat())
        for (side in intArrayOf(-1, 1)) {
            val ia = tipA + side * PI / points
            val v = Offset(c.x + (inner * cos(ia)).toFloat(), c.y + (inner * sin(ia)).toFloat())
            val facing = ((cos(tipA + side * PI / (points * 2.0) - lightDir) + 1) / 2).toFloat()
            val bevel = if (side < 0) 0.14f else -0.14f
            val facet = Path().apply { moveTo(c.x, c.y); lineTo(tip.x, tip.y); lineTo(v.x, v.y); close() }
            drawPath(facet, lerp(lo, hi, (facing * 0.8f + 0.1f + bevel).coerceIn(0f, 1f)))
        }
    }
}

/** A soft sheen at the top left and a band of light that sweeps across. */
private fun DrawScope.gloss(shape: Path, c: Offset, s: Float, shine: Float) {
    clipPath(shape) {
        drawOval(Color.White.copy(alpha = 0.22f), topLeft = Offset(c.x - s * 0.30f, c.y - s * 0.36f), size = Size(s * 0.44f, s * 0.28f))
        val x = c.x - s * 0.9f + shine * s * 1.8f
        drawRect(
            Brush.linearGradient(
                listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0f)),
                start = Offset(x, c.y - s * 0.5f), end = Offset(x + s * 0.3f, c.y - s * 0.2f),
            ),
            topLeft = Offset(c.x - s, c.y - s), size = Size(s * 2, s * 2),
        )
    }
}

/**
 * Animated sparkling badge used inside GiftPickerSheet and GiftMessageBubble so every gift
 * glows with orbiting animated stars and buoyant motion.
 */
@Composable
fun AnimatedGiftArt(
    emoji: String,
    accent: Color,
    size: Dp = 74.dp,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "giftArt_$emoji")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(5800, easing = LinearEasing), RepeatMode.Restart),
        label = "giftSpin",
    )
    val pulse by transition.animateFloat(
        initialValue = 0.93f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(tween(1200), RepeatMode.Reverse),
        label = "giftPulse",
    )
    val twinkle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart),
        label = "giftTwinkle",
    )

    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(size)) {
            val s = this.size.minDimension
            val c = Offset(this.size.width / 2f, this.size.height / 2f)
            drawCircle(
                brush = Brush.radialGradient(listOf(accent.copy(alpha = 0.34f), accent.copy(alpha = 0.08f), Color.Transparent), center = c, radius = s * 0.49f),
                radius = s * 0.49f * pulse,
                center = c,
            )
            drawCircle(
                color = accent.copy(alpha = 0.25f),
                radius = s * 0.36f,
                center = c,
                style = Stroke(width = s * 0.025f),
            )
            drawOrbitSparkles(c, s * 0.42f, 4, spin, twinkle, Color(0xFFFFD54F), s * 0.075f)
        }
        Text(
            text = emoji,
            fontSize = (size.value * 0.46f).sp,
            modifier = Modifier.graphicsLayer {
                scaleX = pulse
                scaleY = pulse
            },
        )
    }
}


private fun DrawScope.drawFourPointSparkle(center: Offset, r: Float, color: Color) {
    if (r <= 0.5f) return
    val inner = r * 0.28f
    val path = Path().apply {
        moveTo(center.x, center.y - r)
        lineTo(center.x + inner, center.y - inner)
        lineTo(center.x + r, center.y)
        lineTo(center.x + inner, center.y + inner)
        lineTo(center.x, center.y + r)
        lineTo(center.x - inner, center.y + inner)
        lineTo(center.x - r, center.y)
        lineTo(center.x - inner, center.y - inner)
        close()
    }
    drawPath(path, color = color)
}

private fun DrawScope.drawOrbitSparkles(
    center: Offset,
    orbitR: Float,
    count: Int,
    spinDeg: Float,
    twinklePhase: Float,
    color: Color,
    maxR: Float,
) {
    for (i in 0 until count) {
        val a = (spinDeg * PI / 180.0) + i * (2.0 * PI / count)
        val pt = Offset(center.x + (orbitR * cos(a)).toFloat(), center.y + (orbitR * sin(a)).toFloat())
        val wave = 0.45f + 0.55f * ((sin((twinklePhase * 2.0 * PI) + i * 1.3) + 1.0) / 2.0).toFloat()
        drawFourPointSparkle(pt, maxR * wave, color.copy(alpha = (0.4f + 0.6f * wave).coerceIn(0f, 1f)))
    }
}

