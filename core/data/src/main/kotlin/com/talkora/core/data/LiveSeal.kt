package com.talkora.core.data

import com.talkora.core.contracts.Place
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Seals a live location's moves. The key is made on the sender's phone and travels only inside the encrypted location
 * message, so the server keeps text it cannot read. Each move is bound to its message, so it can't be passed off as another's.
 */
internal object LiveSeal {
    private val random = SecureRandom()

    fun newKey(): String = ByteArray(32).also(random::nextBytes).let(Base64.getEncoder()::encodeToString)

    fun seal(key: String, message: String, place: Place, at: Long): String {
        val plain = buildJsonObject {
            put("lat", place.latitude)
            put("lng", place.longitude)
            place.accuracyMeters?.let { put("accuracy", it) }
            put("at", at)
        }.toString().toByteArray()
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(Base64.getDecoder().decode(key), "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(message.toByteArray())
        return Base64.getEncoder().encodeToString(iv + cipher.doFinal(plain))
    }

    /** Null when it was sealed with another key or for another message, or was changed. */
    fun open(key: String, message: String, sealed: String): Place? = runCatching {
        val bytes = Base64.getDecoder().decode(sealed)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(Base64.getDecoder().decode(key), "AES"), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(message.toByteArray())
        val o = Json.parseToJsonElement(cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()).jsonObject
        val lat = o["lat"]!!.jsonPrimitive.content.toDouble()
        val lng = o["lng"]!!.jsonPrimitive.content.toDouble()
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
        Place(lat, lng, o["accuracy"]?.jsonPrimitive?.content?.toDoubleOrNull()?.toInt())
    }.getOrNull()
}
