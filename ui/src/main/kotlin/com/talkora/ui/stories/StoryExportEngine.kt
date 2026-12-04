package com.talkora.ui.stories

import android.content.Context
import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.graphics.ColorUtils
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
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
import kotlin.math.min

/** How a story starts: a photo or video from the phone or the camera, or just words on a colour. */
sealed interface StoryStart {
    data class Media(val uri: Uri, val video: Boolean) : StoryStart
    data object Words : StoryStart
}

internal class StoryVideo(val uri: Uri, val width: Int, val height: Int, val durationMs: Long, val frames: List<Bitmap>)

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
)

/** Draws a story the same way on screen and in the file that is shared. Stories are 9:16. */
internal object StoryArt {
    const val WIDTH = 1080
    const val HEIGHT = 1920
    const val VIDEO_WIDTH = 720
    const val VIDEO_HEIGHT = 1280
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

    /** The colour (or photo) underneath, then the drawing and words. With no [colors] only the drawing and words. */
    fun draw(
        canvas: android.graphics.Canvas, draft: StoryDraft, picture: Bitmap?, colors: Pair<Int, Int>?,
        live: List<Stroke>, w: Float, h: Float,
    ) {
        if (colors != null) {
            val fill = Paint().apply { shader = LinearGradient(0f, 0f, 0f, h, colors.first, colors.second, Shader.TileMode.CLAMP) }
            canvas.drawRect(0f, 0f, w, h, fill)
        }
        picture?.let { canvas.drawBitmap(it, null, photoArea(it, draft, w, h), Paint(Paint.FILTER_BITMAP_FLAG)) }
        SceneArt.draw(canvas, draft.strokes + live, draft.labels, w, h)
    }

    fun picture(draft: StoryDraft, picture: Bitmap?, colors: Pair<Int, Int>): Bitmap {
        val out = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        draw(android.graphics.Canvas(out), draft, picture, colors, emptyList(), WIDTH.toFloat(), HEIGHT.toFloat())
        return out
    }

    /** What goes on top of a video, or null when nothing does. */
    fun overlay(draft: StoryDraft): Bitmap? {
        if (draft.strokes.isEmpty() && draft.labels.isEmpty()) return null
        val out = Bitmap.createBitmap(VIDEO_WIDTH, VIDEO_HEIGHT, Bitmap.Config.ARGB_8888)
        draw(android.graphics.Canvas(out), draft, null, null, emptyList(), VIDEO_WIDTH.toFloat(), VIDEO_HEIGHT.toFloat())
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
        onProgress: (Float) -> Unit,
    ): Uri? {
        val overlay = withContext(Dispatchers.Default) { overlay(draft) }
        // Nothing changed: the video goes as it is.
        if (musicFile == null && overlay == null && !muted && !moved(draft) && part.first == 0L && part.last >= video.durationMs) return video.uri
        val target = withContext(Dispatchers.IO) { newFile(context, "mp4") }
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
                    if (overlay != null) add(OverlayEffect(listOf<androidx.media3.effect.TextureOverlay>(BitmapOverlay.createStaticBitmapOverlay(overlay))))
                }
                val item = EditedMediaItem.Builder(clip).setRemoveAudio(muted).setEffects(Effects(emptyList(), effects)).build()
                val handler = Handler(Looper.getMainLooper())
                var tick: Runnable? = null
                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(
                        DefaultEncoderFactory.Builder(context)
                            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(4_000_000).build())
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
                    val audioStart = musicStartMs.toLong().coerceIn(0L, 15_000L)
                    val clipDur = (part.last - part.first).coerceIn(1_500L, (29_500L - audioStart).coerceAtLeast(1_500L))
                    val audioItem = EditedMediaItem.Builder(
                        MediaItem.Builder()
                            .setUri(Uri.fromFile(musicFile))
                            .setClippingConfiguration(
                                MediaItem.ClippingConfiguration.Builder()
                                    .setStartPositionMs(audioStart)
                                    .setEndPositionMs((audioStart + clipDur).coerceAtMost(29_500L))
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

    /** Muxes a 9:16 still story picture + 15-second song clip into an E2E-encryptable MP4 video story. */
    @OptIn(UnstableApi::class)
    suspend fun exportPhotoWithMusic(
        context: Context,
        stillJpg: File,
        musicFile: File,
        musicStartMs: Int,
        onProgress: (Float) -> Unit,
    ): Uri? {
        val target = withContext(Dispatchers.IO) { newFile(context, "mp4") }
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { waiting ->
                val imageItem = EditedMediaItem.Builder(
                    MediaItem.Builder()
                        .setUri(Uri.fromFile(stillJpg))
                        .setImageDurationMs(15_000L)
                        .build(),
                )
                    .setFrameRate(24)
                    .setEffects(Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(VIDEO_WIDTH, VIDEO_HEIGHT, Presentation.LAYOUT_SCALE_TO_FIT))))
                    .build()
                val audioStart = musicStartMs.toLong().coerceIn(0L, 15_000L)
                val audioItem = EditedMediaItem.Builder(
                    MediaItem.Builder()
                        .setUri(Uri.fromFile(musicFile))
                        .setClippingConfiguration(
                            MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(audioStart)
                                .setEndPositionMs((audioStart + 15_000L).coerceAtMost(29_500L))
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
                            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(2_500_000).build())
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
}
