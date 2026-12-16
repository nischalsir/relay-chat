package com.talkora.core.contracts

/** What this build can really do. The UI hides the rest. */
data class Features(
    val media: Boolean,
    val voice: Boolean,
    val calls: Boolean,
    /** New accounts pass the Cloudflare Turnstile check first. */
    val humanCheck: Boolean = false,
)

/** Work to begin when the app process starts. */
fun interface AppStartup {
    fun start()
}

/** Whether the person is really looking at the app. A floating window in the corner is on screen but not focused. */
object AppWindow {
    val focused = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** A call is ringing or under way: the live connection stays up. */
    val inCall = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** A group call is ringing or under way: a one-to-one call doesn't ring over it. */
    val inGroupCall = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** The video call is in a small floating window. */
    val pip = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** When true, MainActivity sets FLAG_SECURE to block screenshots and screen recording. */
    val blockScreenshots = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** The phone has a network connection (it may still be slow). */
    val online = kotlinx.coroutines.flow.MutableStateFlow(true)
}

/** A newer Relay than the one installed. [downloadUrl] is the APK for this phone, or the release page. */
data class AppUpdate(val version: String, val notes: String, val downloadUrl: String)

/** Getting an update inside the app. */
sealed interface UpdateProgress {
    data object Idle : UpdateProgress
    /** [fraction] 0..1, or null while the size isn't known yet. */
    data class Downloading(val fraction: Float?) : UpdateProgress
    /** Downloaded and verified; waiting for Android's "Install unknown apps" toggle for Relay. */
    data object NeedsPermission : UpdateProgress
    /** Checked and handed to Android, whose install screen is up. */
    data object Installing : UpdateProgress
    data class Failed(val message: String) : UpdateProgress
}

/** Tells the person when a newer version is out, and gets it. */
interface AppUpdates {
    /** A newer version, unless the person said "Later" to it less than a day ago. */
    val available: kotlinx.coroutines.flow.StateFlow<AppUpdate?>
    /**
     * Looks for one, at most every few hours. [force] asks GitHub now and shows a version the person said
     * "Later" to. False when GitHub couldn't be reached.
     */
    suspend fun check(force: Boolean = false): Boolean
    /** Hides this version for a day. */
    fun later()

    val progress: kotlinx.coroutines.flow.StateFlow<UpdateProgress> get() = idleProgress
    /** An Android install or permission screen to launch from the foreground Activity. */
    val pendingInstallIntent: kotlinx.coroutines.flow.StateFlow<android.content.Intent?> get() = noIntent
    /** Clears [pendingInstallIntent] once launched. */
    fun consumeInstallIntent() {}
    /** Called when the app returns to the foreground (e.g. after granting "Install unknown apps"). */
    fun onInstallPermissionResult() {}
    /**
     * Downloads [update] inside the app, checks it is Relay signed with the same key and newer, then opens Android's
     * install screen. False when there's no APK to get, so the release page should open instead.
     */
    fun get(update: AppUpdate): Boolean = false
}

private val idleProgress = kotlinx.coroutines.flow.MutableStateFlow<UpdateProgress>(UpdateProgress.Idle)
private val noIntent = kotlinx.coroutines.flow.MutableStateFlow<android.content.Intent?>(null)
