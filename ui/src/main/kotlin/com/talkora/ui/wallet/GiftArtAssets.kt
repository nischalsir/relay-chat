package com.talkora.ui.wallet

import android.content.Context
import android.media.AudioManager
import android.media.MediaPlayer
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.LottieConstants
import com.airbnb.lottie.compose.animateLottieCompositionAsState
import com.airbnb.lottie.compose.rememberLottieComposition

/**
 * Finished gift art and sounds, when the app has them.
 *
 * Put a Lottie file at assets/gifts/<gift id>.json (for example assets/gifts/moon_rocket.json) and that gift plays it
 * in place of its drawn animation, everywhere a gift shows. Put a short sound at assets/gifts/sounds/<gift id>.ogg and
 * it plays when that gift arrives or is tapped, unless the phone is on silent or vibrate. A gift without files keeps
 * its drawn animation, so the art can arrive one gift at a time. Files are looked up once and loaded only when the
 * gift is on screen.
 */
object GiftAssets {
    private const val TAG = "RelayGifts"
    private const val ART_DIR = "gifts"
    private const val SOUND_DIR = "gifts/sounds"

    @Volatile private var art: Set<String>? = null
    @Volatile private var sounds: Set<String>? = null

    private fun list(context: Context, dir: String): Set<String> =
        runCatching { context.assets.list(dir)?.toSet().orEmpty() }.getOrDefault(emptySet())

    /** assets path of [id]'s Lottie file, or null when the app has none. [artKey] is the server's file name, if any. */
    fun lottiePath(context: Context, id: String, artKey: String? = null): String? {
        val names = art ?: list(context, ART_DIR).also { art = it }
        val name = listOfNotNull(artKey?.removeSuffix(".json"), id).firstOrNull { "$it.json" in names } ?: return null
        return "$ART_DIR/$name.json"
    }

    fun soundPath(context: Context, id: String, sound: String? = null): String? {
        val names = sounds ?: list(context, SOUND_DIR).also { sounds = it }
        val name = listOfNotNull(sound, "$id.ogg", "$id.mp3").firstOrNull { it in names } ?: return null
        return "$SOUND_DIR/$name"
    }

    /** Plays [id]'s sound once if the app has one and the phone's ringer is on. */
    fun playSound(context: Context, id: String, sound: String? = null) {
        val path = soundPath(context, id, sound) ?: return
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        runCatching {
            context.assets.openFd(path).use { fd ->
                MediaPlayer().apply {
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

/** The assets path of [id]'s Lottie art, or null. Looked up once per gift id. */
@Composable
fun rememberGiftLottie(id: String, artKey: String? = null): String? {
    val context = LocalContext.current
    return remember(id, artKey) { GiftAssets.lottiePath(context, id, artKey) }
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
