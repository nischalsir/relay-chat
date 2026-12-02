package com.talkora.core.data.e2e

import com.talkora.core.data.MessageCard
import com.talkora.core.data.awaitSession
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.storage.storage
import io.github.jan.supabase.storage.uploadAsFlow
import io.github.jan.supabase.postgrest.result.PostgrestResult
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
internal data class DeviceCard(
    @SerialName("user_id") val userId: String,
    @SerialName("device_id") val deviceId: Int,
    @SerialName("registration_id") val registrationId: Int,
    @SerialName("identity_key") val identityKey: String,
    /** What the phone understands; see [E2e.LEVEL]. */
    val level: Int = 1,
)

@Serializable
internal data class BundleCard(
    @SerialName("device_id") val deviceId: Int,
    @SerialName("registration_id") val registrationId: Int,
    @SerialName("identity_key") val identityKey: String,
    @SerialName("signed_prekey_id") val signedId: Int,
    @SerialName("signed_prekey") val signedKey: String,
    @SerialName("signed_prekey_signature") val signedSignature: String,
    @SerialName("prekey_id") val preKeyId: Int? = null,
    @SerialName("prekey") val preKey: String? = null,
    @SerialName("kyber_prekey_id") val kyberId: Int,
    @SerialName("kyber_prekey") val kyberKey: String,
    @SerialName("kyber_prekey_signature") val kyberSignature: String,
)

@Serializable
internal data class EnvelopeCard(
    @SerialName("message_id") val messageId: String,
    @SerialName("sender_id") val senderId: String? = null,
    @SerialName("sender_device") val senderDevice: Int? = null,
    val kind: Int,
    val body: String,
)

@Serializable
internal data class CountCard(val ec: Int, val kyber: Int)

@Serializable
internal data class AskedCard(
    @SerialName("message_id") val messageId: String,
    @SerialName("user_id") val userId: String,
    @SerialName("device_id") val deviceId: Int,
)

/** An envelope for one phone. [kind] is libsignal's message type (2 or 3); [body] is base64. */
internal data class Envelope(val user: String, val device: Int, val kind: Int, val body: String)

/** Public keys are uploaded as base64; what is in a message never is readable here. */
internal class E2eRemote(private val client: SupabaseClient) {
    suspend fun register(
        registration: Int, identity: String, signedId: Int, signedKey: String, signedSignature: String,
        kyberId: Int, kyberKey: String, kyberSignature: String,
    ): Int = rpc("e2e_register") {
        put("registration_id", registration)
        put("identity_key", identity)
        put("signed_prekey_id", signedId)
        put("signed_prekey", signedKey)
        put("signed_prekey_signature", signedSignature)
        put("kyber_prekey_id", kyberId)
        put("kyber_prekey", kyberKey)
        put("kyber_prekey_signature", kyberSignature)
    }.decodeAs()

    suspend fun rotate(device: Int, signedId: Int, signedKey: String, signedSignature: String, kyberId: Int, kyberKey: String, kyberSignature: String) {
        rpc("e2e_rotate") {
            put("device_id", device)
            put("signed_prekey_id", signedId)
            put("signed_prekey", signedKey)
            put("signed_prekey_signature", signedSignature)
            put("kyber_prekey_id", kyberId)
            put("kyber_prekey", kyberKey)
            put("kyber_prekey_signature", kyberSignature)
        }
    }

    suspend fun upload(device: Int, ec: List<Pair<Int, String>>, kyber: List<Triple<Int, String, String>>) {
        rpc("e2e_upload") {
            put("device_id", device)
            put("ec", buildJsonArray { ec.forEach { (id, key) -> add(buildJsonObject { put("id", id); put("key", key) }) } })
            put("kyber", buildJsonArray {
                kyber.forEach { (id, key, signature) -> add(buildJsonObject { put("id", id); put("key", key); put("signature", signature) }) }
            })
        }
    }

    suspend fun counts(device: Int): CountCard = rpc("e2e_counts") { put("device_id", device) }.decodeList<CountCard>().single()

    suspend fun forget(device: Int) {
        rpc("e2e_forget") { put("device_id", device) }
    }

    suspend fun devicesOf(users: List<String>): List<DeviceCard> =
        rpc("e2e_devices_of") { put("users", JsonArray(users.map(::JsonPrimitive))) }.decodeList()

    suspend fun claim(user: String, devices: List<Int>?): List<BundleCard> = rpc("e2e_claim") {
        put("target", user)
        if (devices != null) put("devices", JsonArray(devices.map(::JsonPrimitive)))
    }.decodeList()

    /** An encrypted file: the server gets bytes it can't read, under a neutral type. */
    suspend fun upload(path: String, file: java.io.File, progress: (Float) -> Unit) {
        client.awaitSession()
        try {
            client.storage.from(com.talkora.core.data.MediaOutbox.BUCKET)
                .uploadAsFlow(path, file) { contentType = io.ktor.http.ContentType.Application.OctetStream }
                .collect { status ->
                    if (status is io.github.jan.supabase.storage.UploadStatus.Progress && status.contentLength > 0) {
                        progress((status.totalBytesSend.toFloat() / status.contentLength).coerceIn(0f, 1f))
                    }
                }
        } catch (e: io.github.jan.supabase.exceptions.RestException) {
            // An earlier attempt already got it there.
            if (e.statusCode != 409 && !e.message.orEmpty().contains("already exists", ignoreCase = true)) throw e
        }
    }

    suspend fun send(
        message: String, conversation: String, device: Int, envelopes: List<Envelope>, replyTo: String?, forwarded: Boolean,
        files: kotlinx.serialization.json.JsonObject? = null,
    ): MessageCard =
        rpc("send_encrypted") {
            if (files != null) put("files", files)
            put("message_id", message)
            put("conversation_id", conversation)
            put("device_id", device)
            put("envelopes", buildJsonArray {
                envelopes.forEach { e ->
                    add(buildJsonObject { put("user", e.user); put("device", e.device); put("kind", e.kind); put("body", e.body) })
                }
            })
            put("reply_to_id", replyTo)
            put("forwarded", forwarded)
        }.decodeList<MessageCard>().single()

    suspend fun envelopes(device: Int, messages: List<String>): List<EnvelopeCard> = rpc("e2e_envelopes") {
        put("device_id", device)
        put("message_ids", JsonArray(messages.map(::JsonPrimitive)))
    }.decodeList()

    suspend fun ack(device: Int, messages: List<String>) {
        rpc("e2e_ack") {
            put("device_id", device)
            put("message_ids", JsonArray(messages.map(::JsonPrimitive)))
        }
    }

    suspend fun askAgain(device: Int, message: String) {
        rpc("e2e_ask_again") {
            put("device_id", device)
            put("message_id", message)
        }
    }

    suspend fun setLevel(device: Int, level: Int) {
        rpc("e2e_set_level") {
            put("device_id", device)
            put("level", level)
        }
    }

    suspend fun pending(device: Int): List<String> = rpc("e2e_pending") { put("device_id", device) }.decodeList<String>()

    suspend fun edit(message: String, device: Int, envelopes: List<Envelope>): MessageCard = rpc("edit_encrypted") {
        put("message_id", message)
        put("device_id", device)
        put("envelopes", envelopesJson(envelopes))
    }.decodeList<MessageCard>().single()

    suspend fun schedule(message: String, conversation: String, device: Int, envelopes: List<Envelope>, at: String, replyTo: String?) {
        rpc("schedule_encrypted") {
            put("message_id", message)
            put("conversation_id", conversation)
            put("device_id", device)
            put("envelopes", envelopesJson(envelopes))
            put("send_at", at)
            put("reply_to_id", replyTo)
        }
    }

    private fun envelopesJson(envelopes: List<Envelope>) = buildJsonArray {
        envelopes.forEach { e -> add(buildJsonObject { put("user", e.user); put("device", e.device); put("kind", e.kind); put("body", e.body) }) }
    }

    suspend fun asked(device: Int): List<AskedCard> = rpc("e2e_asked") { put("device_id", device) }.decodeList()

    suspend fun sendAgain(device: Int, message: String, user: String, toDevice: Int, kind: Int, body: String) {
        rpc("e2e_send_again") {
            put("device_id", device)
            put("message_id", message)
            put("to_user", user)
            put("to_device", toDevice)
            put("kind", kind)
            put("body", body)
        }
    }

    private suspend fun rpc(name: String, arguments: JsonObjectBuilder.() -> Unit = {}): PostgrestResult {
        client.awaitSession()
        return client.postgrest.rpc(name, buildJsonObject(arguments))
    }
}
