package com.talkora.core.contracts

/** What this build can really do. The UI hides the rest. */
data class Features(val media: Boolean, val voice: Boolean, val calls: Boolean)

/** Work to begin when the app process starts. */
fun interface AppStartup {
    fun start()
}
