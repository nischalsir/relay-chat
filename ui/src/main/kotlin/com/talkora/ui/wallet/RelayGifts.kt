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
import androidx.compose.ui.geometry.CornerRadius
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
 * Draws any gift id. A gift with finished art (see [GiftAssets]) plays it: Lottie art animates, a 3D gift runs live
 * when [live3d] is on and shows its picture otherwise. Anything else (a gift whose art isn't in this version yet, or an
 * old Star sticker from before 2.6) shows a plain drawn gift box in its colour, never an emoji, so old messages still
 * read as a gift. [emoji], [celebrate], [celebrationKey] and [artKey] are kept for older callers and not used.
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
    live3d: Boolean = false,
    endAfterMs: Long = 0L,
) {
    val art = rememberGiftArt(id)
    if (art != null) {
        FinishedGift(
            art = art, size = size, modifier = modifier, still = thumbnail || rememberReducedMotion(),
            live3d = live3d && !thumbnail, endAfterMs = endAfterMs,
        )
        return
    }
    val accent = remember(id, accentHex) {
        RelayGifts.byId(id)?.accent
            ?: runCatching { Color(android.graphics.Color.parseColor(accentHex)) }.getOrDefault(StarGold)
    }
    GiftPlaceholder(accent = accent, size = size, modifier = modifier)
}

/** A plain gift box in [accent], for a gift whose art this version doesn't have. Not an animation, not an emoji. */
@Composable
fun GiftPlaceholder(accent: Color, size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension
        val c = Offset(this.size.width / 2f, this.size.height / 2f)
        val w = s * 0.56f
        val boxTop = c.y - s * 0.06f
        val body = Size(w, s * 0.34f)
        val lid = Size(w * 1.08f, s * 0.12f)
        drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.28f), Color.Transparent), center = c, radius = s * 0.48f), s * 0.48f, c)
        drawRoundRect(
            Brush.verticalGradient(listOf(lerpWhite(accent), accent), startY = boxTop, endY = boxTop + body.height),
            topLeft = Offset(c.x - w / 2f, boxTop), size = body, cornerRadius = CornerRadius(s * 0.03f),
        )
        drawRoundRect(
            Brush.verticalGradient(listOf(lerpWhite(accent), accent), startY = boxTop - lid.height, endY = boxTop),
            topLeft = Offset(c.x - lid.width / 2f, boxTop - lid.height), size = lid, cornerRadius = CornerRadius(s * 0.03f),
        )
        val ribbon = Color(0xFFFFF4D6)
        drawRect(ribbon, topLeft = Offset(c.x - s * 0.035f, boxTop - lid.height), size = Size(s * 0.07f, body.height + lid.height))
        drawCircle(ribbon, s * 0.06f, Offset(c.x - s * 0.07f, boxTop - lid.height - s * 0.03f))
        drawCircle(ribbon, s * 0.06f, Offset(c.x + s * 0.07f, boxTop - lid.height - s * 0.03f))
        drawPath(starShape(Offset(c.x + w * 0.42f, boxTop - lid.height - s * 0.1f), s * 0.05f, s * 0.02f, 4), Color.White.copy(alpha = 0.8f))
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
