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
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.ColorUtils
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.talkora.ui.capture.CropText
import com.talkora.ui.capture.EditorButton
import com.talkora.ui.capture.Label
import com.talkora.ui.capture.LabelEntry
import com.talkora.ui.capture.SceneArt
import com.talkora.ui.capture.Stroke
import com.talkora.ui.capture.Swatch
import com.talkora.ui.capture.editorEmoji
import com.talkora.ui.capture.palette
import com.talkora.ui.capture.written
import com.talkora.ui.icons.TalkoraIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.math.abs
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
    const val MAX_VIDEO_MS = 60_000L
    private const val MIN_VIDEO_MS = 1_000L

    val backgrounds: List<Pair<Int, Int>> = listOf(
        0xFF6A5AF9 to 0xFFE84393, 0xFFF08C1C to 0xFFF2554A, 0xFF0EA5A4 to 0xFF1FA855, 0xFF2F7BEA to 0xFF22D3EE,
        0xFF8B5CF6 to 0xFF2F7BEA, 0xFFFFD23F to 0xFFF08C1C, 0xFFE84393 to 0xFFFFB199, 0xFF1B1D22 to 0xFF3A3F4A,
    ).map { (a, b) -> a.toInt() to b.toInt() }

    /** A darker blend of the top and bottom of a photo, to fill around it. */
    fun colorsOf(picture: Bitmap): Pair<Int, Int> {
        val tiny = Bitmap.createScaledBitmap(picture, 1, 2, true)
        fun dim(c: Int) = ColorUtils.blendARGB(c or 0xFF000000.toInt(), android.graphics.Color.BLACK, 0.3f)
        return dim(tiny.getPixel(0, 0)) to dim(tiny.getPixel(0, 1))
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

    /** Keeps a trimmed part between 1 second and [MAX_VIDEO_MS], moving the end that wasn't dragged. */
    fun trim(old: LongRange, start: Long, end: Long, duration: Long): LongRange {
        var s = start.coerceIn(0, duration)
        var e = end.coerceIn(0, duration)
        val startMoved = s != old.first
        if (e - s > MAX_VIDEO_MS) if (startMoved) e = s + MAX_VIDEO_MS else s = e - MAX_VIDEO_MS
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
                            if (waiting.isActive) waiting.resume(Uri.fromFile(target))
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            target.delete()
                            if (waiting.isActive) waiting.resume(null)
                        }
                    })
                    .build()
                if (musicFile != null) {
                    val clipDur = (part.last - part.first).coerceIn(1_500L, 15_000L)
                    val audioStart = musicStartMs.toLong().coerceIn(0L, 25_000L)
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
                    val vSeq = androidx.media3.transformer.EditedMediaItemSequence.Builder(item).build()
                    val aSeq = androidx.media3.transformer.EditedMediaItemSequence.Builder(audioItem).build()
                    transformer.start(Composition.Builder(listOf(vSeq, aSeq)).build(), target.path)
                } else {
                    transformer.start(item, target.path)
                }
                val holder = ProgressHolder()
                val tick = object : Runnable {
                    override fun run() {
                        if (!waiting.isActive) return
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                        handler.postDelayed(this, 200)
                    }
                }
                handler.post(tick)
                waiting.invokeOnCancellation { handler.post { transformer.cancel(); target.delete() } }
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
                val vSeq = androidx.media3.transformer.EditedMediaItemSequence.Builder(imageItem).build()
                val aSeq = androidx.media3.transformer.EditedMediaItemSequence.Builder(audioItem).build()
                val handler = Handler(Looper.getMainLooper())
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
                            if (waiting.isActive) waiting.resume(Uri.fromFile(target))
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            target.delete()
                            if (waiting.isActive) waiting.resume(null)
                        }
                    })
                    .build()
                transformer.start(Composition.Builder(listOf(vSeq, aSeq)).build(), target.path)
                val holder = ProgressHolder()
                val tick = object : Runnable {
                    override fun run() {
                        if (!waiting.isActive) return
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                        handler.postDelayed(this, 200)
                    }
                }
                handler.post(tick)
                waiting.invokeOnCancellation { handler.post { transformer.cancel(); target.delete() } }
            }
        }
    }
}

/**
 * Making a story before it is shared: a 9:16 picture with the photo or video on it (pinch the photo to move and size
 * it), or a colour to write on. Words, emoji and drawing go on top; a video can be trimmed and muted. Tap anywhere to
 * write. [onShare] gets the finished photo or video.
 */
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoryEditor(
    start: StoryStart,
    closeFriendsCount: Int = 0,
    onEditCloseFriends: () -> Unit = {},
    onCancel: () -> Unit,
    onShare: (uri: Uri, video: Boolean, closeFriends: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isVideo = start is StoryStart.Media && start.video
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var photoColors by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var video by remember { mutableStateOf<StoryVideo?>(null) }
    var loaded by remember { mutableStateOf(start is StoryStart.Words) }
    var draft by remember { mutableStateOf(StoryDraft(background = if (start is StoryStart.Media) -1 else 0)) }
    val undo = remember { mutableStateListOf<StoryDraft>() }
    var drawing by remember { mutableStateOf(false) }
    var color by remember { mutableIntStateOf(palette[0]) }
    var pen by remember { mutableFloatStateOf(0.012f) }
    var lastFont by remember { mutableIntStateOf(0) }
    var lastBoxed by remember { mutableIntStateOf(0) }
    fun newLabel() = Label(-1, "", false, color, x = 0.5f, y = 0.42f, scale = 1.25f, font = lastFont, boxed = lastBoxed)
    var writing by remember { mutableStateOf(if (start is StoryStart.Words) newLabel() else null) }
    var choosingEmoji by remember { mutableStateOf(false) }
    var part by remember { mutableStateOf(0L..0L) }
    var muted by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf<Float?>(null) }
    var exportJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun cancelAndClose() {
        exportJob?.cancel()
        exportJob = null
        sharing = null
        onCancel()
    }

    LaunchedEffect(start) {
        if (start !is StoryStart.Media) return@LaunchedEffect
        if (start.video) {
            val v = withContext(Dispatchers.IO) { StoryArt.loadVideo(context, start.uri) }
            if (v == null) return@LaunchedEffect onCancel()
            video = v
            part = 0L..min(v.durationMs, StoryArt.MAX_VIDEO_MS)
        } else {
            val p = withContext(Dispatchers.IO) { SceneArt.load(context, start.uri) } ?: return@LaunchedEffect onCancel()
            photoColors = withContext(Dispatchers.Default) { StoryArt.colorsOf(p) }
            photo = p
        }
        loaded = true
    }

    fun change(next: StoryDraft) {
        undo.add(draft)
        if (undo.size > 30) undo.removeAt(0)
        draft = next
    }

    var sharingCloseFriends by remember { mutableStateOf(false) }
    var selectedSong by remember { mutableStateOf<com.talkora.core.contracts.NoteSong?>(null) }
    var pickingMusic by remember { mutableStateOf(false) }

    // Live audio preview while editing when a song is attached to the story.
    val previewPlayer = remember {
        ExoPlayer.Builder(context).build().apply { repeatMode = Player.REPEAT_MODE_ONE }
    }
    DisposableEffect(Unit) {
        onDispose { previewPlayer.release() }
    }
    LaunchedEffect(selectedSong?.previewUrl, selectedSong?.startMs, pickingMusic, sharing) {
        val song = selectedSong
        if (song == null || pickingMusic || sharing != null) {
            previewPlayer.pause()
        } else {
            previewPlayer.setMediaItem(MediaItem.fromUri(song.previewUrl))
            previewPlayer.prepare()
            previewPlayer.seekTo(song.startMs.toLong())
            previewPlayer.playWhenReady = true
        }
    }

    val empty = draft.labels.isEmpty() && draft.strokes.isEmpty() && selectedSong == null
    fun share(closeFriends: Boolean) {
        if (sharing != null || !loaded || (start is StoryStart.Words && empty)) return
        if (closeFriends && closeFriendsCount == 0) {
            onEditCloseFriends()
            return
        }
        sharingCloseFriends = closeFriends
        sharing = 0f
        exportJob = scope.launch {
            val v = video
            val song = selectedSong
            val musicFile = song?.let { MusicSearchApi.downloadPreview(context, it.previewUrl) }
            val resultIsVideo = v != null || musicFile != null
            val made: Uri? = if (v != null) {
                StoryArt.exportVideo(context, v, draft, part, muted, musicFile, song?.startMs ?: 0) { sharing = it }
            } else {
                val stillFile = withContext(Dispatchers.IO) {
                    runCatching {
                        val out = StoryArt.picture(draft, photo, StoryArt.colors(draft, photoColors))
                        StoryArt.newFile(context, "jpg").also { f -> f.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
                    }.getOrNull()
                }
                if (stillFile == null) null
                else if (musicFile != null && song != null) {
                    StoryArt.exportPhotoWithMusic(context, stillFile, musicFile, song.startMs) { sharing = it }
                        ?: Uri.fromFile(stillFile)
                } else {
                    Uri.fromFile(stillFile)
                }
            }
            sharing = null
            exportJob = null
            if (made == null) problem = "Couldn't make your story. Try again." else onShare(made, resultIsVideo, closeFriends)
        }
    }

    Dialog(
        onDismissRequest = { if (writing == null && !choosingEmoji) cancelAndClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                EditorButton(TalkoraIcons.Close, "Discard", false) { cancelAndClose() }
                Spacer(Modifier.weight(1f))
                if (!drawing) {
                    if (undo.isNotEmpty()) EditorButton(TalkoraIcons.Undo, "Undo", false) { draft = undo.removeAt(undo.lastIndex) }
                    if (isVideo) {
                        EditorButton(if (muted) TalkoraIcons.SpeakerOff else TalkoraIcons.Speaker, if (muted) "Sound is off" else "Turn sound off", muted) { muted = !muted }
                    } else {
                        BackgroundButton(StoryArt.colors(draft, photoColors)) {
                            val first = if (photo != null) -1 else 0
                            val next = draft.background + 1
                            change(draft.copy(background = if (next >= StoryArt.backgrounds.size) first else next))
                        }
                    }
                    EditorButton(null, "Add music", selectedSong != null, glyph = "🎵") { pickingMusic = true }
                    EditorButton(TalkoraIcons.Sticker, "Add emoji", false) { choosingEmoji = true }
                    EditorButton(null, "Add text", false, glyph = "Aa") { writing = newLabel() }
                    EditorButton(TalkoraIcons.Edit, "Draw", false) { drawing = true }
                } else {
                    CropText("Done", bold = true) { drawing = false }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                if (!loaded) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(30.dp))
                } else {
                    StoryCanvas(
                        draft = draft, photo = photo, colors = StoryArt.colors(draft, photoColors), video = video,
                        part = part, muted = muted, drawing = drawing, color = color, pen = pen,
                        hint = start is StoryStart.Words && empty,
                        onChange = ::change, onLive = { draft = it }, onEditLabel = { writing = it },
                        onTapEmpty = { if (!drawing) writing = newLabel() },
                    )
                }
            }
            when {
                drawing -> Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    androidx.compose.foundation.lazy.LazyRow(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        items(palette.size) { i ->
                            val c = palette[i]
                            Swatch(c, c == color) { color = c }
                        }
                    }
                    val sizes = listOf(0.006f, 0.012f, 0.024f)
                    Surface(
                        onClick = { pen = sizes[(sizes.indexOf(pen) + 1) % sizes.size] },
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.14f),
                        modifier = Modifier.size(40.dp).semantics { contentDescription = "Pen size" },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Box(
                                Modifier
                                    .size((6 + sizes.indexOf(pen) * 6).dp)
                                    .clip(CircleShape)
                                    .background(Color(color))
                                    .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape),
                            )
                        }
                    }
                }
                else -> Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                    selectedSong?.let { song ->
                        Surface(
                            onClick = { pickingMusic = true },
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White.copy(alpha = 0.14f),
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("🎵", fontSize = 16.sp)
                                Column(Modifier.weight(1f)) {
                                    Text(song.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1)
                                    Text("${song.artist} · 15s from ${song.startMs / 1000}s", color = Color.White.copy(alpha = 0.72f), fontSize = 11.sp, maxLines = 1)
                                }
                                Icon(
                                    TalkoraIcons.Close,
                                    contentDescription = "Remove music",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp).clickable { selectedSong = null },
                                )
                            }
                        }
                    }
                    video?.let { v -> TrimBar(v, part) { s, e -> part = StoryArt.trim(part, s, e, v.durationMs) } }
                    problem?.let {
                        Text(it, color = Color(0xFFFF8A80), fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val ready = loaded && !(start is StoryStart.Words && empty)
                        val progress = sharing
                        Surface(
                            onClick = { share(closeFriends = false) },
                            enabled = ready && sharing == null,
                            shape = CircleShape,
                            color = if (ready) Color.White else Color.White.copy(alpha = 0.3f),
                            modifier = Modifier.weight(1f).semantics { contentDescription = "Share to your story" },
                        ) {
                            Row(
                                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                if (progress != null && !sharingCloseFriends) {
                                    CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (isVideo && progress > 0f) "${(progress * 100).toInt()}%" else "Preparing…", color = Color.Black, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                } else {
                                    Text("Your story", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Spacer(Modifier.width(6.dp))
                                    Icon(TalkoraIcons.Send, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        Surface(
                            onClick = { share(closeFriends = true) },
                            enabled = ready && sharing == null,
                            shape = CircleShape,
                            color = if (ready) Color(0xFF22C55E) else Color(0xFF22C55E).copy(alpha = 0.35f),
                            modifier = Modifier.weight(1f).semantics { contentDescription = "Share to Close Friends" },
                        ) {
                            Row(
                                Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                if (progress != null && sharingCloseFriends) {
                                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (isVideo && progress > 0f) "${(progress * 100).toInt()}%" else "Preparing…", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                } else {
                                    Icon(TalkoraIcons.Star, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        if (closeFriendsCount > 0) "Close Friends ($closeFriendsCount)" else "Close Friends",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        if (closeFriendsCount > 0) {
                            Surface(
                                onClick = onEditCloseFriends,
                                enabled = sharing == null,
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.14f),
                                modifier = Modifier.size(42.dp).semantics { contentDescription = "Edit Close Friends list" },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(TalkoraIcons.Edit, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        writing?.let { label ->
            LabelEntry(start = label) { edited ->
                draft.labels.written(label.takeIf { it.id >= 0 }, edited)?.let { change(draft.copy(labels = it)) }
                color = edited.color
                lastFont = edited.font
                lastBoxed = edited.boxed
                writing = null
            }
        }
        if (choosingEmoji) {
            val timeTag = remember {
                "🕒 " + java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))
            }
            val quickTags = listOf(
                timeTag to android.graphics.Color.WHITE,
                "📍 Location" to 0xFF60A5FA.toInt(),
                "@mention" to 0xFFA78BFA.toInt(),
                "🎵 Music" to 0xFFF472B6.toInt(),
            )
            ModalBottomSheet(onDismissRequest = { choosingEmoji = false }, containerColor = Color(0xFF1B1D22)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        quickTags.forEach { (tagText, tagColor) ->
                            Surface(
                                onClick = {
                                    choosingEmoji = false
                                    if (tagText == "🎵 Music") {
                                        pickingMusic = true
                                    } else {
                                        change(
                                            draft.copy(
                                                labels = draft.labels + Label(
                                                    id = System.nanoTime(),
                                                    text = tagText,
                                                    emoji = false,
                                                    color = tagColor,
                                                    y = 0.35f,
                                                    scale = 1.0f,
                                                ),
                                            ),
                                        )
                                    }
                                },
                                shape = RoundedCornerShape(50),
                                color = Color.White.copy(alpha = 0.12f),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = tagText,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                    LazyVerticalGrid(GridCells.Fixed(7), Modifier.fillMaxWidth().height(300.dp)) {
                        items(editorEmoji) { e ->
                            Box(
                                Modifier.size(48.dp).clip(CircleShape).clickable {
                                    choosingEmoji = false
                                    change(draft.copy(labels = draft.labels + Label(System.nanoTime(), e, true, android.graphics.Color.WHITE, y = 0.4f, scale = 1.3f)))
                                },
                                contentAlignment = Alignment.Center,
                            ) { Text(e, fontSize = 28.sp) }
                        }
                    }
                }
            }
        }
        if (pickingMusic) {
            MusicPickerSheet(
                initialSong = selectedSong,
                onDismiss = { pickingMusic = false },
                onPick = { picked ->
                    pickingMusic = false
                    selectedSong = picked
                    val musicStickerText = "🎵 ${picked.title} · ${picked.artist}".take(42)
                    val filtered = draft.labels.filterNot { it.text.startsWith("🎵 ") }
                    change(
                        draft.copy(
                            labels = filtered + Label(
                                id = System.nanoTime(),
                                text = musicStickerText,
                                emoji = false,
                                color = android.graphics.Color.WHITE,
                                y = 0.78f,
                                scale = 0.92f,
                                boxed = 1,
                            ),
                        ),
                    )
                },
            )
        }
    }
}

@Composable
private fun BackgroundButton(colors: Pair<Int, Int>, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = CircleShape, color = Color.White.copy(alpha = 0.12f),
        modifier = Modifier.padding(horizontal = 3.dp).size(42.dp).semantics { contentDescription = "Change the background colour" },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(22.dp).clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(Color(colors.first), Color(colors.second))))
                    .padding(1.dp),
            )
        }
    }
}

@Composable
private fun StoryCanvas(
    draft: StoryDraft,
    photo: Bitmap?,
    colors: Pair<Int, Int>,
    video: StoryVideo?,
    part: LongRange,
    muted: Boolean,
    drawing: Boolean,
    color: Int,
    pen: Float,
    hint: Boolean,
    onChange: (StoryDraft) -> Unit,
    onLive: (StoryDraft) -> Unit,
    onEditLabel: (Label) -> Unit,
    onTapEmpty: () -> Unit,
) {
    val latest by rememberUpdatedState(draft)
    val live = remember { mutableStateListOf<Offset>() }
    var overTrash by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val trashZone = with(density) { 96.dp.toPx() }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // The biggest 9:16 box that fits.
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        val w = min(boxW, boxH * 9f / 16f)
        val h = w * 16f / 9f
        Box(Modifier.size(with(density) { w.toDp() }, with(density) { h.toDp() }).clip(RoundedCornerShape(16.dp)).background(Color.Black)) {
            video?.let { VideoPreview(it, part, muted, draft, w, h) }
            androidx.compose.foundation.Canvas(
                Modifier.fillMaxSize().pointerInput(drawing, color, pen, w, h, photo) {
                    val slop = viewConfiguration.touchSlop
                    fun norm(p: Offset) = Offset(p.x / w, p.y / h)
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (drawing) {
                            live.clear()
                            live.add(norm(down.position))
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                live.add(norm(change.position))
                                change.consume()
                            }
                            if (live.isNotEmpty()) onChange(latest.copy(strokes = latest.strokes + Stroke(color, pen, live.toList())))
                            live.clear()
                            return@awaitEachGesture
                        }
                        val start = latest
                        val hit = start.labels.lastOrNull { SceneArt.hit(it, down.position, w, h) }
                        if (hit == null) {
                            // The photo moves and sizes with one or two fingers; a tap starts writing.
                            var travelled = 0f
                            var d = start
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.changes.none { it.pressed }) break
                                val pan = event.calculatePan()
                                val zoom = event.calculateZoom()
                                travelled += pan.getDistance() + abs(zoom - 1f) * 200f
                                if ((photo != null || video != null) && travelled > slop) {
                                    d = d.copy(
                                        photoX = (d.photoX + pan.x / w).coerceIn(-0.5f, 1.5f),
                                        photoY = (d.photoY + pan.y / h).coerceIn(-0.5f, 1.5f),
                                        photoScale = (d.photoScale * zoom).coerceIn(0.3f, 6f),
                                    )
                                    onLive(d)
                                }
                                event.changes.forEach { it.consume() }
                            }
                            when {
                                travelled <= slop -> onTapEmpty()
                                photo != null || video != null -> { onLive(start); onChange(d) }
                            }
                            return@awaitEachGesture
                        }
                        var label: Label = hit
                        var moved = false
                        moving = true
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.none { it.pressed }) break
                            val pan = event.calculatePan()
                            val zoom = event.calculateZoom()
                            val turn = event.calculateRotation()
                            if (pan.getDistance() > 0.5f || abs(zoom - 1f) > 0.002f || abs(turn) > 0.1f) {
                                moved = true
                                label = label.copy(
                                    x = label.x + pan.x / w,
                                    y = label.y + pan.y / h,
                                    scale = (label.scale * zoom).coerceIn(0.3f, 8f),
                                    rotation = label.rotation + turn,
                                )
                                onLive(latest.copy(labels = latest.labels.map { if (it.id == label.id) label else it }))
                            }
                            overTrash = moved && (event.changes.firstOrNull()?.position?.y ?: 0f) > size.height - trashZone
                            event.changes.forEach { it.consume() }
                        }
                        moving = false
                        val dropped = overTrash
                        overTrash = false
                        when {
                            !moved -> {
                                onLive(start)
                                if (!label.emoji) onEditLabel(label)
                            }
                            dropped -> {
                                onLive(start)
                                onChange(start.copy(labels = start.labels.filterNot { it.id == label.id }))
                            }
                            else -> {
                                val end = latest
                                onLive(start)
                                onChange(end)
                            }
                        }
                    }
                },
            ) {
                drawIntoCanvas { c ->
                    val inProgress = if (live.isNotEmpty()) listOf(Stroke(color, pen, live.toList())) else emptyList()
                    StoryArt.draw(c.nativeCanvas, draft, photo, if (video == null) colors else null, inProgress, size.width, size.height)
                }
            }
            if (hint) {
                Text(
                    "Tap to type", color = Color.White.copy(alpha = 0.75f), fontSize = 28.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            if (moving) {
                Surface(
                    shape = CircleShape, color = if (overTrash) Color(0xFFF2554A) else Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp).size(if (overTrash) 60.dp else 50.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) { Icon(TalkoraIcons.Trash, contentDescription = "Remove", tint = Color.White, modifier = Modifier.size(22.dp)) }
                }
            }
        }
    }
}

/** Plays the chosen part of the video over and over, fitted inside the story like the shared one will be. */
@Composable
private fun VideoPreview(video: StoryVideo, part: LongRange, muted: Boolean, draft: StoryDraft, w: Float, h: Float) {
    val context = LocalContext.current
    val player = remember(video.uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(video.uri))
            repeatMode = Player.REPEAT_MODE_ALL
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) { player.pause() }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { player.play() }
    LaunchedEffect(muted) { player.volume = if (muted) 0f else 1f }
    LaunchedEffect(part.first) { player.seekTo(part.first) }
    LaunchedEffect(part) {
        while (true) {
            val at = player.currentPosition
            if (at >= part.last || at < part.first - 250) player.seekTo(part.first)
            delay(80)
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { TextureView(it).also { view -> player.setVideoTextureView(view) } },
            onRelease = { player.clearVideoTextureView(it) },
            // Moved and sized with the fingers, as it will be in the shared video.
            modifier = Modifier.aspectRatio(video.width.toFloat() / video.height).graphicsLayer {
                scaleX = draft.photoScale
                scaleY = draft.photoScale
                translationX = (draft.photoX - 0.5f) * w
                translationY = (draft.photoY - 0.5f) * h
            },
        )
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrimBar(video: StoryVideo, part: LongRange, onChange: (Long, Long) -> Unit) {
    fun time(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
            Row(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 10.dp).clip(RoundedCornerShape(8.dp))) {
                video.frames.forEach { f ->
                    Image(f.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                }
            }
            RangeSlider(
                value = part.first.toFloat()..part.last.toFloat(),
                onValueChange = { r -> onChange(r.start.toLong(), r.endInclusive.toLong()) },
                valueRange = 0f..video.durationMs.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = Color.White, activeTrackColor = Color.White.copy(alpha = 0.35f), inactiveTrackColor = Color.Black.copy(alpha = 0.55f),
                ),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Choose the part of the video to share" },
            )
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
            Text(time(part.first), color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("${(part.last - part.first + 500) / 1000}s", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text(time(part.last), color = Color.White, fontSize = 13.sp)
        }
        Spacer(Modifier.width(1.dp))
    }
}
