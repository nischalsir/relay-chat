package com.talkora.core.contracts

/** What this build can really do. The UI hides the rest. */
data class Features(val media: Boolean, val voice: Boolean, val calls: Boolean)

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
}
