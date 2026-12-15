package com.talkora.core.calling

import android.content.Context
import android.view.View
import com.talkora.core.contracts.GroupCallVideo
import com.talkora.core.contracts.UserId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.webrtc.VideoTrack

/**
 * The pictures in a group call's tiles. Each is drawn with the rest of the screen, so the tiles keep their
 * rounded corners and scroll with the grid. Used on the main thread.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class GroupCallSurfaces(
    private val rtc: Rtc,
    private val calls: GroupCallController,
    private val scope: CoroutineScope,
) : GroupCallVideo {
    private class Shown(val job: Job, val view: TextureVideoView, var track: VideoTrack?)

    private val shown = mutableMapOf<View, Shown>()

    override fun createLocalView(context: Context): View {
        val view = show(context, calls.localVideo)
        val entry = shown.getValue(view)
        scope.launch(entry.job + Dispatchers.Main.immediate) {
            // Like a mirror, but only when filming oneself.
            calls.current.map { it?.frontCamera != false }.distinctUntilChanged().collect { entry.view.setMirror(it) }
        }
        return view
    }

    override fun createMemberView(context: Context, user: UserId): View =
        show(context, calls.sessions.map { it[user.value] }.distinctUntilChanged().flatMapLatest { it?.remoteVideo ?: flowOf(null) })

    private fun show(context: Context, tracks: Flow<VideoTrack?>): View {
        val view = TextureVideoView(context, rtc.egl.eglBaseContext)
        val entry = Shown(Job(), view, null)
        shown[view] = entry
        scope.launch(entry.job + Dispatchers.Main.immediate) {
            tracks.collect { track ->
                entry.track?.let { old -> runCatching { old.removeSink(view) } }
                entry.track = track
                track?.addSink(view)
            }
        }
        return view
    }

    override fun release(view: View) {
        val entry = shown.remove(view) ?: return
        entry.job.cancel()
        // The track may already be gone with its call.
        entry.track?.let { runCatching { it.removeSink(entry.view) } }
        entry.view.release()
    }
}
