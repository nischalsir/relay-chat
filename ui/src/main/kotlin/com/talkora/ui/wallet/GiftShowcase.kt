package com.talkora.ui.wallet

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * The full-screen moment when a gift is sent or arrives, over the chat.
 *
 * Every gift flies up from the bottom, lands with a bounce and a burst of sparks, shows off, then floats away, with a
 * banner naming who sent it (and, in a group, who it was for). Effects grow with the tier: Special and Premium add a
 * dimmed screen and turning light rays, Legendary a shock ring and a longer show, Ultra a second burst, a flash and a
 * rain of glitter. The gift's sound plays at the start when the phone's ringer is on. A tap anywhere skips to the end.
 * With animations turned off on the phone it shows the gift with a short fade instead.
 *
 * [onDone] runs once, when it finishes or is tapped away.
 */
@Composable
fun GiftShowcase(
    gift: GiftMessagePayload,
    senderLabel: String,
    key: String,
    toLabel: String? = null,
    onDone: () -> Unit,
) {
    val known = remember(gift.giftId) { RelayGifts.byId(gift.giftId) }
    val reduced = rememberReducedMotion()
    val tier = if (reduced) 0 else gift.giftTier.effectLevel
    val duration = when {
        reduced -> 1_600
        tier == 0 -> 2_400
        tier == 1 -> 3_200
        tier == 2 -> 4_200
        else -> 5_400
    }
    val accent = remember(gift.accentHex) {
        known?.accent ?: runCatching { Color(android.graphics.Color.parseColor(gift.accentHex)) }.getOrDefault(StarGold)
    }
    val finished = remember(key) { mutableStateOf(false) }
    val finish = {
        if (!finished.value) {
            finished.value = true
            onDone()
        }
    }
    val context = LocalContext.current
    // The sound plays once per gift, not again when the screen rotates.
    val soundPlayed = rememberSaveable(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        if (!soundPlayed.value) {
            soundPlayed.value = true
            GiftAssets.playSound(context, gift.giftId)
        }
    }
    val progress = remember(key) { Animatable(0f) }
    LaunchedEffect(key) {
        progress.animateTo(1f, tween(duration, easing = LinearEasing))
        finish()
    }
    val sparks = remember(key, tier) { if (reduced) emptyList() else makeSparks(key, tier, accent) }
    val glitter = remember(key, tier) { if (tier >= 3) makeGlitter(key) else emptyList() }
    val density = LocalDensity.current

    BoxWithConstraints(Modifier.fillMaxSize().pointerInput(key) { detectTapGestures(onTap = { finish() }) }) {
        val heightPx = with(density) { maxHeight.toPx() }
        val giftSize = if (tier >= 2) 230.dp else 190.dp

        // Behind the gift: dimmed screen, light rays, shock ring, sparks, glitter, flash.
        Canvas(Modifier.fillMaxSize()) {
            val p = progress.value
            val c = Offset(size.width / 2f, size.height * 0.44f)
            val shown = fadeInOut(p, 0.06f, 0.84f, 0.98f)
            val dim = when (tier) {
                0 -> 0.10f
                1 -> 0.26f
                else -> 0.38f
            }
            drawRect(Color.Black.copy(alpha = dim * shown))
            if (tier >= 1) showcaseRays(c, size.minDimension * 0.75f, p * 240f, accent, shown * if (tier >= 2) 0.55f else 0.38f)
            // The landing: a soft glow under the gift.
            val land = ((p - 0.14f) / 0.70f).coerceIn(0f, 1f)
            if (land > 0f) {
                drawCircle(
                    Brush.radialGradient(listOf(accent.copy(alpha = 0.55f * shown), Color.Transparent), center = c, radius = size.minDimension * 0.42f),
                    size.minDimension * 0.42f, c,
                )
            }
            if (tier >= 2) shockRing(c, size.minDimension, ((p - 0.16f) / 0.22f), accent)
            burst(c, size.minDimension, sparks, ((p - 0.16f) / 0.50f))
            if (tier >= 3) {
                // Second act: another ring and burst, and a flash.
                shockRing(c, size.minDimension, ((p - 0.50f) / 0.24f), Color.White)
                burst(c, size.minDimension, sparks, ((p - 0.50f) / 0.45f), mirrored = true)
                val flash = (1f - kotlin.math.abs(p - 0.50f) / 0.05f).coerceIn(0f, 1f)
                if (flash > 0f) drawRect(Color.White.copy(alpha = 0.22f * flash))
                glitterRain(glitter, p)
            }
        }

        // The gift itself.
        Box(
            Modifier
                .align(Alignment.Center)
                .padding(bottom = maxHeight * 0.12f)
                .graphicsLayer {
                    val p = progress.value
                    if (reduced) {
                        // Animations off: no movement, just a fade in and out.
                        alpha = fadeInOut(p, 0f, 0.75f, 1f)
                        return@graphicsLayer
                    }
                    val enter = (p / 0.16f).coerceIn(0f, 1f)
                    val exit = ((p - 0.84f) / 0.16f).coerceIn(0f, 1f)
                    val rise = 1f - (1f - enter).pow(3)
                    translationY = (1f - rise) * heightPx * 0.55f - exit * heightPx * 0.10f
                    val s = (0.25f + 0.75f * backOut(enter)) * (1f - 0.35f * exit)
                    scaleX = s
                    scaleY = s
                    // A little spin on the way in for the big ones.
                    rotationZ = if (tier >= 2) (1f - backOut(enter)) * -25f else 0f
                    alpha = (enter * 3f).coerceAtMost(1f) * (1f - exit)
                },
        ) {
            GiftVisual(id = gift.giftId, emoji = gift.emoji, accentHex = gift.accentHex, size = giftSize)
            if (gift.quantity > 1) {
                Text(
                    text = "×${gift.quantity}",
                    color = Color.White,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .background(Brush.horizontalGradient(listOf(accent, StarGoldDeep)), CircleShape)
                        .padding(horizontal = 12.dp, vertical = 2.dp),
                )
            }
        }

        // Who sent it.
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 110.dp, start = 24.dp, end = 24.dp)
                .graphicsLayer {
                    val p = progress.value
                    if (reduced) {
                        alpha = fadeInOut(p, 0f, 0.75f, 1f)
                        return@graphicsLayer
                    }
                    val enter = ((p - 0.05f) / 0.12f).coerceIn(0f, 1f)
                    val exit = ((p - 0.86f) / 0.10f).coerceIn(0f, 1f)
                    translationX = -(1f - backOut(enter)) * size.width * 1.2f
                    alpha = enter.coerceAtMost(1f) * (1f - exit)
                }
                .background(
                    Brush.horizontalGradient(listOf(Color(0xE6140F24), accent.copy(alpha = 0.85f))),
                    CircleShape,
                )
                .padding(start = 6.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier.background(Color.White.copy(alpha = 0.18f), CircleShape).padding(6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(gift.emoji, fontSize = 20.sp)
            }
            Column {
                Text(
                    text = senderLabel,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        append("sent ${gift.title} · ${giftStars(gift.stars)}")
                        if (toLabel != null) append(" to $toLabel")
                    },
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private class Spark(val angle: Float, val speed: Float, val radius: Float, val color: Color, val star: Boolean)

private class Glitter(val x: Float, val delay: Float, val speed: Float, val sway: Float, val radius: Float, val color: Color)

private val sparkColors = listOf(Color(0xFFFFE08A), Color(0xFFFFFFFF), Color(0xFFF472B6), Color(0xFF60A5FA), Color(0xFF34D399))

private fun makeSparks(key: String, tier: Int, accent: Color): List<Spark> {
    val random = Random(key.hashCode())
    val count = when (tier) {
        0 -> 14
        1 -> 26
        2 -> 40
        else -> 56
    }
    return List(count) {
        Spark(
            angle = random.nextFloat() * 2f * PI.toFloat(),
            speed = 0.45f + random.nextFloat() * 0.55f,
            radius = 0.006f + random.nextFloat() * 0.010f,
            color = if (random.nextInt(4) == 0) accent else sparkColors[random.nextInt(sparkColors.size)],
            star = random.nextInt(3) == 0,
        )
    }
}

private fun makeGlitter(key: String): List<Glitter> {
    val random = Random(key.hashCode() * 31)
    return List(48) {
        Glitter(
            x = random.nextFloat(),
            delay = 0.18f + random.nextFloat() * 0.45f,
            speed = 0.6f + random.nextFloat() * 0.6f,
            sway = (random.nextFloat() - 0.5f) * 0.06f,
            radius = 1.5f + random.nextFloat() * 3f,
            color = sparkColors[random.nextInt(sparkColors.size)],
        )
    }
}

/** 0 before [inStart], 1 from shortly after it until [outStart], back to 0 by [outEnd]. */
private fun fadeInOut(p: Float, inStart: Float, outStart: Float, outEnd: Float): Float {
    val fadeIn = ((p - inStart) / 0.10f).coerceIn(0f, 1f)
    val fadeOut = 1f - ((p - outStart) / (outEnd - outStart)).coerceIn(0f, 1f)
    return fadeIn * fadeOut
}

/** Overshoots a little, then settles at 1. */
private fun backOut(x: Float): Float {
    val c1 = 1.70158f
    val c3 = c1 + 1f
    val y = x - 1f
    return 1f + c3 * y * y * y + c1 * y * y
}

private fun DrawScope.showcaseRays(c: Offset, r: Float, degrees: Float, accent: Color, alpha: Float) {
    if (alpha <= 0f) return
    val tint = Color(
        red = accent.red + (1f - accent.red) * 0.6f,
        green = accent.green + (1f - accent.green) * 0.6f,
        blue = accent.blue + (1f - accent.blue) * 0.6f,
    )
    val brush = Brush.radialGradient(listOf(tint.copy(alpha = alpha), Color.Transparent), center = c, radius = r)
    rotate(degrees, pivot = c) {
        for (i in 0 until 16) {
            val a0 = i * PI / 8
            val a1 = a0 + PI / 24
            val path = Path().apply {
                moveTo(c.x, c.y)
                lineTo(c.x + (r * cos(a0)).toFloat(), c.y + (r * sin(a0)).toFloat())
                lineTo(c.x + (r * cos(a1)).toFloat(), c.y + (r * sin(a1)).toFloat())
                close()
            }
            drawPath(path, brush)
        }
    }
}

private fun DrawScope.shockRing(c: Offset, span: Float, local: Float, color: Color) {
    if (local <= 0f || local >= 1f) return
    val eased = 1f - (1f - local).pow(2)
    drawCircle(
        color.copy(alpha = 0.7f * (1f - local)),
        radius = span * 0.65f * eased,
        center = c,
        style = Stroke(width = span * 0.02f * (1f - local) + 1f),
    )
}

private fun DrawScope.burst(c: Offset, span: Float, sparks: List<Spark>, local: Float, mirrored: Boolean = false) {
    if (local <= 0f || local >= 1f) return
    val travel = 1f - (1f - local).pow(3)
    sparks.forEach { s ->
        val angle = if (mirrored) s.angle + 0.35f else s.angle
        val d = span * 0.55f * s.speed * travel
        val at = Offset(c.x + cos(angle) * d, c.y + sin(angle) * d + span * 0.18f * local * local)
        val tint = s.color.copy(alpha = (1f - local).coerceIn(0f, 1f))
        val r = span * s.radius * (1f - 0.4f * local)
        if (s.star) {
            // A four-point twinkle made of two thin lines.
            drawLine(tint, Offset(at.x - r * 2f, at.y), Offset(at.x + r * 2f, at.y), strokeWidth = r * 0.7f)
            drawLine(tint, Offset(at.x, at.y - r * 2f), Offset(at.x, at.y + r * 2f), strokeWidth = r * 0.7f)
        } else {
            drawCircle(tint, r, at)
        }
    }
}

private fun DrawScope.glitterRain(glitter: List<Glitter>, p: Float) {
    glitter.forEach { g ->
        val local = ((p - g.delay) / 0.45f).coerceIn(0f, 1f)
        if (local <= 0f || local >= 1f) return@forEach
        val x = (g.x + sin(local * 9f + g.x * 10f) * g.sway) * size.width
        val y = -20f + local * g.speed * (size.height + 40f)
        val twinkle = 0.5f + 0.5f * sin(local * 30f + g.x * 50f)
        drawCircle(g.color.copy(alpha = (1f - local) * twinkle), g.radius * density, Offset(x, y))
    }
}
