package com.talkora.core.data

import com.talkora.core.data.e2e.E2e
import kotlinx.coroutines.CancellationException

/** Call keys locked with the chat's Signal sessions, for the calling module (which can't see [E2e]). */
class CallKeys internal constructor(private val e2e: E2e) {
    suspend fun wrap(peer: String, key: ByteArray): String? = try {
        e2e.wrapCallKey(peer, key)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    suspend fun open(peer: String, wrap: String): ByteArray? = try {
        e2e.openCallKey(peer, wrap)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    suspend fun expected(peer: String): Boolean = try {
        e2e.sealsCalls(peer)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}
