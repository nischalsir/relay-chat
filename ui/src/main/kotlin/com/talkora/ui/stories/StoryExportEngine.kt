package com.talkora.ui.stories

import android.content.Context
import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.text.TextUtils
import androidx.annotation.OptIn
import androidx.compose.ui.geometry.Offset
import androidx.core.graphics.ColorUtils
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.CanvasOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.talkora.ui.capture.Label
import com.talkora.ui.capture.SceneArt
import com.talkora.ui.capture.Stroke
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** How a story starts: a photo or video from the phone or the camera, or just words on a colour. */
sealed interface StoryStart {
    data class Media(val uri: Uri, val video: Boolean) : StoryStart
    data object Words : StoryStart
}

internal class StoryVideo(val uri: Uri, val width: Int, val height: Int, val durationMs: Long, val frames: List<Bitmap>)

/** Visual card styles for the draggable Instagram-style story music sticker (tap sticker to cycle). */
enum class MusicStickerVariant {
    VINYL,
    DARK_CARD,
    LIGHT_CARD,
    ALBUM_SQUARE,
    COMPACT_PILL,
    AUDIO_ONLY,
}

/** Instagram-style album-art music sticker placed on a story canvas; centred at ([x], [y]) as fractions. */
internal data class MusicSticker(
    val title: String,
    val artist: String,
    val artworkUrl: String? = null,
    val x: Float = 0.5f,
    val y: Float = 0.46f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val variant: MusicStickerVariant = MusicStickerVariant.VINYL,
) {
    fun nextVariant(): MusicStickerVariant {
        val visible = MusicStickerVariant.entries.filter { it != MusicStickerVariant.AUDIO_ONLY }
        val idx = visible.indexOf(variant)
        return visible[(idx + 1) % visible.size]
    }
}

/** Everything placed on a story. Positions and sizes are fractions of the story's width and height. */
internal data class StoryDraft(
    /** Index into [StoryArt.backgrounds]; -1 uses the photo's own colours. */
    val background: Int = 0,
    val photoX: Float = 0.5f,
    val photoY: Float = 0.5f,
    /** 1 fits the whole photo in the story. */
    val photoScale: Float = 1f,
    val strokes: List<Stroke> = emptyList(),
    val labels: List<Label> = emptyList(),
    val musicSticker: MusicSticker? = null,
)

/** Draws a story the same way on screen and in the file that is shared. Stories are 9:16. */
internal object StoryArt {
    const val WIDTH = 1080
    const val HEIGHT = 1920
    const val VIDEO_WIDTH = 1080
    const val VIDEO_HEIGHT = 1920
    const val FREE_MAX_VIDEO_MS = 30_000L
    const val MAX_VIDEO_MS = 60_000L
    private const val MIN_VIDEO_MS = 1_000L

    val backgrounds: List<Pair<Int, Int>> = listOf(
        0xFF6A5AF9 to 0xFFE84393, 0xFFF08C1C to 0xFFF2554A, 0xFF0EA5A4 to 0xFF1FA855, 0xFF2F7BEA to 0xFF22D3EE,
        0xFF8B5CF6 to 0xFF2F7BEA, 0xFFFFD23F to 0xFFF08C1C, 0xFFE84393 to 0xFFFFB199, 0xFF1B1D22 to 0xFF3A3F4A,
    ).map { (a, b) -> a.toInt() to b.toInt() }

    /** A darker blend of the top and bottom of a photo, to fill around it. */
    fun colorsOf(picture: Bitmap): Pair<Int, Int> {
        val tiny = Bitmap.createScaledBitmap(picture, 1, 2, true)
        return try {
            fun dim(c: Int) = ColorUtils.blendARGB(c or 0xFF000000.toInt(), android.graphics.Color.BLACK, 0.3f)
            dim(tiny.getPixel(0, 0)) to dim(tiny.getPixel(0, 1))
        } finally {
            if (tiny !== picture) tiny.recycle()
        }
    }

    fun colors(draft: StoryDraft, photoColors: Pair<Int, Int>?): Pair<Int, Int> =
        if (draft.background < 0 && photoColors != null) photoColors else backgrounds[draft.background.coerceAtLeast(0) % backgrounds.size]

    fun photoArea(picture: Bitmap, draft: StoryDraft, w: Float, h: Float): RectF {
        val s = min(w / picture.width, h / picture.height) * draft.photoScale
        val pw = picture.width * s
        val ph = picture.height * s
        val cx = draft.photoX * w
        val cy = draft.photoY * h
        return RectF(cx - pw / 2f, cy - ph / 2f, cx + pw / 2f, cy + ph / 2f)
    }

    /** Whether the photo or video was moved or sized from where it starts: fitted, in the middle. */
    fun moved(draft: StoryDraft) = draft.photoX != 0.5f || draft.photoY != 0.5f || draft.photoScale != 1f

    /**
     * Where a fitted video goes in the finished story, as the scale and shift of a frame whose sides run from -1 to 1
     * (up is positive): the same place and size as on screen.
     */
    fun videoPlace(draft: StoryDraft): Triple<Float, Float, Float> =
        Triple(draft.photoScale, (draft.photoX - 0.5f) * 2f, -(draft.photoY - 0.5f) * 2f)

    /** Half-width and half-height of a [MusicSticker] before rotation, proportional to canvas [width]. */
    fun musicStickerHalf(sticker: MusicSticker, width: Float): Pair<Float, Float> {
        val s = sticker.scale
        return when (sticker.variant) {
            MusicStickerVariant.VINYL ->
                (width * 0.285f * s) to (width * 0.365f * s)
            MusicStickerVariant.DARK_CARD, MusicStickerVariant.LIGHT_CARD ->
                (width * 0.34f * s) to (width * 0.086f * s)
            MusicStickerVariant.ALBUM_SQUARE ->
                (width * 0.225f * s) to (width * 0.285f * s)
            MusicStickerVariant.COMPACT_PILL ->
                (width * 0.30f * s) to (width * 0.056f * s)
            MusicStickerVariant.AUDIO_ONLY -> 0f to 0f
        }
    }

    /** Hit-tests [at] against the rotated bounds of [sticker]. */
    fun hitMusicSticker(sticker: MusicSticker, at: Offset, width: Float, height: Float): Boolean {
        if (sticker.variant == MusicStickerVariant.AUDIO_ONLY) return false
        val dx = at.x - sticker.x * width
        val dy = at.y - sticker.y * height
        val rad = Math.toRadians(-sticker.rotation.toDouble())
        val lx = dx * cos(rad) - dy * sin(rad)
        val ly = dx * sin(rad) + dy * cos(rad)
        val (hw, hh) = musicStickerHalf(sticker, width)
        val slack = 12f
        return abs(lx) <= hw + slack && abs(ly) <= hh + slack
    }

    private fun eqBarFractions(animTimeSec: Float): FloatArray {
        val t = animTimeSec.toDouble()
        val f1 = 0.28f + 0.72f * ((kotlin.math.sin(t * 7.8) + 1.0) * 0.5).toFloat()
        val f2 = 0.28f + 0.72f * ((kotlin.math.sin(t * 9.6 + 1.9) + 1.0) * 0.5).toFloat()
        val f3 = 0.28f + 0.72f * ((kotlin.math.sin(t * 6.9 + 3.7) + 1.0) * 0.5).toFloat()
        return floatArrayOf(f1, f2, f3)
    }

    private fun drawMusicSticker(
        canvas: android.graphics.Canvas,
        sticker: MusicSticker,
        art: Bitmap?,
        canvasW: Float,
        canvasH: Float,
        animTimeSec: Float = 0f,
    ) {
        if (sticker.variant == MusicStickerVariant.AUDIO_ONLY) return
        val (hw, hh) = musicStickerHalf(sticker, canvasW)
        val cardW = hw * 2f
        val cardH = hh * 2f
        val eqFracs = eqBarFractions(animTimeSec)

        canvas.save()
        canvas.translate(sticker.x * canvasW, sticker.y * canvasH)
        canvas.rotate(sticker.rotation)

        if (sticker.variant == MusicStickerVariant.VINYL) {
            drawVinylSticker(canvas, sticker, art, hw, hh, canvasW, animTimeSec)
            canvas.restore()
            return
        }

        if (sticker.variant == MusicStickerVariant.COMPACT_PILL) {
            val rect = RectF(-hw, -hh, hw, hh)
            val cornerR = hh
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xCC14151A.toInt()
                setShadowLayer(cardH * 0.2f, 0f, cardH * 0.06f, 0x55000000)
            }
            canvas.drawRoundRect(rect, cornerR, cornerR, bgPaint)
            val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (canvasW * 0.0022f * sticker.scale).coerceAtLeast(1f)
                color = 0x33FFFFFF
            }
            canvas.drawRoundRect(rect, cornerR, cornerR, rimPaint)

            // Animated 3-bar equalizer on the left of the compact pill
            val padX = cardH * 0.42f
            val eqBarW = (cardH * 0.075f).coerceAtLeast(2f)
            val eqGap = eqBarW * 0.85f
            val eqStartX = -hw + padX
            val eqMaxH = cardH * 0.42f
            val eqPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
            eqFracs.forEachIndexed { idx, frac ->
                val bh = eqMaxH * frac
                val bx = eqStartX + idx * (eqBarW + eqGap)
                canvas.drawRoundRect(bx, -bh / 2f, bx + eqBarW, bh / 2f, eqBarW / 2f, eqBarW / 2f, eqPaint)
            }
            val eqTotalW = eqBarW * 3f + eqGap * 2f

            val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                textSize = cardH * 0.37f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.LEFT
            }
            val label = buildString {
                append(sticker.title)
                if (sticker.artist.isNotBlank()) {
                    append(" · ")
                    append(sticker.artist)
                }
            }
            val textLeft = eqStartX + eqTotalW + cardH * 0.22f
            val textMaxW = (hw - padX - textLeft).coerceAtLeast(10f)
            val clipped = TextUtils.ellipsize(label, labelPaint, textMaxW, TextUtils.TruncateAt.END).toString()
            val cy = -(labelPaint.descent() + labelPaint.ascent()) / 2f
            canvas.drawText(clipped, textLeft, cy, labelPaint)
            canvas.restore()
            return
        }

        val rect = RectF(-hw, -hh, hw, hh)
        val light = sticker.variant == MusicStickerVariant.LIGHT_CARD
        val square = sticker.variant == MusicStickerVariant.ALBUM_SQUARE
        val cornerR = (if (square) cardW * 0.095f else cardH * 0.24f)

        // Card fill with soft shadow
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = when (sticker.variant) {
                MusicStickerVariant.DARK_CARD -> 0xDE16171C.toInt()
                MusicStickerVariant.LIGHT_CARD -> 0xF7FFFFFF.toInt()
                MusicStickerVariant.ALBUM_SQUARE -> 0xE614151A.toInt()
                else -> 0xDE16171C.toInt()
            }
            setShadowLayer(cardH * 0.14f, 0f, cardH * 0.05f, 0x55000000)
        }
        canvas.drawRoundRect(rect, cornerR, cornerR, bgPaint)

        // Subtle glass rim stroke
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (canvasW * 0.0025f * sticker.scale).coerceAtLeast(1f)
            color = if (light) 0x18000000 else 0x29FFFFFF
        }
        canvas.drawRoundRect(rect, cornerR, cornerR, rimPaint)

        val titleColor = if (light) 0xFF111214.toInt() else android.graphics.Color.WHITE
        val artistColor = if (light) 0xFF666A73.toInt() else 0xB8FFFFFF.toInt()

        if (square) {
            val pad = cardW * 0.075f
            val artSize = cardW - pad * 2f
            val artRect = RectF(-hw + pad, -hh + pad, -hw + pad + artSize, -hh + pad + artSize)
            drawRoundedArtwork(canvas, art, artRect, artSize * 0.085f, light)

            // Animated equalizer badge pinned on top-right of the album artwork
            val badgeR = artSize * 0.11f
            val badgeCx = artRect.right - badgeR * 1.45f
            val badgeCy = artRect.top + badgeR * 1.45f
            canvas.drawCircle(badgeCx, badgeCy, badgeR, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAA000000.toInt() })
            val eqBarW = (badgeR * 0.22f).coerceAtLeast(2f)
            val eqGap = eqBarW * 0.85f
            val eqTotalW = eqBarW * 3f + eqGap * 2f
            val eqStartX = badgeCx - eqTotalW / 2f
            val eqMaxH = badgeR * 1.05f
            val eqPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
            eqFracs.forEachIndexed { idx, frac ->
                val bh = eqMaxH * frac
                val bx = eqStartX + idx * (eqBarW + eqGap)
                canvas.drawRoundRect(bx, badgeCy - bh / 2f, bx + eqBarW, badgeCy + bh / 2f, eqBarW / 2f, eqBarW / 2f, eqPaint)
            }

            val footerTop = artRect.bottom + pad * 0.55f
            val availW = cardW - pad * 2f
            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = titleColor
                textSize = cardW * 0.074f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = artistColor
                textSize = cardW * 0.058f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                textAlign = Paint.Align.CENTER
            }
            val titleText = TextUtils.ellipsize(sticker.title, titlePaint, availW, TextUtils.TruncateAt.END).toString()
            val artistText = TextUtils.ellipsize(sticker.artist.ifBlank { "Music" }, artistPaint, availW, TextUtils.TruncateAt.END).toString()
            val titleBaseline = footerTop - titlePaint.ascent()
            canvas.drawText(titleText, 0f, titleBaseline, titlePaint)
            val artistBaseline = titleBaseline + artistPaint.fontSpacing * 0.92f
            canvas.drawText(artistText, 0f, artistBaseline, artistPaint)
        } else {
            val pad = cardH * 0.135f
            val artSize = cardH - pad * 2f
            val artRect = RectF(-hw + pad, -hh + pad, -hw + pad + artSize, -hh + pad + artSize)
            drawRoundedArtwork(canvas, art, artRect, artSize * 0.18f, light)

            // 3 animated equalizer bars on the far right (Instagram music badge)
            val eqRight = hw - pad * 1.05f
            val eqBarW = (cardH * 0.045f).coerceAtLeast(2f)
            val eqGap = eqBarW * 0.95f
            val eqPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (light) 0xFF111214.toInt() else 0xFFE1306C.toInt()
            }
            val eqMaxH = cardH * 0.32f
            val eqTotalW = eqBarW * 3f + eqGap * 2f
            val eqStartX = eqRight - eqTotalW
            eqFracs.forEachIndexed { idx, frac ->
                val bh = eqMaxH * frac
                val bx = eqStartX + idx * (eqBarW + eqGap)
                val by = -bh / 2f
                canvas.drawRoundRect(bx, by, bx + eqBarW, by + bh, eqBarW / 2f, eqBarW / 2f, eqPaint)
            }

            // Title & artist cleanly ellipsized between art and equalizer
            val textLeft = artRect.right + pad * 1.05f
            val textMaxW = (eqStartX - pad * 0.7f - textLeft).coerceAtLeast(10f)
            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = titleColor
                textSize = cardH * 0.215f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.LEFT
            }
            val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = artistColor
                textSize = cardH * 0.175f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                textAlign = Paint.Align.LEFT
            }
            val titleText = TextUtils.ellipsize(sticker.title, titlePaint, textMaxW, TextUtils.TruncateAt.END).toString()
            val artistText = TextUtils.ellipsize(sticker.artist.ifBlank { "Music" }, artistPaint, textMaxW, TextUtils.TruncateAt.END).toString()

            val gap = cardH * 0.04f
            val titleH = titlePaint.descent() - titlePaint.ascent()
            val artistH = artistPaint.descent() - artistPaint.ascent()
            val blockTop = -(titleH + gap + artistH) / 2f
            canvas.drawText(titleText, textLeft, blockTop - titlePaint.ascent(), titlePaint)
            canvas.drawText(artistText, textLeft, blockTop + titleH + gap - artistPaint.ascent(), artistPaint)
        }

        canvas.restore()
    }

    /** Draws Instagram's grooved vinyl record disc with smoothly rotating center cover and steady title/artist below. */
    private fun drawVinylSticker(
        canvas: android.graphics.Canvas,
        sticker: MusicSticker,
        art: Bitmap?,
        hw: Float,
        hh: Float,
        canvasW: Float,
        animTimeSec: Float = 0f,
    ) {
        val discR = hw * 0.94f
        val discCy = -hh + discR + hw * 0.04f
        val spinDegrees = (animTimeSec * 45f) % 360f

        // Base glossy black vinyl disc with drop shadow
        val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF0D0D10.toInt()
            setShadowLayer(discR * 0.16f, 0f, discR * 0.08f, 0x99000000.toInt())
        }
        canvas.drawCircle(0f, discCy, discR, discPaint)

        // Concentric vinyl micro-grooves + rotating circular album cover label
        canvas.save()
        canvas.rotate(spinDegrees, 0f, discCy)
        val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (canvasW * 0.0014f * sticker.scale).coerceAtLeast(0.8f)
        }
        val grooveSteps = 14
        for (i in 1..grooveSteps) {
            val frac = 0.48f + (i.toFloat() / grooveSteps) * 0.48f
            groovePaint.color = if (i % 3 == 0) 0x26FFFFFF else 0x16FFFFFF
            canvas.drawCircle(0f, discCy, discR * frac, groovePaint)
        }
        val labelR = discR * 0.42f
        val artRect = RectF(-labelR, discCy - labelR, labelR, discCy + labelR)
        drawRoundedArtwork(canvas, art, artRect, labelR, lightCard = false)
        canvas.restore()

        // Diagonal specular vinyl sheen stays fixed to the light source while the record spins underneath
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.SweepGradient(
                0f,
                discCy,
                intArrayOf(
                    0x00FFFFFF,
                    0x38FFFFFF,
                    0x08FFFFFF,
                    0x00FFFFFF,
                    0x2AFFFFFF,
                    0x04FFFFFF,
                    0x00FFFFFF,
                ),
                floatArrayOf(0f, 0.12f, 0.28f, 0.50f, 0.64f, 0.80f, 1f),
            )
        }
        canvas.drawCircle(0f, discCy, discR * 0.98f, sheenPaint)

        // Subtle outer bevel highlight
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (canvasW * 0.0025f * sticker.scale).coerceAtLeast(1.2f)
            color = 0x2EFFFFFF
        }
        canvas.drawCircle(0f, discCy, discR - rimPaint.strokeWidth / 2f, rimPaint)

        // Title and artist directly underneath the vinyl
        val availW = hw * 2.15f
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = discR * 0.128f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            setShadowLayer(4f, 0f, 1.5f, 0x80000000.toInt())
        }
        val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCFFFFFF.toInt()
            textSize = discR * 0.108f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
            setShadowLayer(3f, 0f, 1f, 0x66000000)
        }
        val titleText = TextUtils.ellipsize(sticker.title, titlePaint, availW, TextUtils.TruncateAt.END).toString()
        val artistText = TextUtils.ellipsize(sticker.artist.ifBlank { "Music" }, artistPaint, availW, TextUtils.TruncateAt.END).toString()
        val textTop = discCy + discR + discR * 0.13f
        val titleBaseline = textTop - titlePaint.ascent()
        canvas.drawText(titleText, 0f, titleBaseline, titlePaint)
        val artistBaseline = titleBaseline + artistPaint.fontSpacing * 1.02f
        canvas.drawText(artistText, 0f, artistBaseline, artistPaint)
    }

    /** Soft blurred full-bleed album cover backdrop for music-only stories. */
    private fun drawBlurredBackdrop(canvas: android.graphics.Canvas, art: Bitmap, w: Float, h: Float) {
        if (art.isRecycled || art.width <= 0 || art.height <= 0) return
        val tinyW = 24
        val tinyH = ((24f * h / w).toInt()).coerceIn(24, 48)
        val blurred = Bitmap.createScaledBitmap(art, tinyW, tinyH, true)
        try {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(blurred, null, RectF(0f, 0f, w, h), paint)
        } finally {
            if (blurred !== art) blurred.recycle()
        }
        // Atmospheric dark scrim so the vinyl and white text always read clearly
        val scrim = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(0x66000000, 0x4D000000, 0x7A000000),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w, h, scrim)
    }

    private fun drawRoundedArtwork(
        canvas: android.graphics.Canvas,
        art: Bitmap?,
        dst: RectF,
        radius: Float,
        lightCard: Boolean,
    ) {
        canvas.save()
        val clip = Path().apply { addRoundRect(dst, radius, radius, Path.Direction.CW) }
        canvas.clipPath(clip)
        if (art != null && !art.isRecycled && art.width > 0 && art.height > 0) {
            // Center-crop square slice so non-square artwork never stretches
            val side = min(art.width, art.height)
            val left = (art.width - side) / 2
            val top = (art.height - side) / 2
            val src = Rect(left, top, left + side, top + side)
            canvas.drawBitmap(art, src, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        } else {
            val placeholder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    dst.left, dst.top, dst.right, dst.bottom,
                    0xFFE1306C.toInt(), 0xFF833AB4.toInt(),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(dst, placeholder)
            val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                textSize = dst.width() * 0.44f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val cy = dst.centerY() - (notePaint.descent() + notePaint.ascent()) / 2f
            canvas.drawText("♪", dst.centerX(), cy, notePaint)
        }
        canvas.restore()

        val artBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
            color = if (lightCard) 0x1A000000 else 0x24FFFFFF
        }
        canvas.drawRoundRect(dst, radius, radius, artBorder)
    }

    /** The colour (or photo) underneath, then the drawing, words, and optional animated album-art music sticker. */
    fun draw(
        canvas: android.graphics.Canvas, draft: StoryDraft, picture: Bitmap?, colors: Pair<Int, Int>?,
        live: List<Stroke>, w: Float, h: Float, musicArt: Bitmap? = null, animTimeSec: Float = 0f,
    ) {
        if (picture == null && draft.background == -2 && musicArt != null) {
            drawBlurredBackdrop(canvas, musicArt, w, h)
        } else if (colors != null) {
            val fill = Paint().apply { shader = LinearGradient(0f, 0f, 0f, h, colors.first, colors.second, Shader.TileMode.CLAMP) }
            canvas.drawRect(0f, 0f, w, h, fill)
        }
        picture?.let { canvas.drawBitmap(it, null, photoArea(it, draft, w, h), Paint(Paint.FILTER_BITMAP_FLAG)) }
        SceneArt.draw(canvas, draft.strokes + live, draft.labels, w, h)
        draft.musicSticker?.let { drawMusicSticker(canvas, it, musicArt, w, h, animTimeSec) }
    }

    /** Per-frame Media3 CanvasOverlay that animates the spinning vinyl disc and bouncing equalizer bars in exported MP4s. */
    @OptIn(UnstableApi::class)
    private fun animatedStoryOverlay(
        draft: StoryDraft,
        musicArt: Bitmap?,
        includeStaticDrawings: Boolean,
    ): CanvasOverlay = object : CanvasOverlay(true) {
        override fun onDraw(canvas: android.graphics.Canvas, presentationTimeUs: Long) {
            canvas.drawColor(android.graphics.Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
            val w = canvas.width.toFloat()
            val h = canvas.height.toFloat()
            if (includeStaticDrawings) {
                SceneArt.draw(canvas, draft.strokes, draft.labels, w, h)
            }
            draft.musicSticker?.let { sticker ->
                drawMusicSticker(canvas, sticker, musicArt, w, h, animTimeSec = presentationTimeUs / 1_000_000f)
            }
        }
    }

    fun picture(draft: StoryDraft, picture: Bitmap?, colors: Pair<Int, Int>, musicArt: Bitmap? = null): Bitmap {
        val out = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        draw(android.graphics.Canvas(out), draft, picture, colors, emptyList(), WIDTH.toFloat(), HEIGHT.toFloat(), musicArt)
        return out
    }

    /** What goes on top of a video, or null when nothing does. */
    fun overlay(draft: StoryDraft, musicArt: Bitmap? = null): Bitmap? {
        if (draft.strokes.isEmpty() && draft.labels.isEmpty() && draft.musicSticker == null) return null
        val out = Bitmap.createBitmap(VIDEO_WIDTH, VIDEO_HEIGHT, Bitmap.Config.ARGB_8888)
        draw(android.graphics.Canvas(out), draft, null, null, emptyList(), VIDEO_WIDTH.toFloat(), VIDEO_HEIGHT.toFloat(), musicArt)
        return out
    }

    /** Keeps a trimmed part between 1 second and [maxMs], moving the end that wasn't dragged. */
    fun trim(old: LongRange, start: Long, end: Long, duration: Long, maxMs: Long = MAX_VIDEO_MS): LongRange {
        var s = start.coerceIn(0, duration)
        var e = end.coerceIn(0, duration)
        val startMoved = s != old.first
        if (e - s > maxMs) if (startMoved) e = s + maxMs else s = e - maxMs
        if (e - s < MIN_VIDEO_MS) return old
        return s..e
    }

    fun loadVideo(context: Context, uri: Uri): StoryVideo? {
        val reader = MediaMetadataRetriever()
        return try {
            reader.setDataSource(context, uri)
            fun number(key: Int) = reader.extractMetadata(key)?.toLongOrNull()
            val turned = (number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) ?: 0) % 180 != 0L
            val w = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt()?.takeIf { it > 0 } ?: return null
            val h = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt()?.takeIf { it > 0 } ?: return null
            val duration = number(MediaMetadataRetriever.METADATA_KEY_DURATION)?.takeIf { it > 0 } ?: return null
            val frames = (0 until 8).mapNotNull { i ->
                reader.getFrameAtTime(duration * 1000 * i / 8, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { f ->
                    val side = 120f / maxOf(f.width, f.height)
                    Bitmap.createScaledBitmap(f, (f.width * side).toInt().coerceAtLeast(1), (f.height * side).toInt().coerceAtLeast(1), true)
                        .also { if (it !== f) f.recycle() }
                }
            }
            StoryVideo(uri, if (turned) h else w, if (turned) w else h, duration, frames)
        } catch (_: RuntimeException) {
            null
        } finally {
            reader.release()
        }
    }

    fun newFile(context: Context, extension: String): File {
        val folder = File(context.cacheDir, "edits").apply { mkdirs() }
        folder.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 6 * 3_600_000L }?.forEach { it.delete() }
        return File(folder, UUID.randomUUID().toString() + "." + extension)
    }

    /** Trims, mutes, draws, and optionally mixes a song onto a video. Media3 must be driven from the main thread. */
    @OptIn(UnstableApi::class)
    suspend fun exportVideo(
        context: Context,
        video: StoryVideo,
        draft: StoryDraft,
        part: LongRange,
        muted: Boolean,
        musicFile: File? = null,
        musicStartMs: Int = 0,
        musicArt: Bitmap? = null,
        onProgress: (Float) -> Unit,
    ): Uri? {
        val hasAnimatedMusic = draft.musicSticker != null && draft.musicSticker.variant != MusicStickerVariant.AUDIO_ONLY
        val overlay = if (hasAnimatedMusic) null else withContext(Dispatchers.Default) { overlay(draft, musicArt) }
        // Nothing changed: the video goes as it is.
        if (musicFile == null && !hasAnimatedMusic && overlay == null && !muted && !moved(draft) && part.first == 0L && part.last >= video.durationMs) return video.uri
        val target = withContext(Dispatchers.IO) { newFile(context, "mp4") }
        val fileDurMs = if (musicFile != null) withContext(Dispatchers.IO) { audioDurationMs(musicFile) } else null
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { waiting ->
                val clip = MediaItem.Builder().setUri(video.uri).setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(part.first).setEndPositionMs(part.last).build(),
                ).build()
                val effects = buildList {
                    add(Presentation.createForWidthAndHeight(VIDEO_WIDTH, VIDEO_HEIGHT, Presentation.LAYOUT_SCALE_TO_FIT))
                    if (moved(draft)) {
                        val (scale, dx, dy) = videoPlace(draft)
                        val matrix = android.graphics.Matrix().apply { postScale(scale, scale); postTranslate(dx, dy) }
                        add(androidx.media3.effect.MatrixTransformation { matrix })
                    }
                    if (hasAnimatedMusic) {
                        add(OverlayEffect(listOf<androidx.media3.effect.TextureOverlay>(animatedStoryOverlay(draft, musicArt, includeStaticDrawings = true))))
                    } else if (overlay != null) {
                        add(OverlayEffect(listOf<androidx.media3.effect.TextureOverlay>(BitmapOverlay.createStaticBitmapOverlay(overlay))))
                    }
                }
                val item = EditedMediaItem.Builder(clip).setRemoveAudio(muted).setEffects(Effects(emptyList(), effects)).build()
                val handler = Handler(Looper.getMainLooper())
                var tick: Runnable? = null
                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(
                        DefaultEncoderFactory.Builder(context)
                            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(8_000_000).build())
                            .build(),
                    )
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            tick?.let(handler::removeCallbacks)
                            if (waiting.isActive) waiting.resume(Uri.fromFile(target))
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            tick?.let(handler::removeCallbacks)
                            target.delete()
                            if (waiting.isActive) waiting.resume(null)
                        }
                    })
                    .build()
                if (musicFile != null) {
                    val videoDurMs = (part.last - part.first).coerceAtLeast(1_500L)
                    val audioStart = if (fileDurMs != null) {
                        musicStartMs.toLong().coerceIn(0L, (fileDurMs - 1_500L).coerceAtLeast(0L))
                    } else {
                        musicStartMs.toLong().coerceAtLeast(0L)
                    }
                    val audioEnd = if (fileDurMs != null) {
                        (audioStart + videoDurMs).coerceAtMost(fileDurMs)
                    } else {
                        audioStart + videoDurMs
                    }
                    val audioItem = EditedMediaItem.Builder(
                        MediaItem.Builder()
                            .setUri(Uri.fromFile(musicFile))
                            .setClippingConfiguration(
                                MediaItem.ClippingConfiguration.Builder()
                                    .setStartPositionMs(audioStart)
                                    .setEndPositionMs(audioEnd.coerceAtLeast(audioStart + 1_000L))
                                    .build(),
                            )
                            .build(),
                    ).setRemoveVideo(true).build()
                    val vSeq = if (muted) EditedMediaItemSequence.withVideoFrom(listOf(item)) else EditedMediaItemSequence.withAudioAndVideoFrom(listOf(item))
                    val aSeq = EditedMediaItemSequence.withAudioFrom(listOf(audioItem))
                    transformer.start(Composition.Builder(listOf(vSeq, aSeq)).build(), target.path)
                } else {
                    transformer.start(item, target.path)
                }
                val holder = ProgressHolder()
                tick = object : Runnable {
                    override fun run() {
                        if (!waiting.isActive) return
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                        handler.postDelayed(this, 200)
                    }
                }
                handler.post(tick)
                waiting.invokeOnCancellation {
                    handler.post {
                        tick.let(handler::removeCallbacks)
                        transformer.cancel()
                        target.delete()
                    }
                }
            }
        }
    }

    /** Muxes a 9:16 still story picture + chosen song clip (5s–30s) + optional animated music sticker into an MP4 video story. */
    @OptIn(UnstableApi::class)
    suspend fun exportPhotoWithMusic(
        context: Context,
        stillJpg: File,
        musicFile: File,
        musicStartMs: Int,
        clipDurationMs: Long = CLIP_MS,
        animatedDraft: StoryDraft? = null,
        musicArt: Bitmap? = null,
        onProgress: (Float) -> Unit,
    ): Uri? {
        val target = withContext(Dispatchers.IO) { newFile(context, "mp4") }
        val fileDurMs = withContext(Dispatchers.IO) { audioDurationMs(musicFile) }
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { waiting ->
                val safeClip = clipDurationMs.coerceIn(MIN_CLIP_MS, MAX_CLIP_MS)
                val audioStart = if (fileDurMs != null) {
                    musicStartMs.toLong().coerceIn(0L, (fileDurMs - 1_500L).coerceAtLeast(0L))
                } else {
                    musicStartMs.toLong().coerceAtLeast(0L)
                }
                val audioEnd = if (fileDurMs != null) {
                    (audioStart + safeClip).coerceAtMost(fileDurMs)
                } else {
                    audioStart + safeClip
                }
                val actualClipMs = (audioEnd - audioStart).coerceAtLeast(1_500L)
                val videoEffects = buildList<androidx.media3.common.Effect> {
                    add(Presentation.createForWidthAndHeight(VIDEO_WIDTH, VIDEO_HEIGHT, Presentation.LAYOUT_SCALE_TO_FIT))
                    val sticker = animatedDraft?.musicSticker
                    if (sticker != null && sticker.variant != MusicStickerVariant.AUDIO_ONLY) {
                        add(OverlayEffect(listOf<androidx.media3.effect.TextureOverlay>(animatedStoryOverlay(animatedDraft, musicArt, includeStaticDrawings = false))))
                    }
                }
                val imageItem = EditedMediaItem.Builder(
                    MediaItem.Builder()
                        .setUri(Uri.fromFile(stillJpg))
                        .setImageDurationMs(actualClipMs)
                        .build(),
                )
                    .setFrameRate(24)
                    .setEffects(Effects(emptyList(), videoEffects))
                    .build()
                val audioItem = EditedMediaItem.Builder(
                    MediaItem.Builder()
                        .setUri(Uri.fromFile(musicFile))
                        .setClippingConfiguration(
                            MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(audioStart)
                                .setEndPositionMs(audioEnd.coerceAtLeast(audioStart + 1_000L))
                                .build(),
                        )
                        .build(),
                ).setRemoveVideo(true).build()
                val vSeq = EditedMediaItemSequence.withVideoFrom(listOf(imageItem))
                val aSeq = EditedMediaItemSequence.withAudioFrom(listOf(audioItem))
                val handler = Handler(Looper.getMainLooper())
                var tick: Runnable? = null
                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(
                        DefaultEncoderFactory.Builder(context)
                            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(6_000_000).build())
                            .build(),
                    )
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            tick?.let(handler::removeCallbacks)
                            if (waiting.isActive) waiting.resume(Uri.fromFile(target))
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            tick?.let(handler::removeCallbacks)
                            target.delete()
                            if (waiting.isActive) waiting.resume(null)
                        }
                    })
                    .build()
                transformer.start(Composition.Builder(listOf(vSeq, aSeq)).build(), target.path)
                val holder = ProgressHolder()
                tick = object : Runnable {
                    override fun run() {
                        if (!waiting.isActive) return
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                        handler.postDelayed(this, 200)
                    }
                }
                handler.post(tick)
                waiting.invokeOnCancellation {
                    handler.post {
                        tick.let(handler::removeCallbacks)
                        transformer.cancel()
                        target.delete()
                    }
                }
            }
        }
    }

    private fun audioDurationMs(file: File): Long? {
        val reader = MediaMetadataRetriever()
        return try {
            reader.setDataSource(file.path)
            reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0L }
        } catch (_: RuntimeException) {
            null
        } finally {
            runCatching { reader.release() }
        }
    }
}
