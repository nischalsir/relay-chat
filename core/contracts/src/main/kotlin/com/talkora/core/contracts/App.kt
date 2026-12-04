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
    /** The video call is in a small floating window. */
    val pip = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** When true, MainActivity sets FLAG_SECURE to block screenshots and screen recording. */
    val blockScreenshots = kotlinx.coroutines.flow.MutableStateFlow(false)
}

/** A newer Relay than the one installed. [downloadUrl] is the APK for this phone, or the release page. */
data class AppUpdate(val version: String, val notes: String, val downloadUrl: String)

/** Tells the person when a newer version is out. */
interface AppUpdates {
    /** A newer version, unless the person said "Later" to it less than a day ago. */
    val available: kotlinx.coroutines.flow.StateFlow<AppUpdate?>
    /** Looks for one, at most every few hours. */
    suspend fun check()
    /** Hides this version for a day. */
    fun later()
}
