package com.talkora.ui.conversation

import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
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
@Composable
internal fun VideoPlayer(
    uri: Uri,
    modifier: Modifier = Modifier,
    play: Boolean = true,
    controls: Boolean = true,
    onDuration: ((Long) -> Unit)? = null,
    onReady: ((Boolean) -> Unit)? = null,
    onEnded: (() -> Unit)? = null,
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
    AndroidView(
        factory = {
            PlayerView(it).apply {
                useController = controls
                if (controls) {
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                } else {
                    isClickable = false
                    isFocusable = false
                }
            }
        },
        update = {
            it.useController = controls
            it.player = player
        },
        onRelease = { it.player = null },
        modifier = modifier.fillMaxSize(),
    )
}
