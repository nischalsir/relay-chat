package com.talkora.ui.wallet

import android.content.Context
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.provider.Settings
import android.util.Log
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.LottieConstants
import com.airbnb.lottie.compose.animateLottieCompositionAsState
import com.airbnb.lottie.compose.rememberLottieComposition
import org.json.JSONObject

/** How a finished gift is drawn. */
enum class GiftArtType { LOTTIE, MODEL }

/**
 * One finished gift from assets/gifts/manifest.json: its art, still picture, sound and how long its show runs.
 * The manifest is written by tools/giftart/build.py, which leaves out any gift whose files are missing or fail its
 * checks, and the app checks again that every file is really there before it trusts an entry.
 */
data class GiftArt(
    val id: String,
    val name: String,
    val description: String,
    val price: Long,
    val category: String,
    val tier: String,
    val rarity: String,
    val type: GiftArtType,
    val art: String,
    val preview: String,
    val sound: String?,
    val loopMs: Int,
    val durationMs: Int,
    val version: Int,
)

/**
 * The finished gift art that ships inside the app. Everything is bundled, so gifts play offline, from a
 * notification and on a cold start, and the sender and the person who gets it always see the same version.
 * A gift without finished art is never offered in the gift panel; an old message for one shows a plain drawn
 * placeholder, never an emoji.
 */
object GiftAssets {
    private const val TAG = "RelayGifts"
    private const val MANIFEST = "gifts/manifest.json"
    private const val DEFAULT_IBL = "gifts/studio.ibl"

    private class Catalogue(val gifts: Map<String, GiftArt>, val ibl: String)

    @Volatile private var catalogue: Catalogue? = null

    private fun catalogue(context: Context): Catalogue = catalogue ?: synchronized(this) {
        catalogue ?: load(context.applicationContext).also { catalogue = it }
    }

    private fun load(context: Context): Catalogue = runCatching {
        val json = JSONObject(context.assets.open(MANIFEST).bufferedReader().use { it.readText() })
        val list = json.getJSONArray("gifts")
        val out = LinkedHashMap<String, GiftArt>()
        for (i in 0 until list.length()) {
            val g = list.getJSONObject(i)
            val art = GiftArt(
                id = g.getString("id"),
                name = g.getString("name"),
                description = g.optString("description"),
                price = g.getLong("price"),
                category = g.optString("category"),
                tier = g.optString("tier"),
                rarity = g.optString("rarity"),
                type = if (g.optString("type") == "glb") GiftArtType.MODEL else GiftArtType.LOTTIE,
                art = g.getString("art"),
                preview = g.getString("preview"),
                sound = g.optString("sound").takeIf { it.isNotBlank() },
                loopMs = g.optInt("loop_ms", 3_000),
                durationMs = g.optInt("duration_ms", 3_000),
                version = g.optInt("version", 1),
            )
            // Trust an entry only when its art and picture are really in the app.
            if (exists(context, art.art) && exists(context, art.preview)) {
                out[art.id] = art.copy(sound = art.sound?.takeIf { exists(context, it) })
            } else {
                Log.w(TAG, "gift ${art.id} is in the manifest but its files are missing, so it stays hidden")
            }
        }
        Catalogue(out, json.optString("ibl", DEFAULT_IBL))
    }.getOrElse {
        Log.w(TAG, "gift manifest didn't load", it)
        Catalogue(emptyMap(), DEFAULT_IBL)
    }

    private fun exists(context: Context, path: String): Boolean {
        val dir = path.substringBeforeLast('/', "")
        val name = path.substringAfterLast('/')
        return runCatching { context.assets.list(dir)?.contains(name) == true }.getOrDefault(false)
    }

    /** The finished art for gift [id], or null when this version of the app has none. */
    fun art(context: Context, id: String): GiftArt? = catalogue(context).gifts[id]

    /** Ids of every gift with finished art. */
    fun finishedIds(context: Context): Set<String> = catalogue(context).gifts.keys

    fun iblPath(context: Context): String = catalogue(context).ibl

    private val previews = LruCache<String, ImageBitmap>(24)

    /** The gift's still picture, decoded once and kept for a while. */
    fun preview(context: Context, art: GiftArt): ImageBitmap? = previews.get(art.preview) ?: runCatching {
        context.assets.open(art.preview).use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
    }.getOrNull()?.also { previews.put(art.preview, it) }

    /** Plays [id]'s sound once if it has one and the phone's ringer is on (not silent or vibrate). */
    fun playSound(context: Context, id: String) {
        val path = art(context, id)?.sound ?: return
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        runCatching {
            context.assets.openFd(path).use { fd ->
                MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
                    setOnCompletionListener { it.release() }
                    setOnErrorListener { mp, _, _ -> mp.release(); true }
                    prepare()
                    start()
                }
            }
        }.onFailure { Log.w(TAG, "gift sound $path didn't play", it) }
    }
}

/** True when the person turned animations off in Android's settings (Remove animations / animator scale off). */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

/** The finished art for gift [id], looked up once. */
@Composable
fun rememberGiftArt(id: String): GiftArt? {
    val context = LocalContext.current
    return remember(id) { GiftAssets.art(context, id) }
}

/** Plays a gift's Lottie file, looping. With [still], shows its first frame only. */
@Composable
fun LottieGift(path: String, size: Dp, modifier: Modifier = Modifier, still: Boolean = false) {
    val composition by rememberLottieComposition(LottieCompositionSpec.Asset(path))
    val progress by animateLottieCompositionAsState(
        composition = composition,
        iterations = LottieConstants.IterateForever,
        isPlaying = !still,
    )
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        LottieAnimation(composition = composition, progress = { if (still) 0f else progress }, modifier = Modifier.size(size))
    }
}

/** A gift's still picture (its first frame, or the 3D model's first pose). */
@Composable
fun GiftPreviewImage(art: GiftArt, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bitmap = remember(art.preview) { GiftAssets.preview(context, art) }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap = bitmap, contentDescription = art.name, modifier = Modifier.size(size))
    }
}

/**
 * A finished gift, drawn: Lottie art plays; a 3D gift runs live when [live3d] is on and otherwise shows its picture.
 * With [still] (thumbnails, or animations turned off on the phone) both show their first frame.
 */
@Composable
fun FinishedGift(
    art: GiftArt,
    size: Dp,
    modifier: Modifier = Modifier,
    still: Boolean = false,
    live3d: Boolean = false,
    endAfterMs: Long = 0L,
) {
    when (art.type) {
        GiftArtType.LOTTIE -> LottieGift(path = art.art, size = size, modifier = modifier, still = still)
        GiftArtType.MODEL -> {
            var failed by remember(art.id) { mutableStateOf(false) }
            if (live3d && !failed) {
                Box(modifier.size(size), contentAlignment = Alignment.Center) {
                    Gift3DView(
                        modelPath = art.art,
                        modifier = Modifier.size(size),
                        playing = !still,
                        endAfterMs = endAfterMs,
                        onFailed = { failed = true },
                    )
                }
            } else {
                GiftPreviewImage(art = art, size = size, modifier = modifier)
            }
        }
    }
}
