package com.talkora.ui.conversation

import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/** Plays one video. Pauses when the app is left, and frees the decoder when closed. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun VideoPlayer(
    uri: Uri,
    modifier: Modifier = Modifier,
    play: Boolean = true,
    controls: Boolean = true,
    onDuration: ((Long) -> Unit)? = null,
    onReady: ((Boolean) -> Unit)? = null,
    onEnded: (() -> Unit)? = null,
    /** Fills its space, cutting off the edges, instead of fitting inside it. */
    zoom: Boolean = false,
    /** How far it has played, from 0 to 1, a few times a second. */
    onPosition: ((Float) -> Unit)? = null,
) {
    val context = LocalContext.current
    val latestPlay by rememberUpdatedState(play)
    val latestDuration by rememberUpdatedState(onDuration)
    val latestReady by rememberUpdatedState(onReady)
    val latestEnded by rememberUpdatedState(onEnded)
    val player = remember(uri) {
        ExoPlayer.Builder(context).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setMediaItem(MediaItem.fromUri(uri))
            prepare()
            playWhenReady = play
            if (!play) seekTo(1) // Shows its first picture.
        }
    }
    LaunchedEffect(player, play) {
        player.playWhenReady = play
    }
    if (onPosition != null) {
        val latestPosition by rememberUpdatedState(onPosition)
        LaunchedEffect(player) {
            while (true) {
                val length = player.duration
                if (length > 0) latestPosition(player.currentPosition.toFloat() / length)
                kotlinx.coroutines.delay(50)
            }
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                latestReady?.invoke(state == Player.STATE_READY)
                if (state == Player.STATE_READY && player.duration > 0L) {
                    latestDuration?.invoke(player.duration)
                }
                if (state == Player.STATE_ENDED) {
                    latestEnded?.invoke()
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    var wasPlayingBeforePause by remember(player) { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        wasPlayingBeforePause = player.isPlaying || (player.playWhenReady && player.playbackState != Player.STATE_ENDED)
        player.pause()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (latestPlay && wasPlayingBeforePause && player.playbackState != Player.STATE_ENDED) {
            player.play()
        }
        wasPlayingBeforePause = false
    }
    androidx.compose.foundation.layout.Box(modifier.fillMaxSize()) {
        AndroidView(
            factory = {
                PlayerView(it).apply {
                    // Our own glass controls draw on top; the platform's controller stays off.
                    useController = false
                    if (zoom) resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    isClickable = false
                    isFocusable = false
                }
            },
            update = { it.player = player },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        if (controls) KitVideoControls(player)
    }
}

/**
 * The iOS player's controls: a big glass play / pause button in the middle, and a glass bar at the bottom with the
 * time gone, a thin seek line and the time left. A tap shows or hides them; they hide by themselves while playing.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun KitVideoControls(player: ExoPlayer) {
    var shown by remember(player) { mutableStateOf(true) }
    var playing by remember(player) { mutableStateOf(player.isPlaying) }
    var position by remember(player) { mutableStateOf(0L) }
    var duration by remember(player) { mutableStateOf(0L) }
    var dragging by remember(player) { mutableStateOf<Float?>(null) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition.coerceAtLeast(0L)
            duration = player.duration.takeIf { it > 0L } ?: 0L
            kotlinx.coroutines.delay(200)
        }
    }
    LaunchedEffect(shown, playing) {
        if (shown && playing) { kotlinx.coroutines.delay(2800); shown = false }
    }
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    androidx.compose.foundation.layout.Box(
        Modifier
            .fillMaxSize()
            .clickable(interactionSource = interaction, indication = null) { shown = !shown },
    ) {
        androidx.compose.animation.AnimatedVisibility(
            visible = shown || !playing,
            enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.scaleIn(initialScale = 0.85f),
            exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.scaleOut(targetScale = 0.85f),
            modifier = Modifier.align(androidx.compose.ui.Alignment.Center),
        ) {
            androidx.compose.material3.Surface(
                onClick = {
                    if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                    if (player.isPlaying) player.pause() else player.play()
                    shown = true
                },
                shape = androidx.compose.foundation.shape.CircleShape,
                color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.38f),
                border = androidx.compose.foundation.BorderStroke(0.5.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.25f)),
                modifier = Modifier.size(72.dp),
            ) {
                androidx.compose.foundation.layout.Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                    androidx.compose.material3.Icon(
                        if (playing) com.talkora.ui.icons.TalkoraIcons.Pause else com.talkora.ui.icons.TalkoraIcons.Play,
                        contentDescription = if (playing) "Pause" else "Play",
                        tint = androidx.compose.ui.graphics.Color.White,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = shown || !playing,
            enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { it / 2 },
            exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { it / 2 },
            modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter),
        ) {
            androidx.compose.foundation.layout.Row(
                Modifier
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.42f))
                    .border(0.5.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.22f), androidx.compose.foundation.shape.CircleShape)
                    .padding(horizontal = 16.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                val shownPos = dragging?.let { (it * duration).toLong() } ?: position
                androidx.compose.material3.Text(clock(shownPos), color = androidx.compose.ui.graphics.Color.White, fontSize = 13.sp)
                androidx.compose.material3.Slider(
                    value = dragging ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                    onValueChange = { dragging = it; shown = true },
                    onValueChangeFinished = {
                        dragging?.let { player.seekTo((it * duration).toLong()) }
                        dragging = null
                    },
                    // A thin rounded line with a round thumb, not the default thick bar, gap and end dot.
                    thumb = {
                        androidx.compose.foundation.layout.Box(
                            Modifier.size(14.dp).clip(androidx.compose.foundation.shape.CircleShape)
                                .background(androidx.compose.ui.graphics.Color.White),
                        )
                    },
                    track = { state ->
                        val span = state.valueRange.endInclusive - state.valueRange.start
                        val fraction = if (span > 0f) ((state.value - state.valueRange.start) / span).coerceIn(0f, 1f) else 0f
                        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                            val y = size.height / 2
                            val cap = androidx.compose.ui.graphics.StrokeCap.Round
                            drawLine(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.3f), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), size.height, cap)
                            if (fraction > 0f) drawLine(androidx.compose.ui.graphics.Color.White, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width * fraction, y), size.height, cap)
                        }
                    },
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                )
                androidx.compose.material3.Text(
                    "-" + clock((duration - shownPos).coerceAtLeast(0L)),
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.8f), fontSize = 13.sp,
                )
            }
        }
    }
}

private fun clock(ms: Long): String {
    val total = ms / 1000
    return "%d:%02d".format(total / 60, total % 60)
}
