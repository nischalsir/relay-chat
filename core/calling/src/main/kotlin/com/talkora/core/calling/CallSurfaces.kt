package com.talkora.core.calling

import android.content.Context
import android.view.View
import com.talkora.core.contracts.CallVideoSurfaces
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSink
import org.webrtc.VideoTrack

/** Used on the main thread. A view may be made before its picture exists. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class CallSurfaces(private val rtc: Rtc, private val calls: CallController, private val scope: CoroutineScope) :
    CallVideoSurfaces {
    private class Shown(val job: Job, val sink: VideoSink, val release: () -> Unit, var track: VideoTrack?)

    private val shown = mutableMapOf<View, Shown>()

    override fun createLocalView(context: Context, small: Boolean): View {
        val view = renderer(context, small, calls.session.map { it?.localVideo })
        // A full-screen picture of oneself still sits under a small one of the other person.
        (view as? SurfaceViewRenderer)?.setZOrderMediaOverlay(true)
        shown.getValue(view).let { entry ->
            scope.launch(entry.job + Dispatchers.Main.immediate) {
                // Like a mirror, but only when filming oneself.
                calls.current.collect { call ->
                    val mirror = call?.frontCamera != false
                    when (view) {
                        is SurfaceViewRenderer -> view.setMirror(mirror)
                        is TextureVideoView -> view.setMirror(mirror)
                    }
                }
            }
        }
        return view
    }

    override fun createRemoteView(context: Context, small: Boolean): View =
        renderer(context, small, calls.session.flatMapLatest { it?.remoteVideo ?: flowOf(null) })

    /** Small pictures are drawn with the screen, so they show above a big one and keep their rounded corners. */
    private fun renderer(context: Context, small: Boolean, tracks: Flow<VideoTrack?>): View {
        val view: View
        val sink: VideoSink
        val release: () -> Unit
        if (small) {
            val texture = TextureVideoView(context, rtc.egl.eglBaseContext)
            view = texture; sink = texture; release = texture::release
        } else {
            val surface = SurfaceViewRenderer(context)
            surface.init(rtc.egl.eglBaseContext, null)
            surface.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            surface.setEnableHardwareScaler(true)
            view = surface; sink = surface; release = surface::release
        }
        val entry = Shown(Job(), sink, release, null)
        shown[view] = entry
        scope.launch(entry.job + Dispatchers.Main.immediate) {
            tracks.collect { track ->
                entry.track?.let { old -> runCatching { old.removeSink(sink) } }
                entry.track = track
                track?.addSink(sink)
            }
        }
        return view
    }

    override fun release(view: View) {
        val entry = shown.remove(view) ?: return
        entry.job.cancel()
        // The track may already be gone with its call.
        entry.track?.let { runCatching { it.removeSink(entry.sink) } }
        entry.release()
    }
}
