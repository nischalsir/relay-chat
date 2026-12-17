package com.talkora.ui.wallet

import android.content.Context
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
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
 * the 3D gifts on screen use the GPU. A model with clips named entry, main and exit plays entry once, then loops
 * main, and plays exit so it ends [endAfterMs] after it started (0 = never ends). A model with other clips loops its
 * first one. With [playing] false it holds a resting pose. If the phone can't start the renderer, [onFailed] runs once so the caller can show the
 * gift's still picture instead.
 */
@Composable
fun Gift3DView(
    modelPath: String,
    modifier: Modifier = Modifier,
    playing: Boolean = true,
    endAfterMs: Long = 0L,
    fitWhilePlaying: Boolean = false,
    onFailed: () -> Unit = {},
) {
    val context = LocalContext.current
    val currentOnFailed by androidx.compose.runtime.rememberUpdatedState(onFailed)
    // Read GLB bytes and studio IBL off the main thread before initializing Filament.
    val preloaded by androidx.compose.runtime.produceState<PreloadedGift3D?>(initialValue = null, modelPath, context) {
        val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val appCtx = context.applicationContext
                val bytes = appCtx.assets.open(modelPath).use { it.readBytes() }
                val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes)
                buffer.flip()
                val light = StudioLight.load(appCtx, GiftAssets.iblPath(appCtx))
                PreloadedGift3D(buffer, light)
            }.getOrNull()
        }
        if (loaded == null) currentOnFailed() else value = loaded
    }
    val ready = preloaded ?: return
    androidx.compose.runtime.key(modelPath) {
        val holder = remember(modelPath) { arrayOfNulls<GiftModelRenderer>(1) }
        AndroidView(
            modifier = modifier,
            factory = { ctx ->
                TextureView(ctx).also { tv ->
                    tv.isOpaque = false
                    holder[0] = GiftModelRenderer.start(ctx, modelPath, ready.glb, ready.light, tv, endAfterMs, fitWhilePlaying, currentOnFailed)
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
}

private class PreloadedGift3D(val glb: ByteBuffer, val light: StudioLight?)

/**
 * Each live 3D gift runs its own renderer, so the chat lets only a few play at once. A gift bubble asks for a slot;
 * one that gets none shows its picture and starts playing as soon as a slot frees up.
 */
internal object Live3DSlots {
    private const val MAX = 3
    private val holders = androidx.compose.runtime.mutableStateListOf<Any>()

    /** How many slots are taken; read it to hear when one frees up. */
    val taken: Int get() = holders.size

    fun take(key: Any): Boolean {
        if (key in holders) return true
        if (holders.size >= MAX) return false
        holders += key
        return true
    }

    fun give(key: Any) {
        holders.remove(key)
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
internal class StudioLight(val sh: FloatArray, val size: Int, val levels: Int, val faces: List<ByteBuffer>) {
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
    private val modelPath: String,
    glbBytes: ByteBuffer,
    studioLight: StudioLight?,
    textureView: TextureView,
    private val endAfterMs: Long,
    private val fitWhilePlaying: Boolean,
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
    private var clips: Clips? = null

    /** Which built-in animation plays when; -1 where the model has none. */
    private class Clips(val entry: Int, val main: Int, val exit: Int, val entryS: Float, val mainS: Float, val exitS: Float)

    @Volatile var playing = true

    init {
        try {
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
            lightWithStudio(studioLight)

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
            loadModel(glbBytes)
            Choreographer.getInstance().postFrameCallback(this)
        } catch (t: Throwable) {
            // Release all native Filament/GPU resources if setup or model loading fails mid-construction.
            release()
            throw t
        }
    }

    private fun lightWithStudio(light: StudioLight?) {
        if (light == null) return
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

    private fun loadModel(buffer: ByteBuffer) {
        val loaded = assetLoader.createAsset(buffer) ?: error("$modelPath isn't a model Filament can read")
        resourceLoader.loadResources(loaded)
        loaded.releaseSourceData()
        scene.addEntities(loaded.entities)
        asset = loaded

        // Fit the model into a unit box in front of the camera, whatever size it was made at. Normally the box is
        // the rest pose's. A gift marked fit "main" spreads out as it plays (steam rising, a dish beside it), so its
        // box covers the whole looping main clip instead and it stays inside the frame.
        val (center, half) = if (fitWhilePlaying) fitBox(loaded) else loaded.boundingBox.let { it.center to it.halfExtent }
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
                val c = clips ?: clipsOf(animator).also { clips = it }
                val t = if (playing) ((frameTimeNanos - startNanos) / 1_000_000_000.0).toFloat() else -1f
                val (index, at) = pick(c, t)
                animator.applyAnimation(index, at)
                animator.updateBoneMatrices()
            }
        }
        val chain = swapChain ?: return
        if (renderer.beginFrame(chain, frameTimeNanos)) {
            renderer.render(view)
            renderer.endFrame()
        }
    }

    /** Centre and half size of the box the model fills through its main clip (its rest pose when it has none). */
    private fun fitBox(a: FilamentAsset): Pair<FloatArray, FloatArray> {
        val rest = a.boundingBox
        val lo = FloatArray(3) { Float.MAX_VALUE }
        val hi = FloatArray(3) { -Float.MAX_VALUE }
        val animator = a.instance?.animator
        if (animator != null && animator.animationCount > 0) {
            val c = clipsOf(animator)
            val rm = engine.renderableManager
            val tm = engine.transformManager
            val local = com.google.android.filament.Box()
            val world = FloatArray(16)
            val steps = 12
            for (k in 0 until steps) {
                animator.applyAnimation(c.main, c.mainS * k / steps)
                animator.updateBoneMatrices()
                for (e in a.renderableEntities) {
                    val ri = rm.getInstance(e)
                    if (ri == 0) continue
                    rm.getAxisAlignedBoundingBox(ri, local)
                    tm.getWorldTransform(tm.getInstance(e), world)
                    val sx = world[0] * world[0] + world[1] * world[1] + world[2] * world[2]
                    if (sx < 1e-8f) continue // scaled away at this moment
                    val ce = local.center
                    val he = local.halfExtent
                    for (corner in 0 until 8) {
                        val x = ce[0] + if (corner and 1 == 0) -he[0] else he[0]
                        val y = ce[1] + if (corner and 2 == 0) -he[1] else he[1]
                        val z = ce[2] + if (corner and 4 == 0) -he[2] else he[2]
                        for (axis in 0 until 3) {
                            val v = world[axis] * x + world[4 + axis] * y + world[8 + axis] * z + world[12 + axis]
                            if (v < lo[axis]) lo[axis] = v
                            if (v > hi[axis]) hi[axis] = v
                        }
                    }
                }
            }
        }
        if (lo[0] > hi[0]) return rest.center to rest.halfExtent // no clip, or nothing visible in it
        return FloatArray(3) { (lo[it] + hi[it]) / 2f } to FloatArray(3) { (hi[it] - lo[it]) / 2f }
    }

    private fun clipsOf(animator: com.google.android.filament.gltfio.Animator): Clips {
        val names = (0 until animator.animationCount).map { animator.getAnimationName(it)?.lowercase().orEmpty() }
        fun find(name: String) = names.indexOf(name)
        val main = find("main").takeIf { it >= 0 } ?: 0
        val entry = find("entry")
        val exit = find("exit")
        fun length(i: Int) = if (i < 0) 0f else animator.getAnimationDuration(i).coerceAtLeast(0.001f)
        return Clips(entry, main, exit, length(entry), length(main), length(exit))
    }

    /** The clip and time to show [t] seconds in; a negative [t] means paused, which shows main's first pose. */
    private fun pick(c: Clips, t: Float): Pair<Int, Float> {
        if (t < 0f) return c.main to 0f
        val end = endAfterMs / 1000f
        if (c.exit >= 0 && end > 0f && t >= end - c.exitS) return c.exit to (t - (end - c.exitS)).coerceIn(0f, c.exitS)
        if (c.entry >= 0 && t < c.entryS) return c.entry to t
        val sinceMain = t - (if (c.entry >= 0) c.entryS else 0f)
        return c.main to sinceMain % c.mainS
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
        fun start(
            context: Context,
            modelPath: String,
            glbBytes: ByteBuffer,
            studioLight: StudioLight?,
            view: TextureView,
            endAfterMs: Long,
            fitWhilePlaying: Boolean,
            onFailed: () -> Unit,
        ): GiftModelRenderer? {
            if (!Filament3D.ready()) {
                onFailed()
                return null
            }
            return runCatching { GiftModelRenderer(modelPath, glbBytes, studioLight, view, endAfterMs, fitWhilePlaying) }
                .onFailure { Log.w("RelayGifts", "3D gift $modelPath didn't start", it); onFailed() }
                .getOrNull()
        }
    }
}
