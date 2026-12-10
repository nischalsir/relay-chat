package com.talkora.ui.wallet

import androidx.compose.animation.core.LinearEasing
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

/** Curated collection of 60fps animated Star Gift stickers sendable in chat via the Stickers → Stars tab. */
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
 * Renders one of Relay's multiple 60fps animated Star stickers on a Jetpack Compose Canvas.
 * Used both in the Stickers panel ("Stars") and full-size inside chat message bubbles.
 */
@Composable
fun AnimatedStarSticker(
    spec: StarStickerSpec,
    size: Dp = 136.dp,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "starSticker_${spec.id}")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(6500, easing = LinearEasing), RepeatMode.Restart),
        label = "spin",
    )
    val pulse by transition.animateFloat(
        initialValue = 0.90f,
        targetValue = 1.09f,
        animationSpec = infiniteRepeatable(tween(1150), RepeatMode.Reverse),
        label = "pulse",
    )
    val twinkle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart),
        label = "twinkle",
    )
    val bob by transition.animateFloat(
        initialValue = -0.05f,
        targetValue = 0.05f,
        animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse),
        label = "bob",
    )

    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(size)) {
            val s = this.size.minDimension
            val c = Offset(this.size.width / 2f, this.size.height / 2f)

            // Soft atmospheric halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(spec.primary.copy(alpha = 0.34f), spec.secondary.copy(alpha = 0.12f), Color.Transparent),
                    center = c,
                    radius = s * 0.49f * pulse,
                ),
                radius = s * 0.49f * pulse,
                center = c,
            )

            when (spec.id) {
                "golden_star" -> {
                    // Rotating golden sunburst rays + bold 5-point star + 6 orbiting sparkles
                    rotate(spin * 0.5f, pivot = c) {
                        for (i in 0 until 8) {
                            val angle = i * (PI / 4.0)
                            val start = Offset(c.x + (s * 0.28f * cos(angle)).toFloat(), c.y + (s * 0.28f * sin(angle)).toFloat())
                            val end = Offset(c.x + (s * 0.45f * cos(angle)).toFloat(), c.y + (s * 0.45f * sin(angle)).toFloat())
                            drawLine(spec.primary.copy(alpha = 0.55f), start, end, strokeWidth = s * 0.025f, cap = StrokeCap.Round)
                        }
                    }
                    val starCenter = Offset(c.x, c.y + s * bob)
                    drawStar(starCenter, s * 0.30f * pulse, s * 0.145f * pulse, 5, Brush.linearGradient(listOf(Color(0xFFFFF59D), spec.primary, spec.secondary)))
                    drawStar(starCenter, s * 0.17f * pulse, s * 0.085f * pulse, 5, Brush.radialGradient(listOf(Color.White.copy(alpha = 0.85f), spec.primary.copy(alpha = 0.2f))))
                    drawOrbitSparkles(c, s * 0.40f, 6, spin, twinkle, Color(0xFFFFF9C4), s * 0.055f)
                }

                "shooting_star" -> {
                    // Sweeping comet tail + animated moving star head + trailing stardust
                    val progress = twinkle
                    val arcX = s * (0.20f + 0.56f * progress)
                    val arcY = s * (0.74f - 0.50f * progress - 0.10f * sin(progress * PI).toFloat())
                    val head = Offset(arcX, arcY)
                    val tailStart = Offset((arcX - s * 0.36f).coerceAtLeast(s * 0.08f), (arcY + s * 0.28f).coerceAtMost(s * 0.90f))
                    drawLine(
                        brush = Brush.linearGradient(listOf(Color.Transparent, spec.secondary.copy(alpha = 0.7f), Color(0xFFFFF9C4)), start = tailStart, end = head),
                        start = tailStart,
                        end = head,
                        strokeWidth = s * 0.095f,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        brush = Brush.linearGradient(listOf(Color.Transparent, Color.White), start = tailStart, end = head),
                        start = Offset((tailStart.x + head.x) / 2f, (tailStart.y + head.y) / 2f),
                        end = head,
                        strokeWidth = s * 0.035f,
                        cap = StrokeCap.Round,
                    )
                    rotate(spin * 2f, pivot = head) {
                        drawStar(head, s * 0.18f * pulse, s * 0.085f * pulse, 5, Brush.linearGradient(listOf(Color.White, spec.primary, spec.secondary)))
                    }
                    // Static background twinkles
                    drawFourPointSparkle(Offset(s * 0.24f, s * 0.28f), s * 0.06f * (0.6f + 0.5f * sin(twinkle * 2f * PI).toFloat().coerceAtLeast(0f)), Color.White)
                    drawFourPointSparkle(Offset(s * 0.78f, s * 0.68f), s * 0.055f * (0.6f + 0.5f * cos(twinkle * 2f * PI).toFloat().coerceAtLeast(0f)), spec.primary)
                }

                "star_burst" -> {
                    // Expanding shimmer ring + bursting mini stars
                    val ringR = s * (0.14f + 0.33f * twinkle)
                    drawCircle(
                        color = spec.primary.copy(alpha = (1f - twinkle) * 0.75f),
                        radius = ringR,
                        center = c,
                        style = Stroke(width = s * 0.03f),
                    )
                    for (i in 0 until 7) {
                        val a = (i * 2.0 * PI / 7.0) + (spin * PI / 180.0) * 0.35
                        val r = s * (0.16f + 0.24f * twinkle)
                        val pt = Offset(c.x + (r * cos(a)).toFloat(), c.y + (r * sin(a)).toFloat())
                        val mini = s * (0.085f * (1f - 0.35f * twinkle))
                        val col = if (i % 2 == 0) spec.primary else spec.secondary
                        drawStar(pt, mini, mini * 0.45f, 5, Brush.radialGradient(listOf(Color.White, col)))
                    }
                    drawStar(c, s * 0.20f * pulse, s * 0.095f * pulse, 5, Brush.linearGradient(listOf(Color(0xFFFFF59D), spec.secondary, spec.primary)))
                }

                "supernova" -> {
                    // Spinning 8-point prismatic star + dual orbital rings
                    rotate(spin, pivot = c) {
                        drawStar(c, s * 0.34f * pulse, s * 0.12f * pulse, 8, Brush.sweepGradient(listOf(spec.primary, spec.secondary, Color(0xFFFDE047), spec.primary), center = c))
                    }
                    rotate(-spin * 1.4f, pivot = c) {
                        drawStar(c, s * 0.22f, s * 0.09f, 5, Brush.radialGradient(listOf(Color.White, Color(0xFFFFF59D), spec.primary)))
                    }
                    drawCircle(spec.secondary.copy(alpha = 0.45f), s * 0.39f, c, style = Stroke(width = s * 0.02f))
                    drawOrbitSparkles(c, s * 0.41f, 5, -spin, twinkle, Color.White, s * 0.05f)
                }

                "lucky_star" -> {
                    // Playful emerald-gold bobbing star with bright 4-point glints
                    val sc = Offset(c.x, c.y + s * bob * 1.4f)
                    rotate(sin(twinkle * 2f * PI).toFloat() * 14f, pivot = sc) {
                        drawStar(sc, s * 0.31f * pulse, s * 0.17f * pulse, 5, Brush.linearGradient(listOf(Color(0xFFA7F3D0), spec.primary, spec.secondary)))
                        drawStar(sc, s * 0.16f * pulse, s * 0.09f * pulse, 5, Brush.radialGradient(listOf(Color.White.copy(alpha = 0.9f), Color.Transparent)))
                    }
                    drawOrbitSparkles(c, s * 0.40f, 4, spin * 0.8f, twinkle, spec.secondary, s * 0.065f)
                }

                "star_heart" -> {
                    // Pulsing rose-gold heart surrounded by orbiting mini gold stars
                    val hc = Offset(c.x, c.y + s * bob)
                    drawHeart(hc, s * 0.28f * pulse, Brush.linearGradient(listOf(Color(0xFFF9A8D4), spec.primary, Color(0xFFBE185D))))
                    drawOrbitSparkles(c, s * 0.40f, 6, spin, twinkle, spec.secondary, s * 0.06f)
                }

                "star_crown" -> {
                    // Floating royal gold crown topped with glowing star jewels
                    val cc = Offset(c.x, c.y + s * bob * 1.2f)
                    val crownPath = Path().apply {
                        val w = s * 0.56f
                        val h = s * 0.36f
                        val left = cc.x - w / 2f
                        val right = cc.x + w / 2f
                        val bottom = cc.y + h * 0.52f
                        val top = cc.y - h * 0.48f
                        moveTo(left + w * 0.08f, bottom)
                        lineTo(left, top + h * 0.25f)
                        lineTo(left + w * 0.27f, cc.y + h * 0.04f)
                        lineTo(cc.x, top)
                        lineTo(right - w * 0.27f, cc.y + h * 0.04f)
                        lineTo(right, top + h * 0.25f)
                        lineTo(right - w * 0.08f, bottom)
                        close()
                    }
                    drawPath(crownPath, Brush.linearGradient(listOf(Color(0xFFFEF08A), spec.primary, spec.secondary)))
                    drawStar(Offset(cc.x, cc.y - s * 0.22f), s * 0.085f * pulse, s * 0.04f * pulse, 5, Brush.radialGradient(listOf(Color.White, Color(0xFFFDE047))))
                    drawOrbitSparkles(c, s * 0.41f, 5, spin * 0.7f, twinkle, Color(0xFFFFF59D), s * 0.055f)
                }

                else -> {
                    // Galaxy Star: cosmic swirl + dual orbiting bright stars
                    rotate(spin * 0.9f, pivot = c) {
                        drawCircle(
                            brush = Brush.sweepGradient(listOf(Color.Transparent, spec.primary, spec.secondary, Color.Transparent), center = c),
                            radius = s * 0.35f,
                            center = c,
                            style = Stroke(width = s * 0.06f, cap = StrokeCap.Round),
                        )
                    }
                    rotate(-spin * 1.3f, pivot = c) {
                        drawCircle(
                            brush = Brush.sweepGradient(listOf(Color.Transparent, Color(0xFF38BDF8), spec.primary, Color.Transparent), center = c),
                            radius = s * 0.24f,
                            center = c,
                            style = Stroke(width = s * 0.04f, cap = StrokeCap.Round),
                        )
                    }
                    drawStar(c, s * 0.16f * pulse, s * 0.075f * pulse, 5, Brush.radialGradient(listOf(Color.White, Color(0xFFFDE047), spec.secondary)))
                    drawOrbitSparkles(c, s * 0.42f, 6, spin * 1.1f, twinkle, Color.White, s * 0.05f)
                }
            }
        }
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

private fun DrawScope.drawStar(
    center: Offset,
    outerR: Float,
    innerR: Float,
    points: Int,
    brush: Brush,
) {
    val path = Path()
    val total = points * 2
    for (i in 0 until total) {
        val r = if (i % 2 == 0) outerR else innerR
        val angle = -PI / 2.0 + i * PI / points
        val x = center.x + (r * cos(angle)).toFloat()
        val y = center.y + (r * sin(angle)).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, brush = brush)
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

private fun DrawScope.drawHeart(center: Offset, r: Float, brush: Brush) {
    val path = Path().apply {
        val topY = center.y - r * 0.35f
        moveTo(center.x, center.y + r * 0.95f)
        cubicTo(center.x - r * 1.45f, center.y + r * 0.15f, center.x - r * 1.15f, topY - r * 0.85f, center.x, topY + r * 0.05f)
        cubicTo(center.x + r * 1.15f, topY - r * 0.85f, center.x + r * 1.45f, center.y + r * 0.15f, center.x, center.y + r * 0.95f)
        close()
    }
    drawPath(path, brush = brush)
}
