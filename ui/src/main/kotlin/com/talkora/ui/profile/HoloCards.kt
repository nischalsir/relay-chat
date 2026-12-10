package com.talkora.ui.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.talkora.ui.relay.VerifiedMark
import com.talkora.ui.theme.TalkoraDisplayFamily
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * Three more holographic cards, each with its own layout and foil:
 * Crystal (ice facets and a hexagon photo), Neon (a synthwave sun and grid) and Opal (a pastel sunburst
 * with an arched photo). Same 330 x 512 grid and foil helpers as CollectorCards.kt.
 */

private val HexShape = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    moveTo(w / 2, 0f)
    lineTo(w, h * 0.25f)
    lineTo(w, h * 0.75f)
    lineTo(w / 2, h)
    lineTo(0f, h * 0.75f)
    lineTo(0f, h * 0.25f)
    close()
}

private val ArchShape = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    moveTo(0f, h)
    lineTo(0f, w / 2)
    arcTo(Rect(0f, 0f, w, w), 180f, 180f, false)
    lineTo(w, h)
    close()
}

@Composable
private fun HoloFooter(u: CardUnits, text: String, color: Color, y: Float = 484f) {
    Row(Modifier.place(u, 20f, y, 290f, 14f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        RelayMark(u.d(10), color)
        Spacer(Modifier.width(u.d(5)))
        BasicText(text, style = cardText(u.s(6.5f), color, FontWeight.Bold))
    }
}

// ---- Crystal Holo -------------------------------------------------------------------------------

private val Ice = listOf(Color(0xFF8E9AAF), Color(0xFFF4F7FB), Color(0xFFA9B4C6), Color(0xFFE6ECF4), Color(0xFF7D899C))

@Composable
internal fun CrystalHoloCard(face: CardFace, qr: ImageBitmap, u: CardUnits, animated: Boolean) {
    val light by lightPhase(animated)
    val ink = Color(0xFF14213D)
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(u.d(18)))) {
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / 330f
            drawRect(Brush.linearGradient(Ice, start = Offset.Zero, end = Offset(size.width, size.height * 0.5f), tileMode = TileMode.Mirror))
            val inner = Path().apply { addRoundRect(RoundRect(8f * k, 8f * k, size.width - 8f * k, size.height - 8f * k, CornerRadius(12f * k))) }
            clipPath(inner) {
                drawRect(Brush.verticalGradient(listOf(Color(0xFFEAF6FF), Color(0xFFC9DDF5), Color(0xFFE4DAFF))))
                // Ice facets: a grid of triangles, each with its own tint of the rainbow.
                val cols = 6
                val rows = 10
                val cw = size.width / cols
                val ch = size.height / rows
                for (r in 0 until rows) for (c in 0 until cols) {
                    val x0 = c * cw
                    val y0 = r * ch
                    val flip = (r + c) % 2 == 0
                    val a = Path().apply {
                        if (flip) { moveTo(x0, y0); lineTo(x0 + cw, y0); lineTo(x0, y0 + ch) }
                        else { moveTo(x0, y0); lineTo(x0 + cw, y0); lineTo(x0 + cw, y0 + ch) }
                        close()
                    }
                    val b = Path().apply {
                        if (flip) { moveTo(x0 + cw, y0); lineTo(x0 + cw, y0 + ch); lineTo(x0, y0 + ch) }
                        else { moveTo(x0, y0); lineTo(x0 + cw, y0 + ch); lineTo(x0, y0 + ch) }
                        close()
                    }
                    drawPath(a, Prism[(r * 3 + c * 5) % 7].copy(alpha = 0.10f + ((r * 7 + c * 3) % 5) * 0.03f))
                    drawPath(b, Color.White.copy(alpha = 0.10f + ((r * 5 + c * 7) % 4) * 0.06f))
                    drawPath(a, Color.White.copy(alpha = 0.45f), style = Stroke(0.7f * k))
                }
                prismWash(light, 0.18f)
                lightBand(light, Color.White, 0.55f)
            }
            // A rainbow glow behind the hexagon.
            val c = Offset(165f * k, 128f * k)
            drawCircle(Brush.radialGradient(listOf(Color(0xFFB4E1FF).copy(alpha = 0.9f), Color.Transparent), c, 125f * k), 125f * k, c)
            sparkles(listOf(Triple(46f, 54f, 7f), Triple(286f, 70f, 5f), Triple(60f, 214f, 4f), Triple(272f, 212f, 6f), Triple(300f, 470f, 4f)), light, Color.White)
        }

        // Hexagon photo in a rainbow edge.
        Box(Modifier.place(u, 77f, 26f, 176f, 204f).clip(HexShape).background(Brush.sweepGradient(Prism)).padding(u.d(5))) {
            CardPhoto(face, u, Brush.linearGradient(listOf(Color(0xFF7DB7F0), Color(0xFF8C8BFF))), Modifier.fillMaxSize().clip(HexShape))
            Canvas(Modifier.fillMaxSize().clip(HexShape)) {
                prismWash(light + 0.4f, 0.14f)
                lightBand(light, Color.White, 0.3f, width = 0.25f)
            }
        }

        // Frosted name bar.
        Column(
            Modifier.place(u, 24f, 240f, 282f, 52f)
                .clip(RoundedCornerShape(u.d(12)))
                .background(Color.White.copy(alpha = 0.6f))
                .border(u.d(1.2f), Color.White, RoundedCornerShape(u.d(12)))
                .padding(horizontal = u.d(12)),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FitLine(face.name, cardText(u.s(18f), ink, FontWeight.ExtraBold, TalkoraDisplayFamily), min = u.s(10f), modifier = Modifier.weight(1f, fill = false))
                if (face.verified) {
                    Spacer(Modifier.width(u.d(5)))
                    VerifiedMark(size = u.d(15))
                }
            }
            BasicText("@${face.username}", style = cardText(u.s(10f), Color(0xFF41608F), FontWeight.SemiBold))
        }

        // Code panel.
        Row(
            Modifier.place(u, 24f, 302f, 282f, 170f)
                .clip(RoundedCornerShape(u.d(14)))
                .background(Color.White.copy(alpha = 0.72f))
                .border(u.d(1.5f), Brush.linearGradient(Prism), RoundedCornerShape(u.d(14)))
                .padding(u.d(12)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(u.d(132)).clip(RoundedCornerShape(u.d(10))).background(Color.White).border(u.d(1), Color(0xFFB9C7DA), RoundedCornerShape(u.d(10))).padding(u.d(6))) {
                QrTile(qr, u.d(120))
            }
            Spacer(Modifier.width(u.d(12)))
            Column(Modifier.weight(1f)) {
                BasicText("CRYSTAL HOLO", style = cardText(u.s(7.5f), Color(0xFF6D7FA3), FontWeight.Bold))
                Spacer(Modifier.height(u.d(5)))
                BasicText("Scan to connect", style = cardText(u.s(13f), ink, FontWeight.ExtraBold, TalkoraDisplayFamily))
                Spacer(Modifier.height(u.d(4)))
                BasicText("Add me on Relay", style = cardText(u.s(9.5f), Color(0xFF41608F)))
                Spacer(Modifier.height(u.d(8)))
                FitLine(linkLabel(face.link), cardText(u.s(7f), ink.copy(alpha = 0.55f)), min = u.s(5f))
            }
        }

        HoloFooter(u, "RELAY COLLECTION  ·  ★ CRYSTAL", ink.copy(alpha = 0.6f))
    }
}

// ---- Neon Holo ----------------------------------------------------------------------------------

private val NeonPink = Color(0xFFFF2BD6)
private val NeonCyan = Color(0xFF2EF2FF)

@Composable
internal fun NeonHoloCard(face: CardFace, qr: ImageBitmap, u: CardUnits, animated: Boolean) {
    val light by lightPhase(animated)
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(u.d(20)))) {
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / 330f
            val horizon = 300f * k
            drawRect(Brush.verticalGradient(0f to Color(0xFF0B0221), 0.4f to Color(0xFF2A0845), (horizon / size.height) to Color(0xFF7A1C6E), 1f to Color(0xFF0B0221)))
            // The sun, striped across its lower half.
            val sun = Offset(165f * k, 160f * k)
            val r = 120f * k
            drawCircle(Brush.verticalGradient(listOf(Color(0xFFFFE66D), Color(0xFFFF7A59), NeonPink), sun.y - r, sun.y + r), r, sun)
            clipPath(Path().apply { addOval(Rect(sun, r)) }) {
                for (i in 0 until 7) {
                    val y = sun.y + r * 0.1f + i * r * 0.14f
                    drawRect(Color(0xFF2A0845), Offset(sun.x - r, y), Size(r * 2, (1.5f + i * 1.3f) * k))
                }
            }
            // The grid floor, moving towards the viewer.
            drawRect(Color(0xFF0B0221), Offset(0f, horizon), Size(size.width, size.height - horizon))
            val vp = Offset(165f * k, horizon)
            for (i in -9..9) {
                drawLine(NeonPink.copy(alpha = 0.55f), vp, Offset(vp.x + i * 60f * k, size.height), strokeWidth = 1.2f * k)
            }
            for (i in 0 until 10) {
                val t = ((i + light * 2f) % 10f) / 10f
                val y = horizon + (size.height - horizon) * t * t
                drawLine(NeonPink.copy(alpha = 0.25f + 0.5f * t), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.2f * k)
            }
            drawLine(NeonCyan, Offset(0f, horizon), Offset(size.width, horizon), strokeWidth = 1.6f * k)
            prismWash(light, 0.07f)
            lightBand(light, Color.White, 0.18f)
            // Neon edges: a soft glow then a crisp tube.
            for ((w, a) in listOf(10f to 0.12f, 6f to 0.22f, 3f to 0.5f)) {
                drawRoundRect(NeonPink.copy(alpha = a), Offset(4f * k, 4f * k), Size(size.width - 8f * k, size.height - 8f * k), CornerRadius(16f * k), style = Stroke(w * k))
            }
            drawRoundRect(Color.White.copy(alpha = 0.85f), Offset(4f * k, 4f * k), Size(size.width - 8f * k, size.height - 8f * k), CornerRadius(16f * k), style = Stroke(1f * k))
            // Glow around the photo.
            for ((w, a) in listOf(12f to 0.15f, 7f to 0.3f, 3f to 0.9f)) {
                drawRoundRect(NeonCyan.copy(alpha = a), Offset(82f * k, 52f * k), Size(166f * k, 166f * k), CornerRadius(18f * k), style = Stroke(w * k))
            }
            sparkles(listOf(Triple(40f, 40f, 5f), Triple(292f, 62f, 6f), Triple(30f, 250f, 4f), Triple(304f, 280f, 4f)), light, Color.White)
        }

        CardPhoto(face, u, Brush.linearGradient(listOf(NeonPink, Color(0xFF5B21B6))), Modifier.place(u, 84f, 54f, 162f, 162f).clip(RoundedCornerShape(u.d(16))))

        Column(Modifier.place(u, 20f, 226f, 290f, 56f), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FitLine(
                    face.name,
                    cardText(u.s(21f), Color(0xFFE9FDFF), FontWeight.ExtraBold, TalkoraDisplayFamily)
                        .copy(textAlign = TextAlign.Center, shadow = Shadow(NeonCyan, blurRadius = 14f)),
                    min = u.s(10f),
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (face.verified) {
                    Spacer(Modifier.width(u.d(5)))
                    VerifiedMark(size = u.d(16))
                }
            }
            Spacer(Modifier.height(u.d(2)))
            BasicText("@${face.username}", style = cardText(u.s(11f), Color(0xFFFF8FE9), FontWeight.SemiBold).copy(shadow = Shadow(NeonPink, blurRadius = 10f)))
        }

        Row(
            Modifier.place(u, 24f, 316f, 282f, 156f)
                .clip(RoundedCornerShape(u.d(14)))
                .background(Color(0xE00B0221))
                .border(u.d(1.5f), Brush.linearGradient(listOf(NeonPink, NeonCyan)), RoundedCornerShape(u.d(14)))
                .padding(u.d(12)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(u.d(124)).clip(RoundedCornerShape(u.d(10))).background(Color.White).padding(u.d(6))) { QrTile(qr, u.d(112)) }
            Spacer(Modifier.width(u.d(12)))
            Column(Modifier.weight(1f)) {
                BasicText("NEON HOLO", style = cardText(u.s(7.5f), NeonCyan, FontWeight.Bold))
                Spacer(Modifier.height(u.d(5)))
                BasicText("Scan to connect", style = cardText(u.s(13f), Color.White, FontWeight.ExtraBold, TalkoraDisplayFamily))
                Spacer(Modifier.height(u.d(4)))
                BasicText("Add me on Relay", style = cardText(u.s(9.5f), Color(0xFFFF8FE9)))
                Spacer(Modifier.height(u.d(8)))
                FitLine(linkLabel(face.link), cardText(u.s(7f), Color.White.copy(alpha = 0.6f)), min = u.s(5f))
            }
        }

        HoloFooter(u, "RELAY COLLECTION  ·  ★ NEON", Color.White.copy(alpha = 0.7f))
    }
}

// ---- Opal Holo ----------------------------------------------------------------------------------

private val Pastels = listOf(Color(0xFFFFD1E8), Color(0xFFD6F5E8), Color(0xFFE2D9FF), Color(0xFFFFE6CC), Color(0xFFCDEBFF))
private val Pearl = listOf(Color(0xFFFDFBFF), Color(0xFFE9E3F5), Color(0xFFFFF4F0), Color(0xFFE3F1F0), Color(0xFFF3E8FF))

@Composable
internal fun OpalHoloCard(face: CardFace, qr: ImageBitmap, u: CardUnits, animated: Boolean) {
    val light by lightPhase(animated)
    val plum = Color(0xFF3B1E4F)
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(u.d(18)))) {
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / 330f
            drawRect(Brush.linearGradient(Pearl, start = Offset.Zero, end = Offset(size.width * 0.6f, size.height * 0.4f), tileMode = TileMode.Mirror))
            val inner = Path().apply { addRoundRect(RoundRect(8f * k, 8f * k, size.width - 8f * k, size.height - 8f * k, CornerRadius(12f * k))) }
            clipPath(inner) {
                drawRect(Color(0xFFFFF8FC))
                // Sunburst: pastel rays turning slowly around the photo.
                val c = Offset(165f * k, 160f * k)
                val far = size.height * 1.3f
                val rays = 36
                val turn = light * 2 * PI / rays * 2
                for (i in 0 until rays) {
                    val a0 = i * 2 * PI / rays + turn
                    val a1 = (i + 1) * 2 * PI / rays + turn
                    val wedge = Path().apply {
                        moveTo(c.x, c.y)
                        lineTo(c.x + (far * cos(a0)).toFloat(), c.y + (far * sin(a0)).toFloat())
                        lineTo(c.x + (far * cos(a1)).toFloat(), c.y + (far * sin(a1)).toFloat())
                        close()
                    }
                    drawPath(wedge, Pastels[i % Pastels.size].copy(alpha = 0.8f))
                }
                var ring = 14f * k
                while (ring < far) {
                    drawCircle(Color.White.copy(alpha = 0.28f), ring, c, style = Stroke(1f * k))
                    ring += 14f * k
                }
                prismWash(light, 0.12f)
                lightBand(light, Color.White, 0.5f)
            }
            sparkles(listOf(Triple(34f, 40f, 6f), Triple(298f, 48f, 5f), Triple(30f, 300f, 5f), Triple(300f, 296f, 4f), Triple(166f, 22f, 4f)), light, Color.White)
        }

        // Arched photo in a pearl frame.
        Box(Modifier.place(u, 42f, 34f, 246f, 222f).clip(ArchShape).background(Brush.linearGradient(Pearl + Pastels, tileMode = TileMode.Mirror)).padding(u.d(5))) {
            CardPhoto(face, u, Brush.linearGradient(listOf(Color(0xFFE9A8D8), Color(0xFF9F8CF0))), Modifier.fillMaxSize().clip(ArchShape))
            Canvas(Modifier.fillMaxSize().clip(ArchShape)) {
                prismWash(light + 0.3f, 0.12f)
                lightBand(light, Color.White, 0.25f, width = 0.25f)
            }
        }

        // Name ribbon.
        Row(
            Modifier.place(u, 28f, 264f, 274f, 38f)
                .clip(RoundedCornerShape(u.d(19)))
                .background(Brush.horizontalGradient(listOf(Color(0xFFFFC6E2), Color(0xFFDCCBFF), Color(0xFFBDEFE0))))
                .border(u.d(1.5f), Color.White, RoundedCornerShape(u.d(19)))
                .padding(horizontal = u.d(14)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            FitLine(face.name, cardText(u.s(18f), plum, FontWeight.ExtraBold, TalkoraDisplayFamily), min = u.s(10f), modifier = Modifier.weight(1f, fill = false))
            if (face.verified) {
                Spacer(Modifier.width(u.d(5)))
                VerifiedMark(size = u.d(15))
            }
        }

        Row(
            Modifier.place(u, 28f, 312f, 274f, 160f)
                .clip(RoundedCornerShape(u.d(14)))
                .background(Color.White.copy(alpha = 0.82f))
                .border(u.d(1.5f), Brush.linearGradient(Pastels), RoundedCornerShape(u.d(14)))
                .padding(u.d(12)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                BasicText("OPAL HOLO", style = cardText(u.s(7.5f), Color(0xFFB0679A), FontWeight.Bold))
                Spacer(Modifier.height(u.d(5)))
                FitLine("@${face.username}", cardText(u.s(14f), plum, FontWeight.ExtraBold, TalkoraDisplayFamily), min = u.s(8f))
                Spacer(Modifier.height(u.d(4)))
                BasicText("Scan to add me on Relay", style = cardText(u.s(9.5f), plum.copy(alpha = 0.75f)))
                Spacer(Modifier.height(u.d(8)))
                FitLine(linkLabel(face.link), cardText(u.s(7f), plum.copy(alpha = 0.5f)), min = u.s(5f))
            }
            Spacer(Modifier.width(u.d(10)))
            Box(
                Modifier.size(u.d(126)).clip(RoundedCornerShape(u.d(12)))
                    .background(Brush.sweepGradient(Pastels + Pastels.first()))
                    .padding(u.d(4))
                    .clip(RoundedCornerShape(u.d(9)))
                    .background(Color.White)
                    .padding(u.d(5)),
            ) { QrTile(qr, u.d(108)) }
        }

        HoloFooter(u, "RELAY COLLECTION  ·  ★ OPAL", plum.copy(alpha = 0.6f))
    }
}
