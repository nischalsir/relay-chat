package com.talkora.ui.capture

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.talkora.ui.components.SoftCircleIconButton
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.coroutines.resume

private const val MIN_PART_MS = 1_000L

private class TrimSource(val durationMs: Long, val frames: List<Bitmap>)

/**
 * Cut a video before sending: drag the two ends of the strip to keep the part between them. [onDone] gets the cut
 * copy, or the same video when nothing was cut.
 */
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoTrimmer(source: Uri, onDone: (Uri) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var video by remember(source) { mutableStateOf<TrimSource?>(null) }
    var failed by remember(source) { mutableStateOf(false) }
    var part by remember(source) { mutableStateOf(0L..0L) }
    var still by remember(source) { mutableStateOf<Bitmap?>(null) }
    var saving by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(source) {
        val loaded = withContext(Dispatchers.IO) { loadTrimSource(context, source) }
        if (loaded == null) failed = true else {
            video = loaded
            part = 0L..loaded.durationMs
        }
    }
    // The picture where the kept part starts, so the cut can be seen. Keyed on video too so initial open loads,
    // and debounced once a frame is visible so dragging the handle does not thrash MediaMetadataRetriever.
    LaunchedEffect(source, video, part.first) {
        if (video == null) return@LaunchedEffect
        if (still != null) kotlinx.coroutines.delay(90)
        still = withContext(Dispatchers.IO) { frameAt(context, source, part.first) }
    }

    Dialog(
        onDismissRequest = { if (!saving) onCancel() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF0B0D10))
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SoftCircleIconButton(
                    icon = TalkoraIcons.Close,
                    contentDescription = "Cancel",
                    containerColor = Color.White.copy(alpha = 0.14f),
                    iconTint = Color.White,
                    onClick = { if (!saving) onCancel() },
                )
                Text(
                    "Trim video",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                )
                val v = video
                Surface(
                    onClick = {
                        if (v != null && !saving) {
                            if (part.first == 0L && part.last >= v.durationMs) {
                                onDone(source)
                            } else {
                                saving = true
                                val keep = part
                                scope.launch {
                                    val cut = cutVideo(context, source, keep) { progress = it }
                                    saving = false
                                    if (cut != null) onDone(cut) else failed = true
                                }
                            }
                        }
                    },
                    shape = CircleShape,
                    color = TalkoraTheme.colors.accent,
                ) {
                    Text(
                        "Done",
                        color = TalkoraTheme.colors.onAccent,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                    )
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                val picture = still
                when {
                    failed -> Text(
                        "This video can't be trimmed on this phone.",
                        color = Color.White,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    picture != null -> Image(
                        picture.asImageBitmap(),
                        contentDescription = "Start of the kept part",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)),
                    )
                    else -> CircularProgressIndicator(color = Color.White)
                }
                if (saving) {
                    Box(
                        Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(color = Color.White)
                            Text("Cutting… ${(progress * 100).toInt()}%", color = Color.White)
                        }
                    }
                }
            }

            video?.let { v ->
                fun time(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 20.dp)) {
                    Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) {
                        Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 10.dp).clip(RoundedCornerShape(8.dp))) {
                            v.frames.forEach { f ->
                                Image(
                                    f.asImageBitmap(),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                )
                            }
                        }
                        RangeSlider(
                            value = part.first.toFloat()..part.last.toFloat(),
                            enabled = !saving,
                            onValueChange = { r ->
                                val s = r.start.toLong().coerceIn(0, v.durationMs)
                                val e = r.endInclusive.toLong().coerceIn(0, v.durationMs)
                                if (e - s >= MIN_PART_MS) part = s..e
                            },
                            valueRange = 0f..v.durationMs.toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White.copy(alpha = 0.35f),
                                inactiveTrackColor = Color.Black.copy(alpha = 0.55f),
                            ),
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Choose the part of the video to send" },
                        )
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
                        Text(time(part.first), color = Color.White, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        Text(
                            time(part.last - part.first),
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(time(part.last), color = Color.White, fontSize = 13.sp)
                    }
                    Spacer(Modifier.width(1.dp))
                }
            }
        }
    }
}

private fun loadTrimSource(context: Context, uri: Uri): TrimSource? {
    val reader = MediaMetadataRetriever()
    return try {
        reader.setDataSource(context, uri)
        val duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > MIN_PART_MS }
            ?: return null
        val frames = (0 until 8).mapNotNull { i ->
            reader.getFrameAtTime(duration * 1000 * i / 8, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { small(it, 120f) }
        }
        TrimSource(duration, frames)
    } catch (_: RuntimeException) {
        null
    } finally {
        reader.release()
    }
}

private fun frameAt(context: Context, uri: Uri, ms: Long): Bitmap? {
    val reader = MediaMetadataRetriever()
    return try {
        reader.setDataSource(context, uri)
        reader.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { small(it, 1080f) }
    } catch (_: RuntimeException) {
        null
    } finally {
        reader.release()
    }
}

private fun small(frame: Bitmap, side: Float): Bitmap {
    val scale = side / maxOf(frame.width, frame.height)
    if (scale >= 1f) return frame
    return Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt().coerceAtLeast(1), (frame.height * scale).toInt().coerceAtLeast(1), true)
        .also { if (it !== frame) frame.recycle() }
}

/** Keeps [part] of the video, picture and sound as they are. Media3 must be driven from the main thread. */
@OptIn(UnstableApi::class)
private suspend fun cutVideo(context: Context, source: Uri, part: LongRange, onProgress: (Float) -> Unit): Uri? {
    val target = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "edits").apply { mkdirs() }
        File(folder, UUID.randomUUID().toString() + ".mp4")
    }
    return withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { waiting ->
            val clip = MediaItem.Builder().setUri(source).setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(part.first).setEndPositionMs(part.last).build(),
            ).build()
            val handler = Handler(Looper.getMainLooper())
            var tick: Runnable? = null
            val transformer = Transformer.Builder(context)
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
            transformer.start(EditedMediaItem.Builder(clip).build(), target.path)
            val holder = ProgressHolder()
            tick = object : Runnable {
                override fun run() {
                    if (!waiting.isActive) return
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                    handler.postDelayed(this, 200)
                }
            }
            handler.post(tick!!)
            waiting.invokeOnCancellation {
                handler.post {
                    tick?.let(handler::removeCallbacks)
                    transformer.cancel()
                    target.delete()
                }
            }
        }
    }
}
