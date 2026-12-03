package com.talkora.core.data

import com.talkora.core.data.e2e.E2e

/** Call keys locked with the chat's Signal sessions, for the calling module (which can't see [E2e]). */
class CallKeys internal constructor(private val e2e: E2e) {
    suspend fun wrap(peer: String, key: ByteArray): String? = runCatching { e2e.wrapCallKey(peer, key) }.getOrNull()
    suspend fun open(peer: String, wrap: String): ByteArray? = runCatching { e2e.openCallKey(peer, wrap) }.getOrNull()
    suspend fun expected(peer: String): Boolean = runCatching { e2e.sealsCalls(peer) }.getOrDefault(false)
}
