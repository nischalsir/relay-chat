package com.talkora.ui.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import com.talkora.core.contracts.MediaRef
import com.talkora.ui.R
import com.talkora.ui.relay.VerifiedMark
import com.talkora.ui.theme.TalkoraDisplayFamily
import com.talkora.ui.theme.TalkoraFontFamily
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Shareable profile trading cards, after the Figma "Trading Cards" community file: the Team 1 cards
 * (Mint, Code), the Team 2 metal cards (Gold, Silver) and the Personal cards (Bloom, Pop); and the
 * collector cards (Ember, Tide, Grove) and six holographic ones (Rainbow, Gold Holo, Aurora in CollectorCards.kt;
 * Crystal, Neon, Opal in HoloCards.kt). Exactly three are free; the rest come with Relay Verified.
 * The public web page (web/u.html, web/card.css) draws the same designs.
 */
enum class CardDesign(val key: String, val label: String, val premium: Boolean, val holo: Boolean = false) {
    MINT("mint", "Mint", false),
    BLOOM("bloom", "Bloom", false),
    POP("pop", "Pop", false),
    CODE("code", "Code", true),
    GOLD("gold", "Gold", true),
    SILVER("silver", "Silver", true),
    EMBER("ember", "Ember", true),
    TIDE("tide", "Tide", true),
    GROVE("grove", "Grove", true),
    RAINBOW("rainbow", "Rainbow Holo", true, holo = true),
    GOLD_HOLO("goldholo", "Gold Holo", true, holo = true),
    AURORA("aurora", "Aurora Holo", true, holo = true),
    CRYSTAL("crystal", "Crystal Holo", true, holo = true),
    NEON("neon", "Neon Holo", true, holo = true),
    OPAL("opal", "Opal Holo", true, holo = true),
}

object CardDesigns {
    /** Shown when nothing is saved, or while a Verified design is locked. */
    val FALLBACK = CardDesign.MINT

    fun fromKey(key: String?): CardDesign = CardDesign.entries.firstOrNull { it.key == key } ?: FALLBACK

    fun locked(design: CardDesign, verified: Boolean): Boolean = design.premium && !verified

    /** What everyone sees: the saved design, or Mint while Verified has lapsed. The server does the same. */
    fun shown(saved: CardDesign, verified: Boolean): CardDesign = if (locked(saved, verified)) FALLBACK else saved
}

/** Everything a card shows. [link] is what the QR code holds: the public card page. */
@Immutable
data class CardFace(
    val name: String,
    val username: String,
    val photo: MediaRef?,
    val verified: Boolean,
    val link: String,
)

/** Width / height of every card, as in Figma (696 × 1080). */
const val CARD_RATIO = 696f / 1080f

/** Cards are laid out on a 330 × 512 grid and scaled to whatever width they get. */
@Stable
internal class CardUnits(private val unit: Dp, private val density: Density) {
    fun d(v: Float): Dp = unit * v
    fun d(v: Int): Dp = unit * v.toFloat()
    fun s(v: Float): TextUnit = with(density) { (unit * v).toSp() }
}

@Composable
fun TradingCard(design: CardDesign, face: CardFace, qr: ImageBitmap, modifier: Modifier = Modifier, animated: Boolean = false) {
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier
            .aspectRatio(CARD_RATIO)
            .semantics { contentDescription = "${design.label} profile card for ${face.name}, @${face.username}" },
    ) {
        val u = remember(maxWidth, density) { CardUnits(maxWidth / 330f, density) }
        when (design) {
            CardDesign.MINT -> FramedCard(face, qr, u, MintFrame)
            CardDesign.CODE -> FramedCard(face, qr, u, CodeFrame)
            CardDesign.GOLD -> MetalCard(face, qr, u, GoldMetal)
            CardDesign.SILVER -> MetalCard(face, qr, u, SilverMetal)
            CardDesign.BLOOM -> PlayCard(face, qr, u, BloomPlay)
            CardDesign.POP -> PlayCard(face, qr, u, PopPlay)
            CardDesign.EMBER -> CollectorCard(face, qr, u, EmberStyle, animated)
            CardDesign.TIDE -> CollectorCard(face, qr, u, TideStyle, animated)
            CardDesign.GROVE -> CollectorCard(face, qr, u, GroveStyle, animated)
            CardDesign.RAINBOW -> CollectorCard(face, qr, u, RainbowStyle, animated)
            CardDesign.GOLD_HOLO -> GoldHoloCard(face, qr, u, animated)
            CardDesign.AURORA -> AuroraHoloCard(face, qr, u, animated)
            CardDesign.CRYSTAL -> CrystalHoloCard(face, qr, u, animated)
            CardDesign.NEON -> NeonHoloCard(face, qr, u, animated)
            CardDesign.OPAL -> OpalHoloCard(face, qr, u, animated)
        }
    }
}

// ---- Shared pieces --------------------------------------------------------------------------------

/** The person's photo, cropped to fill; initials on [backdrop] while it loads or when there is none. */
@Composable
internal fun CardPhoto(face: CardFace, u: CardUnits, backdrop: Brush, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // Software bitmaps, so the card can be drawn into a saved or shared image.
    val request = remember(face.photo) {
        face.photo?.let { ImageRequest.Builder(context).data(it).allowHardware(false).build() }
    }
    Box(modifier.background(backdrop), contentAlignment = Alignment.Center) {
        BasicText(
            text = initialsOf(face.name),
            style = TextStyle(color = Color.White.copy(alpha = 0.92f), fontSize = u.s(64f), fontFamily = TalkoraDisplayFamily, fontWeight = FontWeight.Bold),
        )
        if (request != null) {
            AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        }
    }
}

internal fun initialsOf(name: String): String =
    name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "R" }

/** The QR on white, drawn pixel-sharp so it scans from the screen and from saved images. */
@Composable
internal fun QrTile(qr: ImageBitmap, size: Dp, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(0.dp), pad: Dp = 0.dp) {
    Box(modifier.size(size).clip(shape).background(Color.White).padding(pad)) {
        Image(qr, contentDescription = null, filterQuality = FilterQuality.None, modifier = Modifier.fillMaxSize())
    }
}

@Composable
internal fun RelayMark(size: Dp, tint: Color, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.relay_mark),
        contentDescription = null,
        colorFilter = ColorFilter.tint(tint),
        modifier = modifier.size(size),
    )
}

internal fun cardText(size: TextUnit, color: Color, weight: FontWeight = FontWeight.Normal, family: FontFamily = TalkoraFontFamily, italic: Boolean = false) =
    TextStyle(color = color, fontSize = size, fontWeight = weight, fontFamily = family, fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal)

/** One line that shrinks to fit, for names of any length. */
@Composable
internal fun FitLine(text: String, style: TextStyle, min: TextUnit, modifier: Modifier = Modifier) {
    BasicText(
        text = text,
        style = style,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = min, maxFontSize = style.fontSize),
        modifier = modifier,
    )
}

internal fun linkLabel(link: String) = link.removePrefix("https://")

// ---- Team 1: Mint and Code ------------------------------------------------------------------------

@Immutable
private data class FrameStyle(
    val base: Color,
    val holo: List<Color>,
    val panel: Color,
    val panelRadius: Float,
    val text: Color,
    val label: Color,
    val tag: Color,
    val mono: Boolean,
    val corners: Boolean,
    val photoBackdrop: List<Color>,
)

private val MintFrame = FrameStyle(
    base = Color(0xFF89EAE4),
    holo = listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = 0.5f), Color(0xFFB8FFF4).copy(alpha = 0.1f), Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0f)),
    panel = Color.White,
    panelRadius = 0f,
    text = Color.Black,
    label = Color(0xFF7C3DDD),
    tag = Color(0xFFC7B9FF),
    mono = false,
    corners = true,
    photoBackdrop = listOf(Color(0xFF5FC9C2), Color(0xFF2E8F8A)),
)

private val CodeFrame = FrameStyle(
    base = Color(0xFF0745A1),
    holo = listOf(Color(0xFF9DB7E6).copy(alpha = 0.0f), Color(0xFFA9C2EE).copy(alpha = 0.55f), Color(0xFF6F95D8).copy(alpha = 0.2f), Color(0xFFB9CCF0).copy(alpha = 0.45f), Color(0xFF9DB7E6).copy(alpha = 0f)),
    panel = Color(0xFF1C2431),
    panelRadius = 8f,
    text = Color.White,
    label = Color(0xFFB0B0B0),
    tag = Color(0xFF1C2431),
    mono = true,
    corners = false,
    photoBackdrop = listOf(Color(0xFF1C2431), Color(0xFF3B4A63)),
)

@Composable
private fun FramedCard(face: CardFace, qr: ImageBitmap, u: CardUnits, style: FrameStyle) {
    val outer = RoundedCornerShape(u.d(20))
    val panelShape = RoundedCornerShape(u.d(style.panelRadius))
    val family = if (style.mono) FontFamily.Monospace else TalkoraFontFamily
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().clip(outer).background(style.base).border(u.d(4), Color.Black, outer))
        Box(Modifier.fillMaxSize().padding(u.d(4)).clip(RoundedCornerShape(u.d(16))).background(Brush.linearGradient(style.holo)))
        // The photo window: inset 11.49% each side, 920 / 1080 tall.
        val window = RoundedCornerShape(u.d(12))
        CardPhoto(
            face, u, Brush.linearGradient(style.photoBackdrop),
            Modifier
                .padding(start = u.d(38), end = u.d(38), top = u.d(26))
                .fillMaxWidth()
                .height(u.d(460))
                .clip(window)
                .border(u.d(4), Color.Black, window),
        )
        // Title bar: the display name.
        Box(Modifier.align(Alignment.TopCenter).padding(top = u.d(27), start = u.d(17), end = u.d(17)).fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().background(style.panel, panelShape).border(u.d(2), Color.Black, panelShape).padding(horizontal = u.d(12), vertical = u.d(10)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FitLine(face.name, cardText(u.s(16f), style.text, family = family), min = u.s(9f), modifier = Modifier.weight(1f))
                if (face.verified) {
                    Spacer(Modifier.width(u.d(8)))
                    VerifiedMark(size = u.d(18))
                }
            }
            if (style.corners) CornerSquares(u.d(8), u.d(2), u.d(6))
        }
        // The name tag over the photo.
        val tagShape = RoundedCornerShape(u.d(style.panelRadius))
        val tagModifier = if (style.mono) {
            Modifier.align(Alignment.TopStart).padding(start = u.d(48), top = u.d(284))
        } else {
            Modifier.align(Alignment.TopEnd).padding(end = u.d(40), top = u.d(256))
        }
        Box(tagModifier) {
            if (!style.mono) Pointer(u, Modifier.offset(x = -u.d(17), y = -u.d(19)))
            BasicText(
                "@${face.username}",
                style = cardText(u.s(if (style.mono) 11f else 10f), style.text, if (style.mono) FontWeight.Normal else FontWeight.SemiBold, family),
                maxLines = 1,
                modifier = Modifier
                    .background(style.tag, tagShape)
                    .border(u.d(if (style.mono) 2f else 1.5f), Color.Black, tagShape)
                    .padding(horizontal = u.d(8), vertical = u.d(if (style.mono) 7 else 4)),
            )
        }
        // The bottom panel: what "About me" held in Figma holds the code here.
        Box(Modifier.align(Alignment.TopCenter).padding(top = u.d(302), start = u.d(17), end = u.d(17)).fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(style.panel, panelShape)
                    .border(u.d(2), Color.Black, panelShape)
                    .padding(start = u.d(16), end = u.d(12), top = if (style.mono) u.d(22) else u.d(16), bottom = u.d(16)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    QrTile(qr, u.d(92), shape = RoundedCornerShape(u.d(if (style.mono) 6f else 0f)), pad = u.d(2),
                        modifier = if (style.mono) Modifier else Modifier.border(u.d(0.5f), style.label))
                    if (!style.mono) CornerSquares(u.d(4), u.d(0.5f), u.d(2.5f), color = style.label)
                }
                Spacer(Modifier.width(u.d(14)))
                Column(Modifier.weight(1f)) {
                    BasicText(
                        if (style.mono) "//scan_me" else "◆  Scan to connect",
                        style = cardText(u.s(8f), style.label, family = family, italic = style.mono),
                    )
                    Spacer(Modifier.height(u.d(6)))
                    BasicText(
                        if (style.mono) "({add me on Relay})" else "Add me on Relay",
                        style = cardText(u.s(12f), style.text, FontWeight.Medium, family),
                    )
                    Spacer(Modifier.height(u.d(6)))
                    BasicText(
                        linkLabel(face.link),
                        style = cardText(u.s(7.5f), style.text.copy(alpha = 0.7f), family = family),
                    )
                }
            }
            if (style.corners) CornerSquares(u.d(12), u.d(2), u.d(8))
        }
        // The round brand mark at the bottom edge.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .offset(x = -u.d(4), y = u.d(464))
                .size(u.d(44))
                .clip(CircleShape)
                .background(Color.White)
                .border(u.d(2), Color.Black, CircleShape),
            contentAlignment = Alignment.Center,
        ) { RelayMark(u.d(28), Color.Black) }
    }
}

/** The small square handles on the corners of Team 1 panels. */
@Composable
private fun BoxScope.CornerSquares(size: Dp, stroke: Dp, offset: Dp, color: Color = Color.Black) {
    listOf(Alignment.TopStart, Alignment.TopEnd, Alignment.BottomStart, Alignment.BottomEnd).forEach { corner ->
        val x = if (corner == Alignment.TopStart || corner == Alignment.BottomStart) -offset else offset
        val y = if (corner == Alignment.TopStart || corner == Alignment.TopEnd) -offset else offset
        Box(Modifier.align(corner).offset(x = x, y = y).size(size).background(Color.White).border(stroke, color))
    }
}

/** The purple mouse pointer by the Mint name tag. */
@Composable
private fun Pointer(u: CardUnits, modifier: Modifier) {
    Canvas(modifier.size(u.d(20))) {
        val k = size.width / 20f
        val path = Path().apply {
            moveTo(3f * k, 2f * k)
            lineTo(17f * k, 9f * k)
            lineTo(10.5f * k, 11f * k)
            lineTo(8f * k, 17.5f * k)
            close()
        }
        drawPath(path, Color(0xFFC7B9FF))
        drawPath(path, Color(0xFF7C3DDD), style = Stroke(width = 1.4f * k))
    }
}

// ---- Team 2: Gold and Silver ----------------------------------------------------------------------

@Immutable
private data class Metal(
    val rim: Color,
    val body: Array<Pair<Float, Color>>,
    val text: Color,
    val bevel: List<Color>,
    val panel: Color,
    val line: Color,
    val photoBackdrop: List<Color>,
)

private val GoldMetal = Metal(
    rim = Color(0xFF9C804A),
    body = arrayOf(0.05f to Color(0xFFB7986A), 0.55f to Color(0xFF292305), 1f to Color(0xFFEFCC96)),
    text = Color.White,
    bevel = listOf(Color(0xFFF6E3B4), Color(0xFF9C804A), Color(0xFFF6E3B4)),
    panel = Color.Black.copy(alpha = 0.22f),
    line = Color(0xFFFFC455),
    photoBackdrop = listOf(Color(0xFFFF8A00), Color(0xFFFF4F79), Color(0xFFFFD23F)),
)

private val SilverMetal = Metal(
    rim = Color(0xFFD7D7D7),
    body = arrayOf(0.25f to Color(0xFFFFFFFF), 0.48f to Color(0xFF8D8D8D), 0.79f to Color(0xFFE8E5E5)),
    text = Color.Black,
    bevel = listOf(Color.White, Color(0xFFA8A8A8), Color.White),
    panel = Color(0xFF6F6F6F).copy(alpha = 0.32f),
    line = Color(0xFF767676),
    photoBackdrop = listOf(Color(0xFF3E6BD6), Color(0xFFFF7EC8), Color(0xFFFFC6E6)),
)

@Composable
private fun MetalCard(face: CardFace, qr: ImageBitmap, u: CardUnits, metal: Metal) {
    val outer = RoundedCornerShape(u.d(16))
    val bevel = Brush.linearGradient(metal.bevel)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().clip(outer).background(Brush.verticalGradient(colorStops = metal.body)).border(u.d(8), metal.rim, outer))
        // A soft holographic sheen across the metal.
        Box(
            Modifier.fillMaxSize().padding(u.d(8)).clip(RoundedCornerShape(u.d(10))).background(
                Brush.linearGradient(
                    0.35f to Color.White.copy(alpha = 0f),
                    0.55f to Color(0xFFE3D4FF).copy(alpha = 0.22f),
                    0.7f to Color(0xFFBFF3FF).copy(alpha = 0.16f),
                    0.85f to Color.White.copy(alpha = 0f),
                ),
            ),
        )
        Column(Modifier.fillMaxSize().padding(start = u.d(16), end = u.d(16), top = u.d(22), bottom = u.d(24))) {
            Row(Modifier.fillMaxWidth().height(u.d(32)).padding(horizontal = u.d(8)), verticalAlignment = Alignment.CenterVertically) {
                RelayMark(u.d(28), metal.text)
                Spacer(Modifier.width(u.d(8)))
                FitLine(face.name, cardText(u.s(16f), metal.text, FontWeight.Bold), min = u.s(9f), modifier = Modifier.weight(1f))
                if (face.verified) VerifiedMark(size = u.d(20))
            }
            Spacer(Modifier.height(u.d(8)))
            Box(Modifier.fillMaxWidth().height(u.d(248))) {
                val frame = CutCornerShape(u.d(18))
                CardPhoto(
                    face, u, Brush.linearGradient(metal.photoBackdrop),
                    Modifier.fillMaxSize().clip(frame).border(u.d(2.5f), bevel, frame),
                )
                // The medallion where Figma puts the flag.
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .offset(y = u.d(20))
                        .size(u.d(40))
                        .clip(CircleShape)
                        .background(Brush.verticalGradient(colorStops = metal.body))
                        .border(u.d(3), bevel, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { RelayMark(u.d(24), metal.text) }
            }
            Spacer(Modifier.height(u.d(26)))
            val panel = CutCornerShape(u.d(14))
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(panel)
                    .background(metal.panel)
                    .border(u.d(2), bevel, panel)
                    .padding(horizontal = u.d(22), vertical = u.d(12)),
            ) {
                BasicText("Scan to connect", style = cardText(u.s(13f), metal.text, FontWeight.Bold))
                Spacer(Modifier.height(u.d(6)))
                Box(
                    Modifier.fillMaxWidth().height(u.d(2)).background(
                        Brush.horizontalGradient(listOf(Color.Transparent, metal.line, Color.Transparent)),
                    ),
                )
                Spacer(Modifier.height(u.d(8)))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    QrTile(qr, u.d(80), shape = RoundedCornerShape(u.d(6)), pad = u.d(2))
                    Spacer(Modifier.width(u.d(14)))
                    Column(Modifier.weight(1f)) {
                        FitLine("@${face.username}", cardText(u.s(12f), metal.text, FontWeight.SemiBold), min = u.s(8f))
                        Spacer(Modifier.height(u.d(4)))
                        BasicText("Add me on Relay", style = cardText(u.s(9f), metal.text.copy(alpha = 0.85f), FontWeight.Medium))
                        Spacer(Modifier.height(u.d(4)))
                        BasicText(linkLabel(face.link), style = cardText(u.s(7f), metal.text.copy(alpha = 0.7f)))
                    }
                }
            }
        }
    }
}

// ---- Personal: Bloom and Pop ----------------------------------------------------------------------

@Immutable
private data class Play(
    val base: Color,
    val shapes: Color,
    val pill: Color,
    val frame: Color,
    val shadow: Color,
    val photo: Color,
    val scanPills: List<Color>,
    val scanText: List<Color>,
    val label: Color,
    val outlineName: Boolean,
)

private val BloomPlay = Play(
    base = Color(0xFF564EB3),
    shapes = Color(0xFF746AE1),
    pill = Color(0xFFD4FF4E),
    frame = Color(0xFFFFA5D4),
    shadow = Color(0xFFFF84C5),
    photo = Color(0xFFF1DD02),
    scanPills = List(3) { Color(0xFFF1DD02) },
    scanText = List(3) { Color(0xFF564EB3) },
    label = Color(0xFF564EB3),
    outlineName = true,
)

private val PopPlay = Play(
    base = Color(0xFFFF84C5),
    shapes = Color(0xFFFFA5D4),
    pill = Color(0xFFF1DD02),
    frame = Color(0xFF6D9BFF),
    shadow = Color(0xFF3A78FF),
    photo = Color(0xFFD4FF4E),
    scanPills = List(3) { Color(0xFFD4FF4E) },
    scanText = listOf(Color(0xFF564EB3), Color(0xFF564EB3), Color(0xFFFF84C5)),
    label = Color(0xFFFF84C5),
    outlineName = false,
)

@Composable
private fun PlayCard(face: CardFace, qr: ImageBitmap, u: CardUnits, play: Play) {
    val outer = RoundedCornerShape(u.d(32))
    val hair = u.d(0.6f)
    Box(Modifier.fillMaxSize().clip(outer).background(play.base)) {
        // Big soft shapes behind everything: a flower, a planet and a heart.
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / 330f
            drawFlower(Offset(162f * k, 22f * k), 86f * k, play.shapes)
            drawPlanet(Offset(72f * k, 356f * k), 50f * k, play.shapes)
            drawHeart(Offset(240f * k, 470f * k), 150f * k, play.shapes)
        }
        // Little round "superpower" pills.
        Row(Modifier.align(Alignment.TopEnd).padding(top = u.d(24), end = u.d(30)), horizontalArrangement = Arrangement.spacedBy(u.d(10))) {
            if (face.verified) {
                Box(Modifier.size(u.d(26)).clip(CircleShape).background(play.pill), contentAlignment = Alignment.Center) { VerifiedMark(size = u.d(16)) }
            }
            Box(Modifier.size(u.d(26)).clip(CircleShape).background(play.pill), contentAlignment = Alignment.Center) { RelayMark(u.d(18), Color.Black) }
        }
        // The photo in its offset frame.
        Box(Modifier.offset(x = u.d(71), y = u.d(105)).size(u.d(207), u.d(243)).background(play.shadow).border(hair, Color.Black))
        Box(
            Modifier
                .offset(x = u.d(60), y = u.d(93))
                .size(u.d(207), u.d(243))
                .background(play.frame)
                .border(hair, Color.Black)
                .padding(start = u.d(12), end = u.d(12), top = u.d(12), bottom = u.d(32)),
        ) {
            CardPhoto(face, u, Brush.linearGradient(listOf(play.photo, play.photo)), Modifier.fillMaxSize().border(hair, Color.Black))
        }
        Canvas(Modifier.offset(x = u.d(267), y = u.d(106)).size(u.d(32))) { drawSparkle(Color.White, filled = true) }
        Canvas(Modifier.offset(x = u.d(278), y = u.d(90)).size(u.d(16))) { drawSparkle(Color.White, filled = false) }
        Canvas(Modifier.offset(x = u.d(36), y = u.d(268)).size(u.d(46)).rotate(-15f)) { drawStar() }
        // Name above the frame, @username below it, like Figma's first and last name.
        val nameStyle = TextStyle(
            color = Color.White,
            fontSize = u.s(30f),
            fontFamily = if (play.outlineName) TalkoraDisplayFamily else TalkoraFontFamily,
            fontWeight = FontWeight.Bold,
            drawStyle = if (play.outlineName) Stroke(width = with(LocalDensity.current) { u.d(1.3f).toPx() }) else null,
            letterSpacing = u.s(if (play.outlineName) 1.5f else 0.5f),
        )
        FitLine(face.name.uppercase(), nameStyle, min = u.s(12f), modifier = Modifier.offset(x = u.d(30), y = u.d(66)).width(u.d(270)))
        FitLine(
            "@${face.username}".uppercase(),
            nameStyle.copy(textAlign = TextAlign.End, fontSize = u.s(24f)),
            min = u.s(10f),
            modifier = Modifier.align(Alignment.TopEnd).padding(top = u.d(322), end = u.d(26)).width(u.d(250)),
        )
        // Bottom: the code in the "Bio" box, and a fun-fact box.
        Row(
            Modifier.align(Alignment.BottomCenter).padding(start = u.d(26), end = u.d(30), bottom = u.d(26)).fillMaxWidth().height(u.d(112)),
            horizontalArrangement = Arrangement.spacedBy(u.d(20)),
        ) {
            Box(Modifier.weight(1f).fillMaxSize()) {
                Box(
                    Modifier.padding(start = u.d(8), top = u.d(8)).fillMaxSize().background(Color.White).border(hair, Color.Black)
                        .padding(top = u.d(26), bottom = u.d(6)),
                    contentAlignment = Alignment.Center,
                ) { QrTile(qr, u.d(72)) }
                ScanPills(u, play)
            }
            Column(Modifier.weight(1f).fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
                // The personality slider, kept as decoration.
                Box(Modifier.fillMaxWidth().height(u.d(16)).clip(CircleShape).background(play.pill).border(hair, Color.Black, CircleShape))
                Spacer(Modifier.height(u.d(14)))
                Column(Modifier.fillMaxWidth().background(Color.White).border(hair, Color.Black).padding(u.d(8))) {
                    BasicText("Add me on Relay!", style = cardText(u.s(8f), play.label, FontWeight.Bold, TalkoraDisplayFamily))
                    Spacer(Modifier.height(u.d(2)))
                    FitLine("@${face.username}", cardText(u.s(9f), Color.Black, FontWeight.SemiBold), min = u.s(6f))
                    Spacer(Modifier.height(u.d(2)))
                    BasicText(linkLabel(face.link), style = cardText(u.s(5.5f), Color.Black.copy(alpha = 0.65f)), maxLines = 1)
                }
            }
        }
    }
}

/** Three stacked pills saying SCAN, like Figma's BIO title. */
@Composable
private fun ScanPills(u: CardUnits, play: Play) {
    Box(Modifier.size(u.d(74), u.d(34))) {
        listOf(0f to 0f, 2.5f to 2.5f, 5f to 5f).forEachIndexed { i, (x, y) ->
            BasicText(
                "SCAN",
                style = cardText(u.s(13f), play.scanText[i], FontWeight.Bold, TalkoraDisplayFamily),
                modifier = Modifier
                    .offset(x = u.d(x), y = u.d(y))
                    .background(play.scanPills[i], CircleShape)
                    .border(u.d(0.6f), Color.Black, CircleShape)
                    .padding(horizontal = u.d(12), vertical = u.d(2)),
            )
        }
    }
}

private fun DrawScope.drawFlower(center: Offset, radius: Float, color: Color) {
    val petal = radius * 0.42f
    for (i in 0 until 6) {
        val a = Math.toRadians(i * 60.0 - 15.0)
        drawCircle(color, petal, Offset(center.x + cos(a).toFloat() * radius * 0.55f, center.y + sin(a).toFloat() * radius * 0.55f))
    }
    drawCircle(color, petal, center)
}

private fun DrawScope.drawPlanet(center: Offset, radius: Float, color: Color) {
    drawCircle(color, radius, center)
    rotate(-25f, center) {
        drawOval(color, topLeft = Offset(center.x - radius * 1.6f, center.y - radius * 0.32f), size = Size(radius * 3.2f, radius * 0.64f), style = Stroke(radius * 0.16f))
    }
}

private fun DrawScope.drawHeart(center: Offset, width: Float, color: Color) {
    val w = width / 2f
    val path = Path().apply {
        moveTo(center.x, center.y + w * 0.9f)
        cubicTo(center.x - w * 1.3f, center.y + w * 0.1f, center.x - w * 0.9f, center.y - w * 0.9f, center.x, center.y - w * 0.35f)
        cubicTo(center.x + w * 0.9f, center.y - w * 0.9f, center.x + w * 1.3f, center.y + w * 0.1f, center.x, center.y + w * 0.9f)
        close()
    }
    drawPath(path, color)
}

/** A four-point sparkle filling the canvas. */
private fun DrawScope.drawSparkle(color: Color, filled: Boolean) {
    val c = size.width / 2f
    val r = size.width / 2f
    val p = Path().apply {
        moveTo(c, 0f)
        quadraticTo(c, c, size.width, c)
        quadraticTo(c, c, c, size.height)
        quadraticTo(c, c, 0f, c)
        quadraticTo(c, c, c, 0f)
        close()
    }
    if (filled) {
        drawPath(p, color)
        drawPath(p, Color.Black, style = Stroke(r * 0.05f))
    } else {
        drawPath(p, color, style = Stroke(r * 0.12f))
    }
}

/** A rounded five-point star, white with a black line. */
private fun DrawScope.drawStar() {
    val c = Offset(size.width / 2f, size.height / 2f)
    val outer = size.width / 2f
    val inner = outer * 0.48f
    val p = Path()
    for (i in 0 until 10) {
        val r = if (i % 2 == 0) outer else inner
        val a = Math.toRadians(-90.0 + i * 36.0)
        val x = c.x + cos(a).toFloat() * r
        val y = c.y + sin(a).toFloat() * r
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
    drawPath(p, Color.White)
    drawPath(p, Color.Black, style = Stroke(abs(outer) * 0.05f))
}
