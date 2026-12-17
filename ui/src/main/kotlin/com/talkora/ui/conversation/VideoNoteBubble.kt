package com.talkora.ui.conversation

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.talkora.core.contracts.Attachment
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.TransferState
import com.talkora.ui.components.formatDurationMs
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme

/** Fetches a message's video to this phone and hands back where it is, or null when it could not be fetched. */
internal val LocalVideoNoteFile = staticCompositionLocalOf<((MediaRef, (Uri?) -> Unit) -> Unit)?> { null }

/** Only one video message plays at a time: starting one stops the one before. */
private val playingNote = mutableStateOf<Any?>(null)

/**
 * A video message: a circle with its first picture, which plays right there in the chat on a tap, with sound, and a
 * ring that fills as it plays. Another tap stops it. Without a way to fetch the video here it opens like any video.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun VideoNoteBubble(attachment: Attachment, selectionMode: Boolean, onOpen: () -> Unit, onSelect: () -> Unit, onLongClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    val fetch = LocalVideoNoteFile.current
    val key: Any = attachment.ref ?: attachment.localPreview ?: attachment.fileName
    val playing = playingNote.value == key
    var file by remember(key) { mutableStateOf<Uri?>(null) }
    var loading by remember(key) { mutableStateOf(false) }
    var progress by remember(key) { mutableFloatStateOf(0f) }
    var length by remember(key) { mutableStateOf(attachment.durationMs ?: 0L) }

    val context = androidx.compose.ui.platform.LocalContext.current
    var mounted by remember { mutableStateOf(true) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { mounted = false } }
    fun toggle() {
        if (playing) {
            playingNote.value = null
            return
        }
        // My own, still on this phone, plays at once.
        val here = file ?: attachment.localPreview?.takeIf { attachment.ref == null || attachment.transfer !is TransferState.NotDownloaded }
        if (here != null) {
            file = here
            playingNote.value = key
            return
        }
        val ref = attachment.ref
        if (fetch == null || ref == null) return onOpen()
        loading = true
        fetch(ref) { uri ->
            loading = false
            if (!mounted) return@fetch
            if (uri != null) {
                file = uri
                playingNote.value = key
            } else {
                android.widget.Toast.makeText(context, "Couldn't load video message", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    val side = 216.dp
    Box(
        Modifier
            .size(side)
            .semantics { contentDescription = if (playing) "Stop video message" else "Play video message" }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null,
                onClick = { if (selectionMode) onSelect() else toggle() }, onLongClick = onLongClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(side - 10.dp).clip(CircleShape).background(colors.surfaceBorder), contentAlignment = Alignment.Center) {
            val shown = file
            if (playing && shown != null) {
                VideoPlayer(
                    uri = shown, play = true, controls = false,
                    onDuration = { length = it },
                    onEnded = { if (playingNote.value == key) playingNote.value = null },
                    zoom = true,
                    onPosition = { progress = it },
                )
            } else {
                AsyncImage(
                    model = attachment.localPreview ?: attachment.thumbnail,
                    contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                )
                if (attachment.transfer is TransferState.InProgress || loading) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
                } else {
                    Box(Modifier.size(46.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                        Icon(TalkoraIcons.Play, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
        // The ring: thin and quiet at rest, filling in the accent colour while it plays.
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 3.5.dp.toPx()
            drawCircle(colors.accent.copy(alpha = 0.22f), radius = size.minDimension / 2 - stroke / 2, style = Stroke(stroke))
            if (playing) {
                drawArc(
                    colors.accent, startAngle = -90f, sweepAngle = 360f * progress.coerceIn(0f, 1f), useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
                    size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
        }
        if (length > 0) {
            Surface(
                shape = CircleShape, color = Color.Black.copy(alpha = 0.5f),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
            ) {
                Text(
                    formatDurationMs(if (playing) (length * (1f - progress)).toLong() else length),
                    color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
    // Scrolled away or the screen closed: it stops.
    androidx.compose.runtime.DisposableEffect(key) { onDispose { if (playingNote.value == key) playingNote.value = null } }
    LaunchedEffect(playing) { if (!playing) progress = 0f }
}
