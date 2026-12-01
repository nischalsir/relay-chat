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
import org.webrtc.VideoTrack

/** Used on the main thread. A view may be made before its picture exists. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class CallSurfaces(private val rtc: Rtc, private val calls: CallController, private val scope: CoroutineScope) :
    CallVideoSurfaces {
    private class Shown(val job: Job, var track: VideoTrack?)

    private val shown = mutableMapOf<SurfaceViewRenderer, Shown>()

    override fun createLocalView(context: Context): View {
        val view = renderer(context, calls.session.map { it?.localVideo })
        view.setZOrderMediaOverlay(true)
        shown.getValue(view).let { entry ->
            scope.launch(entry.job + Dispatchers.Main.immediate) {
                // Like a mirror, but only when filming oneself.
                calls.current.collect { view.setMirror(it?.frontCamera != false) }
            }
        }
        return view
    }

    override fun createRemoteView(context: Context): View =
        renderer(context, calls.session.flatMapLatest { it?.remoteVideo ?: flowOf(null) })

    private fun renderer(context: Context, tracks: Flow<VideoTrack?>): SurfaceViewRenderer {
        val view = SurfaceViewRenderer(context)
        view.init(rtc.egl.eglBaseContext, null)
        view.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
        view.setEnableHardwareScaler(true)
        val entry = Shown(Job(), null)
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
        val entry = shown.remove(view as? SurfaceViewRenderer ?: return) ?: return
        entry.job.cancel()
        // The track may already be gone with its call.
        entry.track?.let { runCatching { it.removeSink(view) } }
        view.release()
    }
}
