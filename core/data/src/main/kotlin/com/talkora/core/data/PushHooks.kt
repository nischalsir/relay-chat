package com.talkora.core.data

import com.talkora.core.contracts.ConversationId
import kotlinx.coroutines.flow.StateFlow

interface PushSync {
    /** Fetch what is new. */
    fun nudge()

    /** Fetch what is new, this chat first. */
    fun hurry(conversation: String) = nudge()

    /** Returns once the message is on this phone (callers put a time limit on it). */
    suspend fun arrived(messageId: String) {}

    /** Tells the sender that this phone has the message. Keeps trying for a few seconds. */
    suspend fun delivered(conversation: String, seq: Long)

    /** For an encrypted message: fetches and opens it, and gives its text; null if that took too long. */
    suspend fun opened(messageId: String): String? = null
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
