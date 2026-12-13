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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * The full-screen moment when a gift is sent or arrives, over the chat.
 *
 * Each kind of gift has a scene of its own, chosen by how it moves: cars and boats race across with speed lines,
 * the rocket rumbles and blasts off through stars, the sunrise climbs over mountains, flowers open in a spiral of
 * petals, fireworks go up and burst, the rhino and elephant stomp and shake the screen, treasure flips like a coin
 * under spotlights, and so on. Every scene has four parts: the gift enters, shows itself, plays its own effect, and
 * leaves, after which the chat is back.
 *
 * The six tiers build on each other: Basic is the gift and its own particles; Standard dims the chat a little; Special
 * adds turning light rays; Premium adds a shock ring, a camera zoom and the gift's name and price under it; Legendary
 * adds glitter and a longer show; Ultra adds a second act with a flash and a screen shake.
 *
 * A banner on the left names who sent it (and, in a group, who it was for), with the gift and a "×N" that counts up.
 * The gift's sound plays once at the start when the ringer is on. A tap anywhere skips to the end. With animations
 * turned off on the phone it shows the gift and the banner with a short fade instead.
 *
 * All motion is read while drawing, never while composing, so the scene redraws every frame without rebuilding.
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
    val tier = gift.giftTier
    val level = if (reduced) 0 else tier.ordinal
    val motion = known?.motion?.takeIf { it != GiftMotion.NONE } ?: GiftMotion.BURST
    val art = rememberGiftArt(gift.giftId)
    val is3d = art?.type == GiftArtType.MODEL
    // The show runs at least as long as its tier's scene, longer when the gift's own art asks for it.
    val duration = if (reduced) 1_600 else maxOf(SceneDurations[level], art?.durationMs ?: 0)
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

    val seconds = duration / 1000f
    val scene = remember(key, level, accent) { if (reduced) null else SceneParts.make(key, level, accent) }
    val particleShapes = remember(gift.giftId, known?.category) { particleShapesFor(gift.giftId, known?.category) }
    val density = LocalDensity.current

    BoxWithConstraints(Modifier.fillMaxSize().pointerInput(key) { detectTapGestures(onTap = { finish() }) }) {
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        // Read here: the nested boxes below cannot reach this scope's maxHeight.
        val screenH = maxHeight
        // 3D gifts are drawn bigger; Legendary and Ultra 3D gifts fill the width of the screen.
        val giftSize = when {
            is3d && level >= 4 -> maxWidth
            is3d -> (GiftSizes[level] + 70).dp
            else -> GiftSizes[level].dp
        }

        // Everything but the banner moves with the camera: a zoom for the big tiers and a shake on impacts.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (reduced) return@graphicsLayer
                    val p = progress.value
                    val t = p * seconds
                    val amp = shakeAmount(motion, p, level) * 14.dp.toPx()
                    translationX = amp * sin(t * 93f)
                    translationY = amp * cos(t * 71f)
                    if (level >= 3) {
                        val z = 1f + 0.05f * sin(PIf * p)
                        scaleX = z
                        scaleY = z
                    }
                },
        ) {
            // Behind the gift: the chat dims, then the scene's backdrop, light, rings and particles.
            Canvas(Modifier.fillMaxSize()) {
                val p = progress.value
                val t = p * seconds
                val shown = fadeInOut(p, 0f, 0.84f, 0.99f)
                drawRect(Color.Black.copy(alpha = SceneDims[level] * shown))
                val parts = scene ?: return@Canvas
                val pose = scenePoseOf(motion, gift.giftId, p, t, size.width, size.height)
                val c = Offset(size.width / 2f + pose.x, size.height * GIFT_Y + pose.y)
                val home = Offset(size.width / 2f, size.height * GIFT_Y)
                sceneBackdrop(motion, gift.giftId, p, t, shown, accent, parts, level)
                if (level >= 2) {
                    showcaseRays(home, size.minDimension * 0.8f, p * 200f, accent, shown * (0.25f + 0.08f * level))
                }
                val glow = size.minDimension * (0.30f + 0.03f * level)
                drawCircle(
                    Brush.radialGradient(listOf(accent.copy(alpha = 0.5f * shown * pose.alpha), Color.Transparent), center = c, radius = glow),
                    glow, c,
                )
                if (level >= 3) shockRing(home, size.minDimension, seg(p, 0.16f, 0.40f), accent)
                behind(motion, gift.giftId, p, t, c, home, accent, parts, level, shown)
                if (level >= 4) glitterRain(parts.glitter, p)
                if (level >= 5) {
                    // Second act: a white ring and burst from the middle.
                    shockRing(home, size.minDimension, seg(p, 0.50f, 0.74f), Color.White)
                    sparkBurst(home, size.minDimension, parts.sparks, seg(p, 0.50f, 0.95f))
                }
            }

            // The gift itself.
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = screenH * GIFT_Y - giftSize / 2)
                    .size(giftSize)
                    .graphicsLayer {
                        val p = progress.value
                        if (reduced) {
                            alpha = fadeInOut(p, 0f, 0.75f, 1f)
                            return@graphicsLayer
                        }
                        val pose = scenePoseOf(motion, gift.giftId, p, p * seconds, wPx, hPx)
                        translationX = pose.x
                        translationY = pose.y
                        scaleX = pose.sx
                        scaleY = pose.sy
                        rotationZ = pose.rot
                        alpha = pose.alpha
                    },
                contentAlignment = Alignment.Center,
            ) {
                GiftVisual(
                    id = gift.giftId, emoji = gift.emoji, accentHex = gift.accentHex, size = giftSize, live3d = true,
                    endAfterMs = duration.toLong(),
                )
            }

            // In front of the gift: its particles, glints and flashes.
            Canvas(Modifier.fillMaxSize()) {
                val parts = scene ?: return@Canvas
                val p = progress.value
                val t = p * seconds
                val pose = scenePoseOf(motion, gift.giftId, p, t, size.width, size.height)
                val c = Offset(size.width / 2f + pose.x, size.height * GIFT_Y + pose.y)
                front(motion, p, t, c, giftSize.toPx(), accent, parts, level)
                shapeParticles(motion, p, c, particleShapes, parts.glyphMotes, level)
                if (level >= 5) {
                    val flash = (1f - abs(p - 0.50f) / 0.05f).coerceIn(0f, 1f)
                    if (flash > 0f) drawRect(Color.White.copy(alpha = 0.35f * flash))
                }
            }

            // Premium and up: the gift's name and price under it.
            if (level >= 3) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = screenH * GIFT_Y + giftSize / 2 + 8.dp)
                        .graphicsLayer {
                            val p = progress.value
                            alpha = fadeInOut(p, 0.22f, 0.80f, 0.92f)
                            translationY = (1f - seg(p, 0.22f, 0.34f)) * 20.dp.toPx()
                        },
                ) {
                    Text(
                        text = gift.title,
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Black,
                        style = TextStyle(shadow = androidx.compose.ui.graphics.Shadow(accent, blurRadius = 18f)),
                    )
                    GiftPriceTag(stars = gift.stars, fontSize = 15.sp, color = StarGold)
                }
            }
        }

        // Who sent it, on the left, with the gift and a count that climbs to how many.
        GiftSideBanner(
            gift = gift,
            senderLabel = senderLabel,
            toLabel = toLabel,
            accent = accent,
            reduced = reduced,
            progress = { progress.value },
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset(y = screenH * 0.58f)
                .padding(start = 10.dp),
        )
    }
}

/** The banner on the left: avatar letter, name, what was sent, the gift popping in, and ×N bouncing as it counts. */
@Composable
private fun GiftSideBanner(
    gift: GiftMessagePayload,
    senderLabel: String,
    toLabel: String?,
    accent: Color,
    reduced: Boolean,
    progress: () -> Float,
    modifier: Modifier = Modifier,
) {
    val count by remember(gift.quantity) {
        derivedStateOf {
            val counted = seg(progress(), 0.12f, 0.45f)
            if (progress() < 0.10f) 0 else 1 + floor((gift.quantity - 1) * counted).toInt()
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.graphicsLayer {
            val p = progress()
            if (reduced) {
                alpha = fadeInOut(p, 0f, 0.75f, 1f)
                return@graphicsLayer
            }
            val enter = seg(p, 0.03f, 0.14f)
            val exit = seg(p, 0.86f, 0.97f)
            translationX = -(1f - backOut(enter)) * size.width - exit * size.width * 0.6f
            alpha = enter.coerceAtMost(1f) * (1f - exit)
        },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .widthIn(max = 260.dp)
                .background(
                    Brush.horizontalGradient(listOf(Color(0xCC120F1C), accent.copy(alpha = 0.55f))),
                    RoundedCornerShape(50),
                )
                .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .background(Brush.linearGradient(listOf(Color(0xFFFF3B6B), Color(0xFFFF8A3D))), CircleShape),
            ) {
                Text(
                    senderLabel.trim().removePrefix("@").take(1).uppercase().ifEmpty { "?" },
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                )
            }
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    text = senderLabel,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (toLabel != null) "sent ${gift.name} to $toLabel" else "sent ${gift.name}",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                Modifier.graphicsLayer {
                    val pop = backOut(seg(progress(), 0.10f, 0.22f))
                    scaleX = pop
                    scaleY = pop
                },
            ) {
                GiftVisual(
                    id = gift.giftId, emoji = gift.emoji, accentHex = gift.accentHex, size = 40.dp, thumbnail = true,
                )
            }
        }
        Spacer(Modifier.size(6.dp))
        if (count > 0) {
            Text(
                text = "×$count",
                color = Color(0xFFFFD166),
                fontSize = 30.sp,
                fontWeight = FontWeight.Black,
                fontStyle = FontStyle.Italic,
                style = TextStyle(shadow = androidx.compose.ui.graphics.Shadow(Color(0xFFFF3B6B), blurRadius = 10f)),
                modifier = Modifier.graphicsLayer {
                    if (reduced) return@graphicsLayer
                    val p = progress()
                    val counting = seg(p, 0.12f, 0.45f) * (gift.quantity - 1)
                    val frac = counting - floor(counting)
                    // Each new number lands big and settles; the last one gets an extra bounce.
                    val step = if (gift.quantity > 1 && p < 0.45f) 1f - frac else 0f
                    val last = 1f - seg(p, 0.45f, 0.58f)
                    val s = 1f + 0.35f * step + 0.45f * backPulse(last)
                    scaleX = s
                    scaleY = s
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                },
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Timing and sizes

/** Where the gift sits, as a share of the screen height. */
private const val GIFT_Y = 0.40f
private const val PIf = 3.1415927f
private const val TAU = 6.2831855f

/** By tier, Basic to Ultra. */
private val SceneDurations = intArrayOf(2_600, 3_000, 3_600, 4_400, 5_200, 6_200)
private val GiftSizes = intArrayOf(130, 150, 180, 210, 240, 270)
private val SceneDims = floatArrayOf(0.04f, 0.10f, 0.22f, 0.32f, 0.42f, 0.52f)

private fun seg(p: Float, from: Float, to: Float): Float = ((p - from) / (to - from)).coerceIn(0f, 1f)

private fun easeOut(x: Float): Float = 1f - (1f - x).pow(3)

private fun easeIn(x: Float): Float = x * x * x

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

/** Rises and falls once as [x] goes from 1 to 0. */
private fun backPulse(x: Float): Float = if (x <= 0f || x >= 1f) 0f else sin(x * PIf)

/** The standard bounce, landing at 1 three times. */
private fun bounceOut(x: Float): Float {
    val n1 = 7.5625f
    val d1 = 2.75f
    return when {
        x < 1f / d1 -> n1 * x * x
        x < 2f / d1 -> { val y = x - 1.5f / d1; n1 * y * y + 0.75f }
        x < 2.5f / d1 -> { val y = x - 2.25f / d1; n1 * y * y + 0.9375f }
        else -> { val y = x - 2.625f / d1; n1 * y * y + 0.984375f }
    }
}

/** When the stomping gifts hit the ground, as shares of their landing. */
private val StompHits = floatArrayOf(0.364f, 0.727f, 0.909f)

/** How hard the screen shakes at [p], 0 to about 1. */
private fun shakeAmount(motion: GiftMotion, p: Float, level: Int): Float {
    var amp = 0f
    if (level >= 3) amp += 0.45f * (1f - seg(p, 0.17f, 0.28f)) * (if (p >= 0.17f) 1f else 0f)
    if (level >= 5) amp += 0.8f * (1f - seg(p, 0.50f, 0.62f)) * (if (p >= 0.50f) 1f else 0f)
    when (motion) {
        GiftMotion.STOMP -> {
            val land = seg(p, 0.04f, 0.34f)
            StompHits.forEachIndexed { i, hit ->
                val d = land - hit
                if (d >= 0f) amp += (1.1f - 0.3f * i) * exp(-d * 30f)
            }
        }
        GiftMotion.LAUNCH -> {
            if (p in 0.42f..0.70f) amp += 0.25f
            amp += 0.9f * (1f - seg(p, 0.70f, 0.82f)) * (if (p >= 0.70f) 1f else 0f)
        }
        else -> Unit
    }
    return amp * (0.5f + 0.1f * level)
}

// ---------------------------------------------------------------------------------------------------------------
// Where the gift is at each moment

private class ScenePose(val x: Float, val y: Float, val sx: Float, val sy: Float, val rot: Float, val alpha: Float)

/**
 * The gift's position (from its resting place), scale, turn and alpha at [p] (0 to 1, [t] in seconds), for a screen
 * [w] by [h]. Enter is the first 18%, exit the last 18%.
 */
private fun scenePoseOf(motion: GiftMotion, giftId: String, p: Float, t: Float, w: Float, h: Float): ScenePose {
    val enter = seg(p, 0f, 0.18f)
    val exit = seg(p, 0.82f, 1f)
    val fade = (enter * 3f).coerceAtMost(1f) * (1f - exit)
    return when (motion) {
        GiftMotion.DRIVE -> {
            if (giftId == "private_jet") {
                // Climbs in from the lower left and away to the upper right, the way the plane points.
                val inX = -(1f - easeOut(enter)) * w * 0.8f
                val inY = (1f - easeOut(enter)) * h * 0.35f
                val outX = easeIn(exit) * w * 1.1f
                val outY = -easeIn(exit) * h * 0.5f
                ScenePose(inX + outX, inY + outY + sin(t * 3f) * h * 0.008f, 1f, 1f, -4f * exit, fade)
            } else {
                // Races in from the right, idles with a little bounce, and speeds off to the left.
                val inX = (1f - easeOut(enter)) * w * 0.95f
                val outX = -easeIn(exit) * w * 1.15f
                val speed = (1f - enter) * if (enter > 0f) 1f else 0f
                val stretch = 1f + 0.25f * maxOf(speed, exit)
                val bob = if (enter >= 1f && exit <= 0f) abs(sin(t * 9f)) * h * -0.006f else 0f
                ScenePose(inX + outX, bob, stretch, 1f / stretch.pow(0.5f), 3f * exit - 3f * speed, fade)
            }
        }
        GiftMotion.LAUNCH -> {
            val rise = (1f - easeOut(enter)) * h * 0.55f
            val rumble = if (p in 0.42f..0.70f) sin(t * 70f) * w * 0.008f else 0f
            val blast = seg(p, 0.70f, 1f)
            val up = -easeIn(blast) * h * 1.3f
            ScenePose(rumble, rise + up, 1f - 0.08f * blast, 1f + 0.25f * blast, 0f, (enter * 3f).coerceAtMost(1f))
        }
        GiftMotion.SUNRISE -> {
            val climb = easeOut(seg(p, 0f, 0.42f))
            val s = 0.75f + 0.25f * climb + 0.12f * exit
            ScenePose(0f, (1f - climb) * h * 0.35f, s, s, 0f, seg(p, 0f, 0.15f) * (1f - exit))
        }
        GiftMotion.BLOOM -> {
            val s = backOut(enter) * (1f + 0.03f * sin(t * 4f)) * (1f + 0.3f * exit)
            ScenePose(0f, 0f, s, s, -90f * (1f - easeOut(enter)), fade)
        }
        GiftMotion.BURST, GiftMotion.FLASH, GiftMotion.FLICKER, GiftMotion.NONE -> {
            val pop = elasticOut(enter)
            val s = pop * (1f - easeIn(exit))
            ScenePose(0f, 0f, s, s, 0f, (enter * 4f).coerceAtMost(1f) * (1f - exit * 0.5f))
        }
        GiftMotion.FLOAT -> {
            val inX = -(1f - easeOut(enter)) * w * 0.4f
            val inY = (1f - easeOut(enter)) * h * 0.4f
            val driftX = sin(t * 2.2f) * w * 0.07f
            val driftY = cos(t * 1.7f) * h * 0.025f
            val away = -easeIn(exit) * h * 0.6f
            ScenePose(inX + driftX, inY + driftY + away, 1f, 1f, sin(t * 2.2f) * 6f, fade)
        }
        GiftMotion.STOMP -> {
            val land = seg(p, 0.04f, 0.34f)
            val drop = -(1f - bounceOut(land)) * h * 0.7f
            var squash = 0f
            StompHits.forEach { hit -> squash += 0.22f * exp(-((land - hit) / 0.035f).pow(2)) }
            val leave = easeIn(exit)
            ScenePose(0f, drop + leave * h * 0.7f, 1f + squash, 1f - squash, 0f, if (p < 0.04f) 0f else 1f - exit * 0.3f)
        }
        GiftMotion.SHINE -> {
            // Spins in like a tossed coin and lands face up.
            val flip = cos(easeOut(enter) * 4f * PIf)
            val s = 0.6f + 0.4f * easeOut(enter)
            val sx = s * maxOf(abs(flip), 0.06f)
            ScenePose(0f, (1f - easeOut(enter)) * h * -0.2f, sx * (1f + 0.25f * exit), s * (1f + 0.25f * exit), 0f, fade)
        }
        GiftMotion.GLOW -> {
            val s = (0.85f + 0.15f * easeOut(enter)) * (1f + 0.04f * sin(t * 2.5f)) * (1f + 0.15f * exit)
            ScenePose(0f, 0f, s, s, 0f, seg(p, 0f, 0.22f) * (1f - exit))
        }
        GiftMotion.BEAT -> {
            val beat = heartbeat(t)
            val s = backOut(enter) * (1f + 0.14f * beat) * (1f - 0.4f * exit)
            ScenePose(0f, -easeIn(exit) * h * 0.2f, s, s, 0f, fade)
        }
        GiftMotion.STEAM -> {
            val s = backOut(enter) * (1f - 0.3f * exit)
            ScenePose(0f, (1f - easeOut(enter)) * h * 0.15f, s, s, sin(t * 5f) * 7f, fade)
        }
        GiftMotion.WIGGLE -> {
            val jelly = sin(t * 18f) * exp(-((p - 0.18f).coerceAtLeast(0f)) * 6f) * 0.14f
            val s = backOut(enter) * (1f - 0.4f * exit)
            ScenePose(0f, 0f, s * (1f + jelly), s * (1f - jelly), sin(t * 6f) * 5f, fade)
        }
        GiftMotion.SPIN -> {
            val s = easeOut(enter) * (1f - 0.5f * exit)
            ScenePose(0f, 0f, s, s, 720f * (1f - easeOut(enter)) - 360f * easeIn(exit), fade)
        }
    }
}

private fun elasticOut(x: Float): Float {
    if (x <= 0f) return 0f
    if (x >= 1f) return 1f
    return 2f.pow(-10f * x) * sin((x * 10f - 0.75f) * (TAU / 3f)) + 1f
}

/** Two quick beats then a rest, about once a second. */
private fun heartbeat(t: Float): Float {
    val phase = (t * 1.1f) % 1f
    val a = exp(-((phase - 0.10f) / 0.05f).pow(2))
    val b = 0.7f * exp(-((phase - 0.28f) / 0.05f).pow(2))
    return a + b
}

// ---------------------------------------------------------------------------------------------------------------
// Particles, made once per gift so the scene is the same if it redraws

private class Mote(
    val x: Float,
    val y: Float,
    val r: Float,
    val speed: Float,
    val phase: Float,
    val angle: Float,
    val color: Color,
    val glyph: Int,
)

private class Rocket(val x: Float, val start: Float, val peak: Float, val color: Color)

private class SceneParts(
    val motes: List<Mote>,
    val glyphMotes: List<Mote>,
    val sparks: List<Mote>,
    val glitter: List<Mote>,
    val rockets: List<Rocket>,
) {
    companion object {
        fun make(key: String, level: Int, accent: Color): SceneParts {
            val random = Random(key.hashCode())
            val palette = listOf(accent, Color(0xFFFFE08A), Color.White, Color(0xFFF472B6), Color(0xFF60A5FA), Color(0xFF34D399))
            fun mote() = Mote(
                x = random.nextFloat(),
                y = random.nextFloat(),
                r = random.nextFloat(),
                speed = 0.5f + random.nextFloat(),
                phase = random.nextFloat(),
                angle = random.nextFloat() * TAU,
                color = palette[random.nextInt(palette.size)],
                glyph = random.nextInt(1_000),
            )
            val scale = 1f + 0.5f * level
            return SceneParts(
                motes = List((18 * scale).toInt()) { mote() },
                glyphMotes = List(6 + level * 4) { mote() },
                sparks = List(20 + level * 8) { mote() },
                glitter = List(if (level >= 4) 40 + (level - 4) * 20 else 0) { mote() },
                rockets = List(2 + level) { i ->
                    Rocket(
                        x = 0.15f + random.nextFloat() * 0.7f,
                        start = 0.08f + i * (0.55f / (2 + level)) + random.nextFloat() * 0.04f,
                        peak = 0.15f + random.nextFloat() * 0.25f,
                        color = palette[random.nextInt(palette.size)],
                    )
                },
            )
        }
    }
}

/** The drawn shapes that fly around a gift. */
private enum class ParticleShape { HEART, STAR, SPARKLE, PETAL, NOTE, COIN, DOT }

/** Small drawn shapes that fly around each gift: its own where it has some, otherwise its category's. */
private fun particleShapesFor(giftId: String, category: GiftCategory?): List<ParticleShape> = when (giftId) {
    "blooming_rose", "bouquet", "sunflower", "butterfly" -> listOf(ParticleShape.PETAL, ParticleShape.SPARKLE)
    "madal", "guitar", "headphones" -> listOf(ParticleShape.NOTE, ParticleShape.SPARKLE)
    "milky_way", "moon_rocket", "himalaya_sunrise" -> listOf(ParticleShape.STAR, ParticleShape.SPARKLE)
    "treasure" -> listOf(ParticleShape.COIN, ParticleShape.SPARKLE)
    "royal_crown", "crown_jewels", "diamond_ring" -> listOf(ParticleShape.SPARKLE, ParticleShape.STAR)
    "balloons", "party_cake", "fireworks", "party_popper" -> listOf(ParticleShape.STAR, ParticleShape.DOT, ParticleShape.SPARKLE)
    "love_letter", "blown_kiss", "little_heart", "heartbeat" -> listOf(ParticleShape.HEART, ParticleShape.SPARKLE)
    else -> when (category) {
        GiftCategory.LOVE -> listOf(ParticleShape.HEART, ParticleShape.SPARKLE)
        GiftCategory.NATURE -> listOf(ParticleShape.PETAL, ParticleShape.SPARKLE)
        GiftCategory.CELEBRATION -> listOf(ParticleShape.STAR, ParticleShape.DOT)
        GiftCategory.LUXURY -> listOf(ParticleShape.SPARKLE, ParticleShape.COIN)
        else -> listOf(ParticleShape.SPARKLE, ParticleShape.STAR)
    }
}

/** Draws one particle shape centred on the origin, [r] across, in [color]. */
private fun DrawScope.particleShape(shape: ParticleShape, r: Float, color: Color, alpha: Float) {
    val c = color.copy(alpha = alpha.coerceIn(0f, 1f))
    when (shape) {
        ParticleShape.HEART -> drawPath(Path().apply {
            moveTo(0f, r * 0.85f)
            cubicTo(-r * 1.3f, -r * 0.1f, -r * 0.7f, -r * 1.1f, 0f, -r * 0.45f)
            cubicTo(r * 0.7f, -r * 1.1f, r * 1.3f, -r * 0.1f, 0f, r * 0.85f)
            close()
        }, c)
        ParticleShape.STAR -> drawPath(Path().apply {
            for (i in 0 until 10) {
                val rr = if (i % 2 == 0) r else r * 0.42f
                val a = -PIf / 2f + i * PIf / 5f
                if (i == 0) moveTo(rr * cos(a), rr * sin(a)) else lineTo(rr * cos(a), rr * sin(a))
            }
            close()
        }, c)
        ParticleShape.SPARKLE -> {
            drawPath(Path().apply {
                moveTo(0f, -r); quadraticTo(r * 0.12f, -r * 0.12f, r, 0f); quadraticTo(r * 0.12f, r * 0.12f, 0f, r)
                quadraticTo(-r * 0.12f, r * 0.12f, -r, 0f); quadraticTo(-r * 0.12f, -r * 0.12f, 0f, -r); close()
            }, c)
            drawCircle(Color.White.copy(alpha = c.alpha), r * 0.16f, Offset.Zero)
        }
        ParticleShape.PETAL -> drawPath(Path().apply {
            moveTo(0f, -r); cubicTo(r * 0.9f, -r * 0.5f, r * 0.6f, r * 0.7f, 0f, r)
            cubicTo(-r * 0.6f, r * 0.7f, -r * 0.9f, -r * 0.5f, 0f, -r); close()
        }, c)
        ParticleShape.NOTE -> {
            drawCircle(c, r * 0.36f, Offset(-r * 0.25f, r * 0.55f))
            drawRect(c, topLeft = Offset(r * 0.04f, -r * 0.8f), size = Size(r * 0.14f, r * 1.35f))
            drawRect(c, topLeft = Offset(r * 0.04f, -r * 0.8f), size = Size(r * 0.55f, r * 0.18f))
        }
        ParticleShape.COIN -> {
            drawCircle(c, r * 0.8f, Offset.Zero)
            drawCircle(Color(0xFFB45309).copy(alpha = c.alpha * 0.6f), r * 0.55f, Offset.Zero, style = Stroke(r * 0.12f))
        }
        ParticleShape.DOT -> drawCircle(c, r * 0.45f, Offset.Zero)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Backdrops, drawn behind everything else in the scene

private fun DrawScope.sceneBackdrop(
    motion: GiftMotion,
    giftId: String,
    p: Float,
    t: Float,
    shown: Float,
    accent: Color,
    parts: SceneParts,
    level: Int,
) {
    when (motion) {
        GiftMotion.SUNRISE -> sunriseSky(p, shown, accent)
        GiftMotion.LAUNCH -> starfield(parts.motes, p, t, shown, streak = seg(p, 0.70f, 1f))
        GiftMotion.GLOW -> {
            if (giftId == "milky_way" || giftId == "dream_castle" || level >= 4) starfield(parts.motes, p, t, shown, 0f)
            aurora(t, shown, accent)
        }
        GiftMotion.SHINE -> if (level >= 1) spotlights(t, shown, accent)
        GiftMotion.DRIVE -> {
            when (giftId) {
                "yacht" -> waves(t, shown, accent)
                "private_jet", "helicopter" -> clouds(parts.motes, t, shown)
                else -> groundGlow(shown, accent)
            }
        }
        GiftMotion.FLOAT -> if (giftId == "helicopter" || giftId == "flying_dragon") clouds(parts.motes, t, shown)
        else -> Unit
    }
}

private fun DrawScope.sunriseSky(p: Float, shown: Float, accent: Color) {
    val dawn = easeOut(seg(p, 0f, 0.5f))
    val top = lerpColor(Color(0xFF0B1030), Color(0xFF3B5BA9), dawn)
    val mid = lerpColor(Color(0xFF2A1E4A), Color(0xFFFF9E6B), dawn)
    val low = lerpColor(Color(0xFF3A2340), accent, dawn)
    drawRect(Brush.verticalGradient(listOf(top, mid, low), endY = size.height * 0.8f), alpha = 0.85f * shown)
    // The sun climbs behind the mountains.
    val sunY = size.height * (0.78f - 0.28f * dawn)
    val sunC = Offset(size.width / 2f, sunY)
    drawCircle(
        Brush.radialGradient(listOf(Color(0xFFFFF1B8).copy(alpha = shown), Color(0xFFFFB347).copy(alpha = 0.6f * shown), Color.Transparent), center = sunC, radius = size.minDimension * 0.45f),
        size.minDimension * 0.45f, sunC,
    )
    drawCircle(Color(0xFFFFF4C2).copy(alpha = shown), size.minDimension * 0.09f, sunC)
    // Two ranges of peaks with snow on the near one.
    val far = Path().apply {
        moveTo(0f, size.height * 0.80f)
        lineTo(size.width * 0.18f, size.height * 0.66f)
        lineTo(size.width * 0.34f, size.height * 0.74f)
        lineTo(size.width * 0.55f, size.height * 0.60f)
        lineTo(size.width * 0.75f, size.height * 0.72f)
        lineTo(size.width, size.height * 0.64f)
        lineTo(size.width, size.height)
        lineTo(0f, size.height)
        close()
    }
    drawPath(far, Color(0xFF2B2D52).copy(alpha = 0.9f * shown))
    val near = Path().apply {
        moveTo(0f, size.height * 0.88f)
        lineTo(size.width * 0.28f, size.height * 0.70f)
        lineTo(size.width * 0.46f, size.height * 0.84f)
        lineTo(size.width * 0.70f, size.height * 0.68f)
        lineTo(size.width, size.height * 0.86f)
        lineTo(size.width, size.height)
        lineTo(0f, size.height)
        close()
    }
    drawPath(near, Color(0xFF1A1B36).copy(alpha = shown))
    listOf(0.28f to 0.70f, 0.70f to 0.68f).forEach { (x, y) ->
        val cap = Path().apply {
            moveTo(size.width * x, size.height * y)
            lineTo(size.width * (x - 0.05f), size.height * (y + 0.04f))
            lineTo(size.width * (x + 0.05f), size.height * (y + 0.035f))
            close()
        }
        drawPath(cap, Color.White.copy(alpha = 0.85f * shown * (0.4f + 0.6f * dawn)))
    }
}

private fun DrawScope.starfield(motes: List<Mote>, p: Float, t: Float, shown: Float, streak: Float) {
    drawRect(Color(0xFF070A1E).copy(alpha = 0.55f * shown))
    motes.forEach { m ->
        val x = m.x * size.width
        val y = (m.y + streak * m.speed * 0.6f) % 1f * size.height
        val twinkle = 0.45f + 0.55f * abs(sin(t * 3f * m.speed + m.phase * TAU))
        val r = (0.8f + m.r * 1.8f) * density
        if (streak > 0.02f) {
            drawLine(Color.White.copy(alpha = twinkle * shown), Offset(x, y), Offset(x, y - streak * 120f * m.speed * density), strokeWidth = r)
        } else {
            drawCircle(Color.White.copy(alpha = twinkle * shown), r, Offset(x, y))
        }
    }
}

private fun DrawScope.aurora(t: Float, shown: Float, accent: Color) {
    val bands = listOf(accent, Color(0xFF34D399), Color(0xFF60A5FA))
    bands.forEachIndexed { i, color ->
        val path = Path()
        val base = size.height * (0.12f + i * 0.07f)
        path.moveTo(0f, base)
        var x = 0f
        while (x <= size.width) {
            val y = base + sin(x / size.width * 6f + t * (0.8f + i * 0.3f) + i) * size.height * 0.04f
            path.lineTo(x, y)
            x += size.width / 24f
        }
        drawPath(path, color.copy(alpha = 0.35f * shown), style = Stroke(width = size.height * 0.05f))
    }
}

private fun DrawScope.spotlights(t: Float, shown: Float, accent: Color) {
    listOf(-1f, 1f).forEach { side ->
        val origin = Offset(if (side < 0) 0f else size.width, 0f)
        val swing = sin(t * 1.4f + if (side < 0) 0f else 1.5f) * 18f
        rotate(swing * side + 28f * -side, pivot = origin) {
            val cone = Path().apply {
                moveTo(origin.x, origin.y)
                lineTo(origin.x - size.width * 0.18f, size.height * 0.75f)
                lineTo(origin.x + size.width * 0.18f, size.height * 0.75f)
                close()
            }
            drawPath(
                cone,
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.32f * shown), accent.copy(alpha = 0.05f * shown)), startY = 0f, endY = size.height * 0.75f),
            )
        }
    }
}

private fun DrawScope.groundGlow(shown: Float, accent: Color) {
    val y = size.height * (GIFT_Y + 0.13f)
    drawOval(
        Brush.radialGradient(listOf(accent.copy(alpha = 0.55f * shown), Color.Transparent), center = Offset(size.width / 2f, y), radius = size.width * 0.6f),
        topLeft = Offset(-size.width * 0.1f, y - size.height * 0.04f),
        size = Size(size.width * 1.2f, size.height * 0.08f),
    )
}

private fun DrawScope.waves(t: Float, shown: Float, accent: Color) {
    for (i in 0 until 4) {
        val base = size.height * (GIFT_Y + 0.10f + i * 0.05f)
        val path = Path().apply { moveTo(0f, size.height) }
        var x = 0f
        path.lineTo(0f, base)
        while (x <= size.width) {
            path.lineTo(x, base + sin(x / size.width * 9f + t * (2.2f + i * 0.4f)) * size.height * 0.012f)
            x += size.width / 30f
        }
        path.lineTo(size.width, size.height)
        path.close()
        drawPath(path, lerpColor(accent, Color(0xFF0B2A4A), i / 4f).copy(alpha = (0.45f - i * 0.06f) * shown))
    }
}

private fun DrawScope.clouds(motes: List<Mote>, t: Float, shown: Float) {
    motes.take(10).forEach { m ->
        val x = ((m.x - t * 0.12f * m.speed) % 1f + 1f) % 1f * size.width * 1.3f - size.width * 0.15f
        val y = size.height * (0.15f + m.y * 0.6f)
        val r = size.minDimension * (0.06f + m.r * 0.08f)
        drawCircle(Color.White.copy(alpha = 0.16f * shown), r, Offset(x, y))
        drawCircle(Color.White.copy(alpha = 0.12f * shown), r * 0.8f, Offset(x + r * 0.9f, y + r * 0.15f))
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Each scene's own effect behind the gift

private fun DrawScope.behind(
    motion: GiftMotion,
    giftId: String,
    p: Float,
    t: Float,
    c: Offset,
    home: Offset,
    accent: Color,
    parts: SceneParts,
    level: Int,
    shown: Float,
) {
    when (motion) {
        GiftMotion.DRIVE -> speedStreaks(parts.motes, p, t, shown, rightward = giftId != "private_jet")
        GiftMotion.LAUNCH -> smokeAndFlame(parts.motes, p, t, c, accent)
        GiftMotion.BLOOM -> petalSpiral(parts.motes, p, home, accent, level)
        GiftMotion.BURST -> fireworks(parts.rockets, parts.sparks, p, level)
        GiftMotion.FLOAT -> bokeh(parts.motes, t, shown)
        GiftMotion.STOMP -> dustRings(p, home, accent)
        GiftMotion.BEAT -> pulseRings(t, c, accent, shown, level)
        GiftMotion.STEAM -> wisps(parts.motes, t, c, shown)
        GiftMotion.SPIN -> swirlArcs(t, c, accent, shown, level)
        GiftMotion.FLASH -> irisLines(p, home, accent)
        GiftMotion.SUNRISE -> sunBeams(t, home, shown)
        GiftMotion.SHINE, GiftMotion.GLOW, GiftMotion.WIGGLE, GiftMotion.FLICKER, GiftMotion.NONE ->
            sparkBurst(home, size.minDimension, parts.sparks, seg(p, 0.14f, 0.60f))
    }
}

private fun DrawScope.speedStreaks(motes: List<Mote>, p: Float, t: Float, shown: Float, rightward: Boolean) {
    // Strongest while the gift is moving in and out.
    val rush = maxOf(1f - seg(p, 0.05f, 0.25f), seg(p, 0.78f, 0.95f)) * 0.7f + 0.3f
    motes.forEach { m ->
        val len = size.width * (0.10f + m.r * 0.25f)
        val travel = ((m.phase + t * 1.6f * m.speed) % 1f) * (size.width + len)
        val x = if (rightward) travel - len else size.width - travel + len
        val y = size.height * (0.15f + m.y * 0.6f)
        drawLine(
            Color.White.copy(alpha = 0.35f * rush * shown * (0.4f + m.r)),
            Offset(x, y), Offset(x + if (rightward) len else -len, y),
            strokeWidth = (1f + m.r * 2f) * density,
        )
    }
}

private fun DrawScope.smokeAndFlame(motes: List<Mote>, p: Float, t: Float, c: Offset, accent: Color) {
    val active = seg(p, 0.40f, 0.48f)
    if (active <= 0f) return
    val blast = seg(p, 0.70f, 1f)
    val base = Offset(c.x, c.y + size.minDimension * 0.18f)
    // Smoke rolls out sideways at the pad, then trails the rocket.
    motes.take(14).forEachIndexed { i, m ->
        val life = ((t * 0.9f + m.phase) % 1f)
        val dir = if (i % 2 == 0) -1f else 1f
        val x = base.x + dir * life * size.width * 0.35f * m.speed
        val y = base.y + life * size.height * 0.05f + blast * size.height * 0.4f * m.r
        drawCircle(Color(0xFFD6D3E0).copy(alpha = 0.35f * (1f - life) * active), size.minDimension * (0.04f + life * 0.08f), Offset(x, y))
    }
    val flicker = 0.85f + 0.15f * sin(t * 50f)
    val flameLen = size.minDimension * (0.10f + 0.25f * blast) * flicker
    val flame = Path().apply {
        moveTo(base.x - size.minDimension * 0.05f, base.y)
        lineTo(base.x, base.y + flameLen)
        lineTo(base.x + size.minDimension * 0.05f, base.y)
        close()
    }
    drawPath(flame, Brush.verticalGradient(listOf(Color(0xFFFFF4C2), Color(0xFFFF8A3D), accent.copy(alpha = 0f)), startY = base.y, endY = base.y + flameLen), alpha = active)
}

private fun DrawScope.petalSpiral(motes: List<Mote>, p: Float, home: Offset, accent: Color, level: Int) {
    val open = seg(p, 0.08f, 0.85f)
    if (open <= 0f) return
    val count = (10 + level * 4).coerceAtMost(motes.size)
    for (i in 0 until count) {
        val m = motes[i]
        val a = m.angle + open * 4f + i * 0.4f
        val d = size.minDimension * (0.08f + 0.55f * easeOut(open) * m.speed * 0.7f)
        val at = Offset(home.x + cos(a) * d, home.y + sin(a) * d + open * open * size.height * 0.1f)
        val alpha = (1f - seg(open, 0.6f, 1f))
        rotate(a * 57.3f, pivot = at) {
            drawOval(
                lerpColor(accent, Color(0xFFFFC2D6), m.r).copy(alpha = 0.85f * alpha),
                topLeft = Offset(at.x - 9f * density, at.y - 4f * density),
                size = Size(18f * density, 8f * density),
            )
        }
    }
}

private fun DrawScope.fireworks(rockets: List<Rocket>, sparks: List<Mote>, p: Float, level: Int) {
    rockets.forEach { r ->
        val rise = seg(p, r.start, r.start + 0.12f)
        val boom = seg(p, r.start + 0.12f, r.start + 0.45f)
        if (rise <= 0f) return@forEach
        val x = r.x * size.width
        val peakY = r.peak * size.height
        if (boom <= 0f) {
            val y = size.height - (size.height - peakY) * easeOut(rise)
            drawLine(r.color.copy(alpha = 0.8f), Offset(x, y), Offset(x, y + 40f * density), strokeWidth = 3f * density)
            drawCircle(Color.White, 3f * density, Offset(x, y))
        } else if (boom < 1f) {
            val reach = size.minDimension * (0.16f + 0.03f * level) * easeOut(boom)
            val n = 18 + level * 3
            for (i in 0 until n) {
                val a = i * TAU / n + (sparks.getOrNull(i)?.phase ?: 0f) * 0.2f
                val at = Offset(x + cos(a) * reach, peakY + sin(a) * reach + boom * boom * size.height * 0.08f)
                val tail = Offset(x + cos(a) * reach * 0.82f, peakY + sin(a) * reach * 0.82f + boom * boom * size.height * 0.08f)
                drawLine(r.color.copy(alpha = 1f - boom), tail, at, strokeWidth = 2.5f * density)
                drawCircle(Color.White.copy(alpha = (1f - boom) * 0.9f), 1.8f * density, at)
            }
        }
    }
}

private fun DrawScope.bokeh(motes: List<Mote>, t: Float, shown: Float) {
    motes.forEach { m ->
        val y = (((m.y - t * 0.08f * m.speed) % 1f) + 1f) % 1f * size.height
        val x = (m.x + sin(t * 0.8f + m.phase * TAU) * 0.03f) * size.width
        val r = size.minDimension * (0.015f + m.r * 0.04f)
        drawCircle(m.color.copy(alpha = 0.18f * shown), r, Offset(x, y))
    }
}

private fun DrawScope.dustRings(p: Float, home: Offset, accent: Color) {
    val land = seg(p, 0.04f, 0.34f)
    val ground = Offset(home.x, home.y + size.minDimension * 0.22f)
    StompHits.forEachIndexed { i, hit ->
        val local = ((land - hit) / 0.5f) + if (land >= 1f) (p - 0.34f) * 1.5f else 0f
        if (local <= 0f || local >= 1f) return@forEachIndexed
        val w = size.width * (0.25f + 0.6f * easeOut(local)) * (1f - 0.2f * i)
        drawOval(
            lerpColor(Color(0xFFD6C7A1), accent, 0.3f).copy(alpha = 0.6f * (1f - local)),
            topLeft = Offset(ground.x - w / 2f, ground.y - w * 0.08f),
            size = Size(w, w * 0.16f),
            style = Stroke(width = 5f * density * (1f - local) + 1f),
        )
    }
}

private fun DrawScope.pulseRings(t: Float, c: Offset, accent: Color, shown: Float, level: Int) {
    for (i in 0 until 2 + level / 2) {
        val local = ((t * 1.1f) + i * 0.33f) % 1f
        drawCircle(
            accent.copy(alpha = 0.55f * (1f - local) * shown),
            radius = size.minDimension * (0.12f + 0.4f * local),
            center = c,
            style = Stroke(width = 4f * density * (1f - local) + 1f),
        )
    }
}

private fun DrawScope.wisps(motes: List<Mote>, t: Float, c: Offset, shown: Float) {
    motes.take(6).forEachIndexed { i, m ->
        val life = (t * 0.6f + m.phase) % 1f
        val x0 = c.x + (i - 2.5f) * size.minDimension * 0.04f
        val y0 = c.y - size.minDimension * 0.12f - life * size.height * 0.18f
        val path = Path().apply {
            moveTo(x0, y0)
            cubicTo(
                x0 + 20f * density, y0 - 25f * density,
                x0 - 20f * density, y0 - 50f * density,
                x0 + sin(t * 2f + i) * 12f * density, y0 - 75f * density,
            )
        }
        drawPath(path, Color.White.copy(alpha = 0.35f * (1f - life) * shown), style = Stroke(width = 4f * density))
    }
}

private fun DrawScope.swirlArcs(t: Float, c: Offset, accent: Color, shown: Float, level: Int) {
    for (i in 0 until 3 + level) {
        val r = size.minDimension * (0.16f + i * 0.05f)
        drawArc(
            color = (if (i % 2 == 0) accent else Color.White).copy(alpha = 0.5f * shown),
            startAngle = t * (220f + i * 40f) + i * 60f,
            sweepAngle = 70f,
            useCenter = false,
            topLeft = Offset(c.x - r, c.y - r),
            size = Size(r * 2f, r * 2f),
            style = Stroke(width = 3f * density),
        )
    }
}

private fun DrawScope.irisLines(p: Float, home: Offset, accent: Color) {
    val local = seg(p, 0.10f, 0.40f)
    if (local <= 0f || local >= 1f) return
    for (i in 0 until 24) {
        val a = i * TAU / 24f
        val inner = size.minDimension * (0.2f + 0.3f * local)
        val outer = inner + size.minDimension * 0.25f * (1f - local)
        drawLine(
            (if (i % 2 == 0) Color.White else accent).copy(alpha = 0.7f * (1f - local)),
            Offset(home.x + cos(a) * inner, home.y + sin(a) * inner),
            Offset(home.x + cos(a) * outer, home.y + sin(a) * outer),
            strokeWidth = 3f * density,
        )
    }
}

private fun DrawScope.sunBeams(t: Float, home: Offset, shown: Float) {
    showcaseRays(home, size.minDimension, t * 8f, Color(0xFFFFE6A8), 0.3f * shown)
}

// ---------------------------------------------------------------------------------------------------------------
// In front of the gift

private fun DrawScope.front(
    motion: GiftMotion,
    p: Float,
    t: Float,
    c: Offset,
    giftPx: Float,
    accent: Color,
    parts: SceneParts,
    level: Int,
) {
    when (motion) {
        GiftMotion.SHINE -> {
            // A glint sweeps across the gift twice, with twinkles around it.
            for (pass in 0 until 2) {
                val local = seg(p, 0.22f + pass * 0.25f, 0.36f + pass * 0.25f)
                if (local > 0f && local < 1f) {
                    val x = c.x - giftPx * 0.6f + local * giftPx * 1.2f
                    rotate(25f, pivot = c) {
                        drawRect(
                            Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.55f), Color.Transparent), startX = x - giftPx * 0.08f, endX = x + giftPx * 0.08f),
                            topLeft = Offset(x - giftPx * 0.08f, c.y - giftPx * 0.6f),
                            size = Size(giftPx * 0.16f, giftPx * 1.2f),
                        )
                    }
                }
            }
            twinkles(parts.motes, t, c, giftPx, level)
        }
        GiftMotion.FLASH -> {
            // Three camera flashes.
            for (i in 0 until 3) {
                val f = (1f - abs(p - (0.22f + i * 0.12f)) / 0.03f).coerceIn(0f, 1f)
                if (f > 0f) drawRect(Color.White.copy(alpha = 0.55f * f))
            }
        }
        GiftMotion.WIGGLE, GiftMotion.FLICKER -> sceneConfetti(parts.motes, p, t, accent)
        GiftMotion.GLOW -> twinkles(parts.motes, t, c, giftPx, level)
        else -> Unit
    }
}

private fun DrawScope.twinkles(motes: List<Mote>, t: Float, c: Offset, giftPx: Float, level: Int) {
    motes.take(6 + level * 2).forEach { m ->
        val a = m.angle
        val d = giftPx * (0.45f + m.r * 0.4f)
        val at = Offset(c.x + cos(a) * d, c.y + sin(a) * d)
        val tw = abs(sin(t * 4f * m.speed + m.phase * TAU))
        val r = (4f + 6f * tw) * density
        drawLine(Color.White.copy(alpha = tw), Offset(at.x - r, at.y), Offset(at.x + r, at.y), strokeWidth = 1.6f * density)
        drawLine(Color.White.copy(alpha = tw), Offset(at.x, at.y - r), Offset(at.x, at.y + r), strokeWidth = 1.6f * density)
    }
}

private fun DrawScope.sceneConfetti(motes: List<Mote>, p: Float, t: Float, accent: Color) {
    val fall = seg(p, 0.10f, 0.95f)
    if (fall <= 0f) return
    motes.forEach { m ->
        val y = -20f * density + (fall * m.speed * 1.2f + m.phase * 0.2f) * (size.height * 0.9f)
        if (y > size.height) return@forEach
        val x = (m.x + sin(t * 3f + m.phase * TAU) * 0.03f) * size.width
        val spin = t * 360f * m.speed + m.angle * 57.3f
        withTransform({ rotate(spin, pivot = Offset(x, y)) }) {
            drawRect(
                (if (m.glyph % 3 == 0) accent else m.color).copy(alpha = 1f - seg(fall, 0.85f, 1f)),
                topLeft = Offset(x - 4f * density, y - 2f * density),
                size = Size(8f * density, 4f * density * (0.5f + 0.5f * abs(cos(t * 6f + m.phase * TAU)))),
            )
        }
    }
}

/** Drawn particles (hearts, stars, petals and so on); how they move depends on the scene. */
private fun DrawScope.shapeParticles(
    motion: GiftMotion,
    p: Float,
    c: Offset,
    shapes: List<ParticleShape>,
    motes: List<Mote>,
    level: Int,
) {
    if (shapes.isEmpty()) return
    val span = size.minDimension
    val radius = 11.dp.toPx()
    motes.forEachIndexed { i, m ->
        val shape = shapes[m.glyph % shapes.size]
        val at: Offset
        val alpha: Float
        var scale = 0.7f + m.r * 0.6f
        var turn = 0f
        when (motion) {
            GiftMotion.BLOOM -> {
                val local = seg(p, 0.12f + m.phase * 0.2f, 0.85f)
                val a = m.angle + local * 5f
                val d = span * 0.5f * easeOut(local)
                at = Offset(c.x + cos(a) * d, c.y + sin(a) * d)
                alpha = backPulse(1f - local)
                turn = local * 200f
            }
            GiftMotion.WIGGLE, GiftMotion.FLICKER -> {
                val local = seg(p, 0.10f + m.phase * 0.3f, 0.95f)
                at = Offset(m.x * size.width, -30f + local * size.height * 0.8f * m.speed)
                alpha = 1f - seg(local, 0.8f, 1f)
                turn = local * 180f * (if (i % 2 == 0) 1f else -1f)
            }
            GiftMotion.SPIN -> {
                val local = seg(p, 0.10f, 0.90f)
                val a = m.angle + local * TAU * 1.5f
                val d = span * (0.26f + 0.1f * m.r)
                at = Offset(c.x + cos(a) * d, c.y + sin(a) * d)
                alpha = fadeInOut(local, 0f, 0.8f, 1f)
            }
            GiftMotion.STOMP -> {
                val hit = StompHits[i % StompHits.size]
                val local = ((seg(p, 0.04f, 0.34f) - hit) / 0.4f).coerceIn(0f, 1f) + seg(p, 0.34f, 0.7f) * 0.5f
                val dir = if (i % 2 == 0) -1f else 1f
                at = Offset(c.x + dir * span * 0.45f * easeOut(local.coerceAtMost(1f)), c.y + span * 0.2f - local * span * 0.05f)
                alpha = if (local <= 0f) 0f else 1f - local.coerceAtMost(1f)
                scale *= 1f + local
            }
            GiftMotion.SUNRISE -> {
                val local = seg(p, 0.25f + m.phase * 0.25f, 0.95f)
                at = Offset(-40f + local * (size.width + 80f), size.height * (0.15f + m.y * 0.3f) + sin(local * 12f) * 10f)
                alpha = fadeInOut(local, 0f, 0.85f, 1f)
            }
            GiftMotion.DRIVE, GiftMotion.LAUNCH -> {
                val life = ((p * 4f + m.phase) % 1f)
                val back = if (motion == GiftMotion.LAUNCH) Offset(0f, 1f) else Offset(1f, 0f)
                at = Offset(c.x + back.x * life * span * 0.4f, c.y + back.y * life * span * 0.4f + (m.y - 0.5f) * span * 0.15f)
                alpha = (1f - life) * seg(p, 0.12f, 0.2f)
                scale *= 1f - 0.5f * life
            }
            GiftMotion.BURST, GiftMotion.FLASH, GiftMotion.SHINE, GiftMotion.NONE -> {
                val local = seg(p, 0.14f + m.phase * 0.15f, 0.75f)
                val d = span * (0.2f + 0.4f * m.speed / 1.5f) * easeOut(local)
                at = Offset(c.x + cos(m.angle) * d, c.y + sin(m.angle) * d + local * local * span * 0.15f)
                alpha = backPulse(1f - local)
                turn = local * 120f
            }
            else -> {
                // Rise and fade from the gift: hearts, notes, steam, bubbles.
                val life = ((p * (1.2f + 0.2f * level) + m.phase) % 1f)
                val started = seg(p, 0.15f, 0.22f) * (1f - seg(p, 0.85f, 0.98f))
                at = Offset(c.x + (m.x - 0.5f) * span * 0.5f + sin(life * 8f + m.phase * TAU) * 14f * density, c.y - life * span * 0.6f)
                alpha = started * (1f - life)
            }
        }
        if (alpha <= 0.01f) return@forEachIndexed
        withTransform({
            translate(at.x, at.y)
            rotate(turn, pivot = Offset.Zero)
            scale(scale, scale, pivot = Offset.Zero)
        }) {
            particleShape(shape, radius, m.color, alpha)
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Shared pieces

private fun lerpColor(a: Color, b: Color, f: Float): Color = Color(
    red = a.red + (b.red - a.red) * f,
    green = a.green + (b.green - a.green) * f,
    blue = a.blue + (b.blue - a.blue) * f,
    alpha = a.alpha + (b.alpha - a.alpha) * f,
)

private fun DrawScope.showcaseRays(c: Offset, r: Float, degrees: Float, accent: Color, alpha: Float) {
    if (alpha <= 0f) return
    val tint = lerpColor(accent, Color.White, 0.6f)
    val brush = Brush.radialGradient(listOf(tint.copy(alpha = alpha.coerceIn(0f, 1f)), Color.Transparent), center = c, radius = r)
    rotate(degrees, pivot = c) {
        for (i in 0 until 16) {
            val a0 = i * TAU / 16f
            val a1 = a0 + TAU / 48f
            val path = Path().apply {
                moveTo(c.x, c.y)
                lineTo(c.x + r * cos(a0), c.y + r * sin(a0))
                lineTo(c.x + r * cos(a1), c.y + r * sin(a1))
                close()
            }
            drawPath(path, brush)
        }
    }
}

private fun DrawScope.shockRing(c: Offset, span: Float, local: Float, color: Color) {
    if (local <= 0f || local >= 1f) return
    val eased = easeOut(local)
    drawCircle(
        color.copy(alpha = 0.7f * (1f - local)),
        radius = span * 0.65f * eased,
        center = c,
        style = Stroke(width = span * 0.02f * (1f - local) + 1f),
    )
}

private fun DrawScope.sparkBurst(c: Offset, span: Float, sparks: List<Mote>, local: Float) {
    if (local <= 0f || local >= 1f) return
    val travel = easeOut(local)
    sparks.forEach { s ->
        val d = span * 0.5f * (s.speed / 1.5f) * travel
        val at = Offset(c.x + cos(s.angle) * d, c.y + sin(s.angle) * d + span * 0.15f * local * local)
        val tint = s.color.copy(alpha = (1f - local).coerceIn(0f, 1f))
        val r = span * (0.006f + s.r * 0.009f) * (1f - 0.4f * local)
        if (s.glyph % 3 == 0) {
            drawLine(tint, Offset(at.x - r * 2f, at.y), Offset(at.x + r * 2f, at.y), strokeWidth = r * 0.7f)
            drawLine(tint, Offset(at.x, at.y - r * 2f), Offset(at.x, at.y + r * 2f), strokeWidth = r * 0.7f)
        } else {
            drawCircle(tint, r, at)
        }
    }
}

private fun DrawScope.glitterRain(glitter: List<Mote>, p: Float) {
    glitter.forEach { g ->
        val delay = 0.18f + g.phase * 0.45f
        val local = ((p - delay) / 0.45f).coerceIn(0f, 1f)
        if (local <= 0f || local >= 1f) return@forEach
        val x = (g.x + sin(local * 9f + g.x * 10f) * 0.03f) * size.width
        val y = -20f + local * (0.6f + g.speed * 0.4f) * (size.height + 40f)
        val twinkle = 0.5f + 0.5f * sin(local * 30f + g.x * 50f)
        drawCircle(g.color.copy(alpha = (1f - local) * twinkle), (1.5f + g.r * 3f) * density, Offset(x, y))
    }
}
