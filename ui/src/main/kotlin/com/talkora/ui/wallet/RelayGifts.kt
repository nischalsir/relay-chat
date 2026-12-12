package com.talkora.ui.wallet

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.talkora.core.contracts.GiftItem
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * How a gift moves. Every gift in the catalogue has a motion of its own; NONE is kept only so an unknown value from
 * the server still draws.
 */
enum class GiftMotion { NONE, WIGGLE, BLOOM, FLOAT, FLICKER, BEAT, SHINE, DRIVE, LAUNCH, GLOW, SUNRISE, SPIN, STEAM, FLASH, BURST, STOMP;

    companion object {
        /** The server's animation name ("bloom", "launch") to a motion. */
        fun fromKey(key: String?): GiftMotion? = entries.firstOrNull { it.name.equals(key, ignoreCase = true) }
    }
}

data class RelayGift(
    val id: String,
    val name: String,
    val emoji: String,
    val stars: Long,
    val accent: Color,
    val motion: GiftMotion,
    val category: GiftCategory,
    /** No longer sold. Still drawn, so older gift messages look right. */
    val retired: Boolean = false,
) {
    val animated: Boolean get() = motion != GiftMotion.NONE

    val tier: GiftTier get() = GiftTier.of(stars)

    /** Premium gifts and up get light rays behind them and a burst when they arrive in chat. */
    val premium: Boolean get() = tier >= GiftTier.PREMIUM
}

/**
 * Relay's gifts: 50 on sale from 1 Star to 5,000 Stars, in seven categories and six tiers, plus two retired ones
 * that older chats still show. Every gift moves. The server's gift_catalog (migrations v71 and v73) holds the same
 * ids and prices and is what actually charges the sender; this list only says how each gift looks.
 */
object RelayGifts {
    val all: List<RelayGift> = listOf(
        RelayGift("little_heart", "Little Heart", "❤️", 1L, Color(0xFFF43F5E), GiftMotion.BEAT, GiftCategory.LOVE),
        RelayGift("high_five", "High Five", "🙌", 1L, Color(0xFFF59E0B), GiftMotion.WIGGLE, GiftCategory.SPECIAL, retired = true),
        RelayGift("thumbs_up", "Thumbs Up", "👍", 1L, Color(0xFF3B82F6), GiftMotion.WIGGLE, GiftCategory.SPECIAL, retired = true),
        RelayGift("heartbeat", "Heartbeat", "💓", 1L, Color(0xFFEC4899), GiftMotion.BEAT, GiftCategory.LOVE),
        RelayGift("chiya", "Chiya", "🍵", 5L, Color(0xFFB45309), GiftMotion.STEAM, GiftCategory.SPECIAL),
        RelayGift("momo", "Momo", "🥟", 5L, Color(0xFFD97706), GiftMotion.STEAM, GiftCategory.SPECIAL),
        RelayGift("candy", "Candy", "🍬", 5L, Color(0xFFF472B6), GiftMotion.WIGGLE, GiftCategory.CELEBRATION),
        RelayGift("hello_wave", "Hello Wave", "👋", 5L, Color(0xFFFBBF24), GiftMotion.WIGGLE, GiftCategory.SPECIAL),
        RelayGift("lollipop", "Lollipop", "🍭", 10L, Color(0xFFEC4899), GiftMotion.SPIN, GiftCategory.CELEBRATION),
        RelayGift("ice_cream", "Ice Cream", "🍦", 10L, Color(0xFFF9A8D4), GiftMotion.WIGGLE, GiftCategory.CELEBRATION),
        RelayGift("cookie", "Cookie", "🍪", 10L, Color(0xFFA16207), GiftMotion.SPIN, GiftCategory.CELEBRATION),
        RelayGift("butterfly", "Butterfly", "🦋", 10L, Color(0xFF3B82F6), GiftMotion.FLOAT, GiftCategory.NATURE),
        RelayGift("sunflower", "Sunflower", "🌻", 20L, Color(0xFFEAB308), GiftMotion.BLOOM, GiftCategory.NATURE),
        RelayGift("donut", "Donut", "🍩", 20L, Color(0xFFDB2777), GiftMotion.SPIN, GiftCategory.CELEBRATION),
        RelayGift("kitty", "Kitty", "🐱", 20L, Color(0xFFF59E0B), GiftMotion.WIGGLE, GiftCategory.ANIMALS),
        RelayGift("blown_kiss", "Blown Kiss", "😘", 20L, Color(0xFFF43F5E), GiftMotion.FLOAT, GiftCategory.LOVE),
        RelayGift("teddy", "Teddy", "🧸", 30L, Color(0xFFC2410C), GiftMotion.BEAT, GiftCategory.LOVE),
        RelayGift("puppy", "Puppy", "🐶", 30L, Color(0xFFA16207), GiftMotion.WIGGLE, GiftCategory.ANIMALS),
        RelayGift("rainbow", "Rainbow", "🌈", 30L, Color(0xFF8B5CF6), GiftMotion.GLOW, GiftCategory.NATURE),
        RelayGift("bouquet", "Bouquet", "💐", 50L, Color(0xFFEC4899), GiftMotion.BLOOM, GiftCategory.LOVE),
        RelayGift("gift_box", "Gift Box", "🎁", 50L, Color(0xFFEF4444), GiftMotion.WIGGLE, GiftCategory.CELEBRATION),
        RelayGift("blooming_rose", "Blooming Rose", "🌹", 50L, Color(0xFFE11D48), GiftMotion.BLOOM, GiftCategory.LOVE),
        RelayGift("sky_lantern", "Sky Lantern", "🏮", 50L, Color(0xFFF97316), GiftMotion.FLOAT, GiftCategory.SPECIAL),
        RelayGift("headphones", "Headphones", "🎧", 99L, Color(0xFF6366F1), GiftMotion.BEAT, GiftCategory.LUXURY),
        RelayGift("trophy", "Trophy", "🏆", 99L, Color(0xFFEAB308), GiftMotion.SHINE, GiftCategory.CELEBRATION),
        RelayGift("balloons", "Balloons", "🎈", 99L, Color(0xFFEF4444), GiftMotion.FLOAT, GiftCategory.CELEBRATION),
        RelayGift("dancing_star", "Dancing Star", "🌟", 99L, Color(0xFFF59E0B), GiftMotion.SHINE, GiftCategory.FANTASY),
        RelayGift("guitar", "Guitar", "🎸", 199L, Color(0xFFDC2626), GiftMotion.BEAT, GiftCategory.SPECIAL),
        RelayGift("camera", "Camera", "📸", 199L, Color(0xFF64748B), GiftMotion.FLASH, GiftCategory.LUXURY),
        RelayGift("party_cake", "Party Cake", "🎂", 199L, Color(0xFFA855F7), GiftMotion.FLICKER, GiftCategory.CELEBRATION),
        RelayGift("party_popper", "Party Popper", "🎉", 199L, Color(0xFFF59E0B), GiftMotion.BURST, GiftCategory.CELEBRATION),
        RelayGift("rhino", "Rhino", "🦏", 299L, Color(0xFF78716C), GiftMotion.STOMP, GiftCategory.ANIMALS),
        RelayGift("madal", "Madal", "🥁", 299L, Color(0xFFD97706), GiftMotion.BEAT, GiftCategory.SPECIAL),
        RelayGift("peacock", "Peacock", "🦚", 299L, Color(0xFF0D9488), GiftMotion.BLOOM, GiftCategory.ANIMALS),
        RelayGift("treasure", "Treasure", "💰", 499L, Color(0xFFCA8A04), GiftMotion.SHINE, GiftCategory.LUXURY),
        RelayGift("royal_crown", "Royal Crown", "👑", 499L, Color(0xFFEAB308), GiftMotion.SHINE, GiftCategory.LUXURY),
        RelayGift("unicorn", "Unicorn", "🦄", 499L, Color(0xFFD946EF), GiftMotion.FLOAT, GiftCategory.FANTASY),
        RelayGift("diamond_ring", "Diamond Ring", "💍", 999L, Color(0xFF0EA5E9), GiftMotion.SHINE, GiftCategory.LOVE),
        RelayGift("love_letter", "Love Letter", "💌", 999L, Color(0xFFF43F5E), GiftMotion.FLOAT, GiftCategory.LOVE),
        RelayGift("fireworks", "Fireworks", "🎆", 999L, Color(0xFF6366F1), GiftMotion.BURST, GiftCategory.CELEBRATION),
        RelayGift("sports_car", "Sports Car", "🏎️", 1499L, Color(0xFFDC2626), GiftMotion.DRIVE, GiftCategory.LUXURY),
        RelayGift("motorbike", "Motorbike", "🏍️", 1499L, Color(0xFFF97316), GiftMotion.DRIVE, GiftCategory.LUXURY),
        RelayGift("yacht", "Yacht", "🛥️", 1499L, Color(0xFF0284C7), GiftMotion.DRIVE, GiftCategory.LUXURY),
        RelayGift("moon_rocket", "Moon Rocket", "🚀", 1999L, Color(0xFF6366F1), GiftMotion.LAUNCH, GiftCategory.FANTASY),
        RelayGift("helicopter", "Helicopter", "🚁", 1999L, Color(0xFF16A34A), GiftMotion.FLOAT, GiftCategory.LUXURY),
        RelayGift("private_jet", "Private Jet", "✈️", 1999L, Color(0xFF0EA5E9), GiftMotion.DRIVE, GiftCategory.LUXURY),
        RelayGift("dream_castle", "Dream Castle", "🏰", 2999L, Color(0xFF8B5CF6), GiftMotion.GLOW, GiftCategory.FANTASY),
        RelayGift("flying_dragon", "Flying Dragon", "🐉", 2999L, Color(0xFF16A34A), GiftMotion.FLOAT, GiftCategory.FANTASY),
        RelayGift("royal_elephant", "Royal Elephant", "🐘", 2999L, Color(0xFFCA8A04), GiftMotion.STOMP, GiftCategory.ANIMALS),
        RelayGift("himalaya_sunrise", "Himalaya Sunrise", "🏔️", 5000L, Color(0xFFF97316), GiftMotion.SUNRISE, GiftCategory.NATURE),
        RelayGift("milky_way", "Milky Way", "🌌", 5000L, Color(0xFF7C3AED), GiftMotion.GLOW, GiftCategory.FANTASY),
        RelayGift("crown_jewels", "Crown Jewels", "💎", 5000L, Color(0xFF06B6D4), GiftMotion.SHINE, GiftCategory.LUXURY),
    )

    fun byId(id: String): RelayGift? = all.firstOrNull { it.id == id }

    /** What the app shows before the server's list has loaded: the gifts on sale. */
    fun catalog(): List<GiftItem> = all.filterNot { it.retired }.map {
        GiftItem(
            id = it.id, name = it.name, emoji = it.emoji, stars = it.stars, accentHex = hex(it.accent),
            tier = it.tier.key, category = it.category.key, animation = it.motion.name.lowercase(),
        )
    }

    private fun hex(c: Color): String = String.format(Locale.US, "#%06X", c.toArgb() and 0xFFFFFF)
}

/** "1", "999", "1,499", "5,000". */
fun giftPrice(stars: Long): String = NumberFormat.getIntegerInstance(Locale.US).format(stars)

/** "1 Star", "50 Stars". */
fun giftStars(stars: Long): String = "${giftPrice(stars)} ${if (stars == 1L) "Star" else "Stars"}"

/**
 * Draws any gift id: one of the current gifts, one of the old Star stickers (still in older chats), or, for an id
 * this version doesn't know, its emoji with a glow.
 */
@Composable
fun GiftVisual(
    id: String,
    emoji: String,
    accentHex: String,
    size: Dp,
    modifier: Modifier = Modifier,
    celebrate: Boolean = false,
    celebrationKey: String? = null,
    thumbnail: Boolean = false,
    artKey: String? = null,
) {
    // Finished Lottie art wins wherever the app has it (see GiftAssets). Thumbnails show its first frame.
    val lottie = rememberGiftLottie(id, artKey)
    if (lottie != null) {
        LottieGift(path = lottie, size = size, modifier = modifier, still = thumbnail || rememberReducedMotion())
        return
    }
    val gift = remember(id) { RelayGifts.byId(id) }
    val oldSticker = remember(id) { if (gift == null) RelayStarSticker.byId(id) else null }
    when {
        gift != null && thumbnail -> GiftThumb(gift = gift, size = size, modifier = modifier)
        gift != null -> GiftArt(gift = gift, size = size, modifier = modifier, celebrate = celebrate, celebrationKey = celebrationKey)
        oldSticker != null -> AnimatedStarSticker(spec = oldSticker, size = size, modifier = modifier)
        else -> {
            val accent = remember(accentHex) {
                runCatching { Color(android.graphics.Color.parseColor(accentHex)) }.getOrDefault(StarGold)
            }
            AnimatedGiftArt(emoji = emoji, accent = accent, size = size, modifier = modifier)
        }
    }
}

/** The price under a gift: a small gold Star coin and the number. */
@Composable
fun GiftPriceTag(stars: Long, fontSize: TextUnit = 11.sp, color: Color = StarGoldDeep, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        StarCoin(size = (fontSize.value + 2f).dp)
        Text(
            text = giftPrice(stars),
            style = TextStyle(fontSize = fontSize, fontWeight = FontWeight.Bold, color = color),
        )
    }
}

/** A gold coin with a star on it, the currency mark for gifts. */
@Composable
fun StarCoin(size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension
        val c = Offset(this.size.width / 2f, this.size.height / 2f)
        drawCircle(Brush.linearGradient(listOf(Color(0xFFFFE08A), Color(0xFFF59E0B), Color(0xFFB45309)), start = Offset.Zero, end = Offset(s, s)), s / 2f, c)
        drawCircle(Color(0xFFFFF3C4).copy(alpha = 0.7f), s * 0.38f, c, style = Stroke(width = s * 0.06f))
        drawPath(starShape(c, s * 0.28f, s * 0.12f), Color(0xFFFFFBEB))
    }
}

/**
 * One gift. The cheaper ones are a still, die-cut sticker; from Blooming Rose up each has its own motion, and the
 * biggest ones stand in front of turning light rays. With [celebrate], a burst of confetti plays once when the gift
 * first appears (keyed by [celebrationKey], so scrolling back doesn't replay it).
 *
 * The motion is read only while drawing, never while composing, so a grid full of moving gifts redraws each frame
 * without rebuilding anything. Small tiles (under 80 dp, as in the gift tray) skip the light rays.
 */
@Composable
fun GiftArt(
    gift: RelayGift,
    size: Dp,
    modifier: Modifier = Modifier,
    celebrate: Boolean = false,
    celebrationKey: String? = null,
) {
    // With Android's animations turned off, gifts hold still.
    if (!gift.animated || rememberReducedMotion()) {
        StillGift(gift, size, modifier)
        return
    }
    val compact = size < 80.dp
    val transition = rememberInfiniteTransition(label = "gift_${gift.id}")
    val phase = transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(periodOf(gift.motion), easing = LinearEasing), RepeatMode.Restart),
        label = "giftPhase",
    )
    val rays = transition.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Restart),
        label = "giftRays",
    )
    val shine = transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
        label = "giftShine",
    )

    var played by rememberSaveable(celebrationKey) { mutableStateOf(!celebrate) }
    val burst = remember { Animatable(if (played) 1f else 0f) }
    LaunchedEffect(celebrationKey, played) {
        if (!played) {
            burst.animateTo(1f, tween(1600, easing = FastOutSlowInEasing))
            played = true
        }
    }
    val boxPx = with(LocalDensity.current) { size.toPx() }

    Box(
        modifier = modifier
            .size(size)
            .drawWithCache {
                // Built once per size, not on every frame.
                val s = this.size.minDimension
                val c = Offset(this.size.width / 2f, this.size.height / 2f)
                val halo = Brush.radialGradient(
                    listOf(gift.accent.copy(alpha = 0.42f), gift.accent.copy(alpha = 0.12f), Color.Transparent),
                    center = c, radius = s * 0.48f,
                )
                onDrawWithContent {
                    val t = phase.value
                    val wave = sin(t * 2 * PI).toFloat()
                    if (gift.premium && !compact) lightRays(c, s, rays.value, gift.accent)
                    drawCircle(halo, radius = s * (0.44f + 0.03f * wave), center = c)
                    backdrop(gift, c, s, t)
                    val b = burst.value
                    if (b < 1f) confetti(c, s, b, gift.accent)
                    drawContent()
                    foreground(gift, c, s, t, compact)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = gift.emoji,
            fontSize = (size.value * 0.50f).sp,
            modifier = Modifier
                .graphicsLayer {
                    val pose = poseOf(gift.motion, phase.value)
                    translationX = pose.dx * boxPx
                    translationY = pose.dy * boxPx
                    // Pops a little larger while the arrival burst plays.
                    val pop = pose.scale * (1f + 0.25f * (1f - burst.value).coerceIn(0f, 1f))
                    scaleX = pop
                    scaleY = pop
                    rotationZ = pose.turn
                    // Its own layer, so the shine below lands only on the gift, not around it.
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                .drawWithContent {
                    drawContent()
                    if (!compact) {
                        // A band of light sweeps across the gift, then rests.
                        val sweep = shine.value
                        if (sweep < 0.45f) {
                            val w = this.size.width
                            val x = -w + (sweep / 0.45f) * w * 2.2f
                            drawRect(
                                Brush.linearGradient(
                                    listOf(Color.Transparent, Color.White.copy(alpha = 0.65f), Color.Transparent),
                                    start = Offset(x, 0f), end = Offset(x + w * 0.45f, this.size.height),
                                ),
                                blendMode = BlendMode.SrcAtop,
                            )
                        }
                    }
                },
        )
    }
}

/**
 * A gift as a still picture, for trays and grids. Moving gifts get a glowing gold ring and a small sparkle badge so
 * they stand out from the still ones; nothing here animates, so a whole grid scrolls smoothly.
 */
@Composable
fun GiftThumb(gift: RelayGift, size: Dp, modifier: Modifier = Modifier) {
    if (!gift.animated) {
        StillGift(gift, size, modifier)
        return
    }
    Box(
        modifier = modifier
            .size(size)
            .drawWithCache {
                val s = this.size.minDimension
                val c = Offset(this.size.width / 2f, this.size.height / 2f)
                val halo = Brush.radialGradient(
                    listOf(gift.accent.copy(alpha = 0.55f), gift.accent.copy(alpha = 0.15f), Color.Transparent),
                    center = c, radius = s * 0.50f,
                )
                val ring = Brush.sweepGradient(
                    listOf(Color(0xFFFFE08A), gift.accent, Color(0xFFFFF3C4), Color(0xFFF59E0B), Color(0xFFFFE08A)),
                    center = c,
                )
                val badge = Offset(c.x + s * 0.32f, c.y - s * 0.32f)
                val badgeStar = starShape(badge, s * 0.11f, s * 0.035f, points = 4)
                onDrawWithContent {
                    drawCircle(halo, s * 0.48f, c)
                    drawCircle(ring, s * 0.42f, c, style = Stroke(width = s * 0.045f))
                    drawContent()
                    drawCircle(Color(0xFF1F1300).copy(alpha = 0.35f), s * 0.10f, badge)
                    drawPath(badgeStar, Color(0xFFFFE08A))
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(text = gift.emoji, fontSize = (size.value * 0.46f).sp)
    }
}

@Composable
private fun StillGift(gift: RelayGift, size: Dp, modifier: Modifier) {
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val s = this.size.minDimension
            val c = Offset(this.size.width / 2f, this.size.height / 2f)
            // A die-cut sticker: soft shadow, white rim, a tinted face.
            drawCircle(Color.Black.copy(alpha = 0.10f), s * 0.42f, c + Offset(0f, s * 0.025f))
            drawCircle(Color.White, s * 0.42f, c)
            drawCircle(
                Brush.linearGradient(
                    listOf(gift.accent.copy(alpha = 0.10f), gift.accent.copy(alpha = 0.30f)),
                    start = Offset(c.x - s * 0.4f, c.y - s * 0.4f), end = Offset(c.x + s * 0.4f, c.y + s * 0.4f),
                ),
                s * 0.37f, c,
            )
            drawOval(Color.White.copy(alpha = 0.45f), topLeft = Offset(c.x - s * 0.22f, c.y - s * 0.32f), size = Size(s * 0.30f, s * 0.14f))
        }
        Text(text = gift.emoji, fontSize = (size.value * 0.42f).sp)
    }
}

private data class Pose(val dx: Float, val dy: Float, val scale: Float, val turn: Float)

private fun periodOf(motion: GiftMotion): Int = when (motion) {
    GiftMotion.BEAT -> 900
    GiftMotion.FLICKER -> 1200
    GiftMotion.WIGGLE -> 1100
    GiftMotion.DRIVE -> 2200
    GiftMotion.LAUNCH -> 2400
    GiftMotion.SUNRISE -> 4200
    GiftMotion.SPIN -> 3200
    GiftMotion.STOMP -> 1400
    GiftMotion.FLASH -> 2200
    GiftMotion.BURST -> 1800
    else -> 2600
}

private fun poseOf(motion: GiftMotion, t: Float): Pose {
    val w = sin(t * 2 * PI).toFloat()
    return when (motion) {
        GiftMotion.NONE -> Pose(0f, 0f, 1f, 0f)
        GiftMotion.WIGGLE -> Pose(0f, -0.01f * w, 1f, 14f * w)
        GiftMotion.BLOOM -> Pose(0f, 0f, 0.92f + 0.10f * ((w + 1f) / 2f), 4f * w)
        GiftMotion.FLOAT -> Pose(0.02f * cos(t * 2 * PI).toFloat(), -0.06f * w, 1f, 6f * w)
        GiftMotion.FLICKER -> Pose(0f, 0.01f * w, 1f + 0.02f * w, 0f)
        GiftMotion.BEAT -> {
            val hit = if (t < 0.18f) 1f - t / 0.18f else 0f
            Pose(0f, 0.02f * hit, 1f + 0.14f * hit, 0f)
        }
        GiftMotion.SHINE -> Pose(0f, -0.015f * w, 1f + 0.03f * w, 5f * w)
        GiftMotion.DRIVE -> {
            // Rolls in from the left, pauses in the middle, rolls out to the right.
            val x = when {
                t < 0.35f -> -0.45f + 0.45f * FastOutSlowInEasing.transform(t / 0.35f)
                t < 0.65f -> 0f
                else -> 0.45f * FastOutSlowInEasing.transform((t - 0.65f) / 0.35f)
            }
            Pose(x, 0.005f * w, 1f, if (t in 0.35f..0.65f) 0f else -3f)
        }
        GiftMotion.LAUNCH -> {
            // Shakes on the pad, then lifts off and comes round again.
            val y = if (t < 0.4f) 0.01f * sin(t * 80f) else -0.55f * FastOutSlowInEasing.transform((t - 0.4f) / 0.6f)
            Pose(0f, 0.05f + y, 1f, -45f)
        }
        GiftMotion.GLOW -> Pose(0f, -0.02f * w, 1f + 0.03f * w, 0f)
        GiftMotion.SUNRISE -> Pose(0f, 0.04f, 1.05f, 0f)
        GiftMotion.SPIN -> Pose(0f, -0.015f * w, 1f, 360f * t)
        GiftMotion.STEAM -> Pose(0f, 0.01f * w, 1f + 0.015f * w, 3f * w)
        GiftMotion.FLASH -> {
            // A quick press of the shutter, then rest.
            val press = if (t < 0.12f) sin(t / 0.12f * PI).toFloat() else 0f
            Pose(0f, 0f, 1f - 0.08f * press, -4f * w)
        }
        GiftMotion.BURST -> {
            val pop = if (t < 0.2f) sin(t / 0.2f * PI).toFloat() else 0f
            Pose(0f, -0.02f * pop, 1f + 0.18f * pop, 8f * pop)
        }
        GiftMotion.STOMP -> {
            // Lifts, then lands heavily with a squash.
            val lift = if (t < 0.5f) sin(t / 0.5f * PI).toFloat() else 0f
            val land = if (t in 0.5f..0.65f) sin((t - 0.5f) / 0.15f * PI).toFloat() else 0f
            Pose(0f, -0.06f * lift, 1f - 0.06f * land, 0f)
        }
    }
}

/** What sits behind the emoji. */
private fun DrawScope.backdrop(gift: RelayGift, c: Offset, s: Float, t: Float) {
    when (gift.motion) {
        GiftMotion.SUNRISE -> {
            // The sun climbs from behind the mountain and its rays turn.
            val rise = FastOutSlowInEasing.transform((t * 1.4f).coerceAtMost(1f))
            val sun = Offset(c.x, c.y + s * 0.05f - s * 0.22f * rise)
            drawCircle(Brush.radialGradient(listOf(Color(0xFFFFF3C4), Color(0xFFFDBA74), Color.Transparent), center = sun, radius = s * 0.30f), s * 0.30f, sun)
            drawCircle(Color(0xFFFFD27A), s * 0.11f, sun)
        }
        GiftMotion.BEAT -> {
            // A ring for every drum beat.
            val ring = (t * 1.0f)
            drawCircle(gift.accent.copy(alpha = (0.55f * (1f - ring)).coerceIn(0f, 1f)), s * (0.22f + 0.24f * ring), c, style = Stroke(width = s * 0.025f))
        }
        GiftMotion.DRIVE -> {
            // Speed lines, only while it moves.
            if (t < 0.35f || t > 0.65f) {
                val alpha = 0.5f
                for (i in 0 until 3) {
                    val y = c.y - s * 0.06f + i * s * 0.07f
                    drawLine(gift.accent.copy(alpha = alpha), Offset(c.x - s * 0.45f, y), Offset(c.x - s * 0.20f, y), strokeWidth = s * 0.02f, cap = StrokeCap.Round)
                }
            }
        }
        GiftMotion.BURST -> {
            // Streamers and sparks shooting out from the middle.
            val p = (t / 0.7f).coerceAtMost(1f)
            val colours = listOf(gift.accent, Color(0xFFFDE047), Color(0xFF34D399), Color(0xFF60A5FA))
            for (i in 0 until 10) {
                val a = i * PI / 5 + 0.2
                val r = s * (0.12f + 0.32f * p)
                drawCircle(
                    colours[i % colours.size].copy(alpha = (1f - p).coerceIn(0f, 1f)),
                    s * 0.018f,
                    Offset(c.x + (r * cos(a)).toFloat(), c.y + (r * sin(a)).toFloat()),
                )
            }
        }
        GiftMotion.STOMP -> {
            // Dust puffs when it lands.
            val d = ((t - 0.55f) / 0.4f)
            if (d in 0f..1f) {
                for (side in listOf(-1f, 1f)) {
                    drawCircle(
                        Color(0xFFD6D3D1).copy(alpha = 0.7f * (1f - d)),
                        s * (0.04f + 0.05f * d),
                        Offset(c.x + side * s * (0.18f + 0.16f * d), c.y + s * 0.34f),
                    )
                }
            }
        }
        GiftMotion.GLOW -> {
            // Fireworks over the castle.
            for (k in 0 until 2) {
                val p = ((t + k * 0.5f) % 1f)
                val at = Offset(c.x + (if (k == 0) -0.22f else 0.24f) * s, c.y - s * (0.20f + 0.06f * k))
                val colour = if (k == 0) Color(0xFFFDE047) else Color(0xFFF472B6)
                for (i in 0 until 8) {
                    val a = i * PI / 4
                    val r = s * 0.12f * p
                    drawCircle(colour.copy(alpha = (1f - p).coerceIn(0f, 1f)), s * 0.014f, Offset(at.x + (r * cos(a)).toFloat(), at.y + (r * sin(a)).toFloat()))
                }
            }
        }
        else -> Unit
    }
}

/** What sits in front of the emoji. */
private fun DrawScope.foreground(gift: RelayGift, c: Offset, s: Float, t: Float, compact: Boolean) {
    when (gift.motion) {
        GiftMotion.BLOOM -> {
            // Petals drifting down.
            for (i in 0 until 3) {
                val p = ((t + i / 3f) % 1f)
                val x = c.x + s * (-0.28f + i * 0.28f) + s * 0.04f * sin(p * 6f)
                val y = c.y - s * 0.40f + s * 0.80f * p
                drawOval(gift.accent.copy(alpha = (1f - p) * 0.8f), topLeft = Offset(x, y), size = Size(s * 0.05f, s * 0.035f))
            }
        }
        GiftMotion.FLICKER -> {
            // Candle sparks.
            for (i in 0 until 3) {
                val flick = 0.5f + 0.5f * sin((t * 2 * PI) * 3 + i * 2.1).toFloat()
                val at = Offset(c.x + (i - 1) * s * 0.09f, c.y - s * (0.30f + 0.03f * flick))
                drawCircle(Color(0xFFFFE08A).copy(alpha = 0.4f + 0.6f * flick), s * (0.018f + 0.012f * flick), at)
            }
        }
        GiftMotion.STEAM -> {
            // Steam rising from the cup or the plate.
            for (i in 0 until 3) {
                val p = ((t + i / 3f) % 1f)
                val x = c.x + (i - 1) * s * 0.08f + s * 0.03f * sin(p * 9f)
                val y = c.y - s * 0.20f - s * 0.25f * p
                drawCircle(Color.White.copy(alpha = (0.55f * (1f - p)).coerceIn(0f, 1f)), s * (0.025f + 0.03f * p), Offset(x, y))
            }
        }
        GiftMotion.FLASH -> {
            // The flash going off.
            if (t < 0.18f) {
                val f = 1f - t / 0.18f
                drawCircle(Color.White.copy(alpha = 0.8f * f), s * (0.12f + 0.3f * (1f - f)), Offset(c.x + s * 0.12f, c.y - s * 0.12f))
            }
        }
        GiftMotion.BURST -> sparkles(c, s, t, Color(0xFFFFE08A), compact)
        GiftMotion.SHINE, GiftMotion.GLOW, GiftMotion.SUNRISE -> sparkles(c, s, t, if (gift.motion == GiftMotion.SHINE) Color.White else Color(0xFFFFE08A), compact)
        GiftMotion.LAUNCH -> {
            // Smoke puffs on the pad.
            for (i in 0 until 4) {
                val p = ((t * 2f + i / 4f) % 1f)
                val x = c.x + (i - 1.5f) * s * 0.09f * (0.5f + p)
                drawCircle(Color(0xFFE5E7EB).copy(alpha = (0.7f * (1f - p)).coerceIn(0f, 1f)), s * (0.04f + 0.04f * p), Offset(x, c.y + s * 0.34f))
            }
        }
        GiftMotion.FLOAT -> {
            // The balloon strings.
            val w = sin(t * 2 * PI).toFloat()
            val top = Offset(c.x + s * 0.02f, c.y + s * (0.16f - 0.06f * w))
            val path = Path().apply {
                moveTo(top.x, top.y)
                quadraticTo(top.x - s * 0.06f, top.y + s * 0.12f, top.x + s * 0.01f, c.y + s * 0.44f)
            }
            drawPath(path, Color(0xFF9CA3AF), style = Stroke(width = s * 0.01f, cap = StrokeCap.Round))
        }
        else -> Unit
    }
}

private val sparkleSpots = floatArrayOf(-0.32f, -0.26f, 0.30f, -0.30f, 0.34f, 0.18f, -0.30f, 0.22f, 0.02f, -0.40f)

/** Twinkles around a gift. In a small tile they are dots, so a full tray draws without making new shapes each frame. */
private fun DrawScope.sparkles(c: Offset, s: Float, t: Float, color: Color, compact: Boolean) {
    for (i in 0 until sparkleSpots.size / 2) {
        val k = 0.5f + 0.5f * sin((t * 2 * PI) + i * 1.4).toFloat()
        val at = Offset(c.x + sparkleSpots[i * 2] * s, c.y + sparkleSpots[i * 2 + 1] * s)
        val tint = color.copy(alpha = 0.3f + 0.7f * k)
        if (compact) {
            drawCircle(tint, s * 0.022f * k, at)
        } else {
            drawPath(starShape(at, s * 0.05f * k, s * 0.015f * k, points = 4), tint)
        }
    }
}

private fun DrawScope.lightRays(c: Offset, s: Float, degrees: Float, accent: Color) {
    rotate(degrees, pivot = c) {
        for (i in 0 until 12) {
            val a0 = i * PI / 6
            val a1 = a0 + PI / 18
            val r = s * 0.50f
            val path = Path().apply {
                moveTo(c.x, c.y)
                lineTo(c.x + (r * cos(a0)).toFloat(), c.y + (r * sin(a0)).toFloat())
                lineTo(c.x + (r * cos(a1)).toFloat(), c.y + (r * sin(a1)).toFloat())
                close()
            }
            drawPath(path, Brush.radialGradient(listOf(lerpWhite(accent).copy(alpha = 0.45f), Color.Transparent), center = c, radius = r))
        }
    }
}

private fun DrawScope.confetti(c: Offset, s: Float, p: Float, accent: Color) {
    val colours = listOf(accent, Color(0xFFFDE047), Color(0xFF34D399), Color(0xFF60A5FA), Color(0xFFF472B6))
    for (i in 0 until 18) {
        val a = i * (2 * PI / 18) + 0.3
        val r = s * (0.15f + 0.45f * p)
        val at = Offset(c.x + (r * cos(a)).toFloat(), c.y + (r * sin(a)).toFloat() + s * 0.2f * p * p)
        drawRect(
            colours[i % colours.size].copy(alpha = (1f - p).coerceIn(0f, 1f)),
            topLeft = at, size = Size(s * 0.03f, s * 0.05f),
        )
    }
}

private fun lerpWhite(c: Color): Color = Color(
    red = c.red + (1f - c.red) * 0.5f, green = c.green + (1f - c.green) * 0.5f, blue = c.blue + (1f - c.blue) * 0.5f,
)

private fun starShape(center: Offset, outer: Float, inner: Float, points: Int = 5): Path = Path().apply {
    for (i in 0 until points * 2) {
        val r = if (i % 2 == 0) outer else inner
        val a = -PI / 2 + i * PI / points
        val x = center.x + (r * cos(a)).toFloat()
        val y = center.y + (r * sin(a)).toFloat()
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}
