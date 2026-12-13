package com.talkora.ui.wallet

import android.content.Context
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Filament
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Renderer
import com.google.android.filament.SwapChain
import com.google.android.filament.Texture
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The 3D gifts: a glTF model (assets/gifts/<id>/model.glb) drawn live with Filament, Google's open-source
 * (Apache 2.0) renderer, over a see-through background so the chat or the gift scene shows behind it.
 *
 * Each view has its own small renderer that starts when the view appears and is torn down when it leaves, so only
 * the 3D gifts on screen use the GPU. The model plays its own built-in animation on a loop; with [playing] false it
 * holds its first pose. If the phone can't start the renderer, [onFailed] runs once so the caller can show the
 * gift's still picture instead.
 */
@Composable
fun Gift3DView(
    modelPath: String,
    modifier: Modifier = Modifier,
    playing: Boolean = true,
    onFailed: () -> Unit = {},
) {
    val context = LocalContext.current
    val holder = remember(modelPath) { arrayOfNulls<GiftModelRenderer>(1) }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextureView(ctx).also { tv ->
                tv.isOpaque = false
                holder[0] = GiftModelRenderer.start(ctx, modelPath, tv, onFailed)
            }
        },
        update = { holder[0]?.playing = playing },
    )
    DisposableEffect(modelPath, context) {
        onDispose {
            holder[0]?.release()
            holder[0] = null
        }
    }
}

/** Loads Filament's native code once. False when this phone can't run it. */
internal object Filament3D {
    @Volatile private var state = 0 // 0 not tried, 1 ready, -1 failed

    fun ready(): Boolean {
        if (state == 0) synchronized(this) {
            if (state == 0) {
                state = runCatching {
                    Filament.init()
                    Gltfio.init()
                    1
                }.getOrElse {
                    Log.w("RelayGifts", "3D gifts are off: the renderer didn't load", it)
                    -1
                }
            }
        }
        return state == 1
    }
}

/** The studio lighting the gifts are lit by: assets/gifts/studio.ibl, made by tools/giftart/ibl.py. */
private class StudioLight(val sh: FloatArray, val size: Int, val levels: Int, val faces: List<ByteBuffer>) {
    companion object {
        @Volatile private var cached: StudioLight? = null

        fun load(context: Context, path: String): StudioLight? = cached ?: runCatching {
            val bytes = context.assets.open(path).use { it.readBytes() }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(4).also { buf.get(it) }
            require(String(magic, Charsets.US_ASCII) == "RIBL") { "not a Relay lighting file" }
            require(buf.int == 1) { "unknown lighting version" }
            val size = buf.int
            val levels = buf.int
            val sh = FloatArray(27) { buf.float }
            val faces = (0 until levels).map { level ->
                val n = (size shr level).coerceAtLeast(1)
                val len = n * n * 6 * 3 * 2 // six faces of RGB half floats
                val out = ByteBuffer.allocateDirect(len).order(ByteOrder.nativeOrder())
                val slice = bytes.copyOfRange(buf.position(), buf.position() + len)
                buf.position(buf.position() + len)
                out.put(slice).flip()
                out
            }
            StudioLight(sh, size, levels, faces)
        }.onFailure { Log.w("RelayGifts", "gift lighting $path didn't load", it) }.getOrNull()?.also { cached = it }
    }
}

internal class GiftModelRenderer private constructor(
    private val context: Context,
    private val modelPath: String,
    textureView: TextureView,
) : Choreographer.FrameCallback {
    private val engine: Engine = Engine.create()
    private val renderer: Renderer = engine.createRenderer()
    private val scene = engine.createScene()
    private val view: View = engine.createView()
    private val cameraEntity = EntityManager.get().create()
    private val camera: Camera = engine.createCamera(cameraEntity)
    private val sun = EntityManager.get().create()
    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private val materials = UbershaderProvider(engine)
    private val assetLoader = AssetLoader(engine, materials, EntityManager.get())
    private val resourceLoader = ResourceLoader(engine)
    private var swapChain: SwapChain? = null
    private var asset: FilamentAsset? = null
    private var iblTexture: Texture? = null
    private var indirect: IndirectLight? = null
    private var startNanos = 0L
    private var released = false

    @Volatile var playing = true

    init {
        view.scene = scene
        view.camera = camera
        view.blendMode = View.BlendMode.TRANSLUCENT
        renderer.clearOptions = Renderer.ClearOptions().apply {
            clear = true
            setClearColor(0.0, 0.0, 0.0, 0.0)
        }
        camera.setExposure(16f, 1f / 125f, 100f)
        camera.lookAt(0.0, 0.35, 4.4, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0)

        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1f, 0.97f, 0.92f)
            .intensity(70_000f)
            .direction(0.45f, -0.75f, -0.6f)
            .castShadows(false)
            .build(engine, sun)
        scene.addEntity(sun)
        lightWithStudio()

        uiHelper.isOpaque = false
        uiHelper.renderCallback = object : UiHelper.RendererCallback {
            override fun onNativeWindowChanged(surface: Surface) {
                swapChain?.let { engine.destroySwapChain(it) }
                swapChain = engine.createSwapChain(surface, uiHelper.swapChainFlags)
            }

            override fun onDetachedFromSurface() {
                swapChain?.let {
                    engine.destroySwapChain(it)
                    engine.flushAndWait()
                }
                swapChain = null
            }

            override fun onResized(width: Int, height: Int) {
                view.viewport = Viewport(0, 0, width, height)
                val aspect = width.toDouble() / height.coerceAtLeast(1)
                camera.setProjection(30.0, aspect, 0.05, 50.0, Camera.Fov.VERTICAL)
            }
        }
        uiHelper.attachTo(textureView)
        loadModel()
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun lightWithStudio() {
        val light = StudioLight.load(context, GiftAssets.iblPath(context)) ?: return
        runCatching {
            val tex = Texture.Builder()
                .width(light.size)
                .height(light.size)
                .levels(light.levels)
                .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
                .format(Texture.InternalFormat.RGB16F)
                .build(engine)
            light.faces.forEachIndexed { level, data ->
                val n = (light.size shr level).coerceAtLeast(1)
                // Filament copies the pixels before the call returns, so the shared buffer can be reused.
                tex.setImage(engine, level, 0, 0, 0, n, n, 6,
                    Texture.PixelBufferDescriptor(data.duplicate(), Texture.Format.RGB, Texture.Type.HALF))
            }
            iblTexture = tex
            indirect = IndirectLight.Builder()
                .reflections(tex)
                .irradiance(3, light.sh)
                .intensity(30_000f)
                .build(engine)
            scene.indirectLight = indirect
        }.onFailure { Log.w("RelayGifts", "gift lighting didn't start", it) }
    }

    private fun loadModel() {
        val bytes = context.assets.open(modelPath).use { it.readBytes() }
        val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes)
        buffer.flip()
        val loaded = assetLoader.createAsset(buffer) ?: error("$modelPath isn't a model Filament can read")
        resourceLoader.loadResources(loaded)
        loaded.releaseSourceData()
        scene.addEntities(loaded.entities)
        asset = loaded

        // Fit the model into a unit box in front of the camera, whatever size it was made at.
        val box = loaded.boundingBox
        val half = box.halfExtent
        val center = box.center
        val s = 1f / maxOf(half[0], half[1], half[2], 0.001f)
        val tm = engine.transformManager
        tm.setTransform(
            tm.getInstance(loaded.root),
            floatArrayOf(
                s, 0f, 0f, 0f,
                0f, s, 0f, 0f,
                0f, 0f, s, 0f,
                -center[0] * s, -center[1] * s, -center[2] * s, 1f,
            ),
        )
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (released) return
        Choreographer.getInstance().postFrameCallback(this)
        if (startNanos == 0L) startNanos = frameTimeNanos
        if (!uiHelper.isReadyToRender) return
        asset?.instance?.animator?.let { animator ->
            if (animator.animationCount > 0) {
                val length = animator.getAnimationDuration(0).coerceAtLeast(0.001f)
                val seconds = if (playing) ((frameTimeNanos - startNanos) / 1_000_000_000.0).toFloat() % length else 0f
                animator.applyAnimation(0, seconds)
                animator.updateBoneMatrices()
            }
        }
        val chain = swapChain ?: return
        if (renderer.beginFrame(chain, frameTimeNanos)) {
            renderer.render(view)
            renderer.endFrame()
        }
    }

    fun release() {
        if (released) return
        released = true
        Choreographer.getInstance().removeFrameCallback(this)
        runCatching {
            uiHelper.detach()
            asset?.let {
                scene.removeEntities(it.entities)
                assetLoader.destroyAsset(it)
            }
            asset = null
            materials.destroyMaterials()
            materials.destroy()
            assetLoader.destroy()
            resourceLoader.destroy()
            indirect?.let { engine.destroyIndirectLight(it) }
            iblTexture?.let { engine.destroyTexture(it) }
            engine.destroyEntity(sun)
            engine.destroyRenderer(renderer)
            engine.destroyView(view)
            engine.destroyScene(scene)
            engine.destroyCameraComponent(cameraEntity)
            EntityManager.get().destroy(cameraEntity)
            EntityManager.get().destroy(sun)
            engine.destroy()
        }.onFailure { Log.w("RelayGifts", "3D gift didn't close cleanly", it) }
    }

    companion object {
        /** Starts a renderer on [view], or returns null (and calls [onFailed]) when 3D can't run here. */
        fun start(context: Context, modelPath: String, view: TextureView, onFailed: () -> Unit): GiftModelRenderer? {
            if (!Filament3D.ready()) {
                onFailed()
                return null
            }
            return runCatching { GiftModelRenderer(context.applicationContext, modelPath, view) }
                .onFailure { Log.w("RelayGifts", "3D gift $modelPath didn't start", it); onFailed() }
                .getOrNull()
        }
    }
}
