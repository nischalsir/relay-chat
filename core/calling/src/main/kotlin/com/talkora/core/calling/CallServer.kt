package com.talkora.core.calling

import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.UserId
import com.talkora.core.data.awaitSession
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.result.PostgrestResult
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.OffsetDateTime

@Serializable
internal data class CallCard(
    val id: String,
    @SerialName("caller_id") val callerId: String,
    @SerialName("callee_id") val calleeId: String,
    @SerialName("caller_device") val callerDevice: String,
    @SerialName("callee_device") val calleeDevice: String? = null,
    val video: Boolean,
    val state: String,
    val outcome: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("accepted_at") val acceptedAt: String? = null,
    @SerialName("ended_at") val endedAt: String? = null,
    @SerialName("peer_username") val peerUsername: String? = null,
    @SerialName("peer_display_name") val peerName: String? = null,
    @SerialName("peer_avatar_path") val peerAvatar: String? = null,
) {
    val ringing get() = state == "ringing"
    val accepted get() = state == "accepted"
    val ended get() = state == "ended"

    fun peer(me: String) = Profile(
        id = UserId(if (callerId == me) calleeId else callerId),
        username = peerUsername.orEmpty(),
        displayName = peerName?.ifEmpty { null } ?: peerUsername.orEmpty(),
        bio = "",
        photo = peerAvatar?.let { MediaRef("avatars/$it") },
    )
}

@Serializable
internal data class Signal(val id: Long, val kind: String, val payload: String)

@Serializable
private data class IceAnswer(val relay: Boolean = false, val iceServers: List<IceServerInfo> = emptyList())

internal fun instant(text: String): Instant =
    OffsetDateTime.parse(text.replace(' ', 'T').replace(Regex("([+-]\\d\\d)$"), "$1:00")).toInstant()

/** The call functions on the server. Failures are thrown. */
internal class CallServer(private val client: SupabaseClient) {
    suspend fun start(id: String, user: String, video: Boolean, device: String): CallCard = rpc("start_call") {
        put("call_id", id)
        put("user_id", user)
        put("video", video)
        put("device", device)
    }.decodeSingle()

    suspend fun accept(id: String, device: String): CallCard = rpc("accept_call") {
        put("call_id", id)
        put("device", device)
    }.decodeSingle()

    suspend fun end(id: String, failed: Boolean): CallCard = rpc("end_call") {
        put("call_id", id)
        put("failed", failed)
    }.decodeSingle()

    suspend fun alive(id: String): CallCard = rpc("call_alive") { put("call_id", id) }.decodeSingle()

    suspend fun get(id: String): CallCard? = rpc("get_call") { put("call_id", id) }.decodeSingleOrNull()

    suspend fun live(): CallCard? = rpc("get_live_call").decodeSingleOrNull()

    suspend fun history(): List<CallCard> = rpc("get_calls") { put("max_rows", 100) }.decodeList()

    /** Off one's own list only. Null means every finished call. */
    suspend fun forget(ids: List<String>?) {
        rpc("delete_calls") {
            if (ids == null) put("call_ids", kotlinx.serialization.json.JsonNull)
            else put("call_ids", kotlinx.serialization.json.JsonArray(ids.map { kotlinx.serialization.json.JsonPrimitive(it) }))
        }
    }

    suspend fun send(id: String, kind: String, payload: String) {
        rpc("send_signal") {
            put("call_id", id)
            put("kind", kind)
            put("payload", payload)
        }
    }

    suspend fun signals(id: String, after: Long): List<Signal> = rpc("get_signals") {
        put("call_id", id)
        put("after_id", after)
    }.decodeList()

    /** Relay access from an earlier call, still good for a while: the next call skips that trip to the server. */
    @Volatile private var kept: Pair<Long, List<IceServerInfo>>? = null

    /** Without a relay most calls still connect, so a failure here never stops a call. */
    suspend fun iceServers(): List<IceServerInfo> {
        kept?.let { (at, servers) -> if (System.currentTimeMillis() - at in 0 until KEEP_ICE_MS) return servers }
        return try {
            val answer = callJson.decodeFromString(IceAnswer.serializer(), client.functions.invoke("ice-servers").bodyAsText())
            if (answer.relay && answer.iceServers.isNotEmpty()) kept = System.currentTimeMillis() to answer.iceServers
            answer.iceServers.ifEmpty { STUN }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            STUN
        }
    }

    private suspend fun rpc(name: String, arguments: JsonObjectBuilder.() -> Unit = {}): PostgrestResult {
        client.awaitSession()
        return client.postgrest.rpc(name, buildJsonObject(arguments))
    }

    private companion object {
        val STUN = listOf(IceServerInfo(listOf("stun:stun.cloudflare.com:3478")))
        /** The relay's access lasts an hour; it is used for 40 minutes so a call never starts on access about to end. */
        const val KEEP_ICE_MS = 40L * 60_000
    }
}
