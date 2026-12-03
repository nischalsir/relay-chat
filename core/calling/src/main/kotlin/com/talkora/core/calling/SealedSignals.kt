package com.talkora.core.calling

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Call setup (offer, answer, network candidates) sealed with the call's own key, so the server can neither read it nor
 * change it. Changing it is what would let a server sit in the middle of a call: the offer and answer carry the
 * fingerprints that protect the sound and picture. The key reaches the other person's phones inside the first offer,
 * locked with the Signal sessions of the chat ([wrap]).
 */
internal object SealedSignals {
    private const val PREFIX = "relay-e1:"
    private val random = SecureRandom()

    class Parsed(val box: ByteArray, val wrap: String?)

    fun newKey(): ByteArray = ByteArray(32).also(random::nextBytes)

    /** [fromCaller]: who sends it. Tied in, with the call and the kind, so nothing can be moved to another place. */
    fun seal(key: ByteArray, call: String, kind: String, fromCaller: Boolean, plain: String, wrap: String? = null): String {
        val nonce = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(context(call, kind, fromCaller))
        val box = nonce + cipher.doFinal(plain.toByteArray())
        return PREFIX + buildJsonObject {
            put("b", JsonPrimitive(Base64.getEncoder().encodeToString(box)))
            if (wrap != null) put("w", JsonPrimitive(wrap))
        }.toString()
    }

    /** Null if [payload] was sent the old way, readable. */
    fun parse(payload: String): Parsed? {
        if (!payload.startsWith(PREFIX)) return null
        val o = runCatching { Json.parseToJsonElement(payload.removePrefix(PREFIX)).jsonObject }.getOrNull() ?: return Parsed(ByteArray(0), null)
        val box = o.text("b")?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() } ?: ByteArray(0)
        return Parsed(box, o.text("w"))
    }

    /** Throws if it was changed, or sealed for another call, kind or sender. */
    fun open(key: ByteArray, call: String, kind: String, fromCaller: Boolean, box: ByteArray): String {
        require(box.size > 12 + 16) { "too short" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, box, 0, 12))
        cipher.updateAAD(context(call, kind, fromCaller))
        return cipher.doFinal(box, 12, box.size - 12).decodeToString()
    }

    private fun context(call: String, kind: String, fromCaller: Boolean) =
        "relay-call:$call:$kind:${if (fromCaller) "caller" else "callee"}".toByteArray()

    private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull
}

/** Locks a call's key for the other person's phones, and opens it on the phone that answers. */
internal interface CallSealing {
    /** A key for a call to [peer] and its locked copies; null if one of their phones can't open it (the call goes the old way). */
    suspend fun start(peer: String): Pair<ByteArray, String>?

    /** This phone's copy of the key from [wrap]; null if there is none for it or it won't open. */
    suspend fun open(peer: String, wrap: String): ByteArray?

    /** Whether all of [peer]'s phones seal call setup, so setup sent the old way can't be from them. */
    suspend fun expected(peer: String): Boolean

    object None : CallSealing {
        override suspend fun start(peer: String): Pair<ByteArray, String>? = null
        override suspend fun open(peer: String, wrap: String): ByteArray? = null
        override suspend fun expected(peer: String) = false
    }
}
