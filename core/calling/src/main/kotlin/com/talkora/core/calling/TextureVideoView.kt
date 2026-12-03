package com.talkora.core.calling

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.TextureView
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A video picture drawn together with the rest of the screen. Unlike a SurfaceView it can sit on top of another
 * picture and keeps the rounded corners it is clipped to. Fills its box, cropping what doesn't fit.
 */
internal class TextureVideoView(context: Context, egl: EglBase.Context) :
    TextureView(context), VideoSink, TextureView.SurfaceTextureListener {
    private val renderer = EglRenderer("small-video")

    init {
        renderer.init(egl, EglBase.CONFIG_PLAIN, GlRectDrawer())
        surfaceTextureListener = this
    }

    fun setMirror(mirror: Boolean) = renderer.setMirror(mirror)

    override fun onFrame(frame: VideoFrame) = renderer.onFrame(frame)

    private fun fit(width: Int, height: Int) {
        if (width > 0 && height > 0) renderer.setLayoutAspectRatio(width.toFloat() / height)
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        fit(width, height)
        renderer.createEglSurface(surface)
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = fit(width, height)

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        // The texture may only go once the renderer has stopped drawing into it.
        val done = CountDownLatch(1)
        renderer.releaseEglSurface { done.countDown() }
        done.await(1, TimeUnit.SECONDS)
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    fun release() = renderer.release()
}
