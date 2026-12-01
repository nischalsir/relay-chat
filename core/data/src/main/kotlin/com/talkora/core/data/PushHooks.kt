package com.talkora.core.data

import com.talkora.core.contracts.ConversationId
import kotlinx.coroutines.flow.StateFlow

/** Fetch what is new. */
fun interface PushSync {
    fun nudge()
}

/** See who is calling. */
fun interface CallWaker {
    fun look()
}

/** The chat on screen. */
interface OpenChat {
    val id: StateFlow<ConversationId?>
}

/** Runs while the server still knows who is signed in. */
fun interface BeforeSignOut {
    suspend fun run()
}
