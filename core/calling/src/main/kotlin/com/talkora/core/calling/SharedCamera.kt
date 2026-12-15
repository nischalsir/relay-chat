package com.talkora.core.calling

import android.content.Context
import org.webrtc.CameraVideoCapturer
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

/**
 * One camera for a whole group call. A group call is a connection to each other person, and a camera can only be
 * opened once, so every connection sends this same picture. It is smaller than a one-to-one call's, because each
 * connection encodes its own copy of it.
 */
internal class SharedCamera(private val context: Context, rtc: Rtc, private val makeCamera: () -> VideoCapturer?) {
    val source: VideoSource = rtc.factory.createVideoSource(false)
    val track: VideoTrack = rtc.factory.createVideoTrack("video", source).also { it.setEnabled(false) }
    private val helper: SurfaceTextureHelper = SurfaceTextureHelper.create("group-camera", rtc.egl.eglBaseContext)
    private var capturer: VideoCapturer? = null
    private var capturing = false
    private var released = false

    /** Filming now. */
    val on: Boolean
        @Synchronized get() = capturing && !released

    @Volatile var front = true
        private set

    /** Turns the camera on or off; true when it is filming afterwards. */
    @Synchronized
    fun set(on: Boolean): Boolean {
        if (released) return false
        if (on && !capturing) {
            val camera = capturer ?: makeCamera()?.also {
                it.initialize(helper, context, source.capturerObserver)
                capturer = it
            } ?: return false
            camera.startCapture(WIDTH, HEIGHT, FPS)
            capturing = true
        } else if (!on && capturing) {
            stopCapture()
        }
        track.setEnabled(capturing)
        return capturing
    }

    @Synchronized
    fun switch(done: (front: Boolean) -> Unit) {
        if (released) return
        (capturer as? CameraVideoCapturer)?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(front: Boolean) {
                this@SharedCamera.front = front
                done(front)
            }

            override fun onCameraSwitchError(error: String?) = Unit
        })
    }

    /** After every connection that sends it has closed. */
    @Synchronized
    fun release() {
        if (released) return
        if (capturing) stopCapture()
        released = true
        capturer?.dispose()
        track.dispose()
        source.dispose()
        helper.dispose()
    }

    private fun stopCapture() {
        try {
            capturer?.stopCapture()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: RuntimeException) {
        }
        capturing = false
    }

    private companion object {
        const val WIDTH = 640
        const val HEIGHT = 480
        const val FPS = 24
    }
}
