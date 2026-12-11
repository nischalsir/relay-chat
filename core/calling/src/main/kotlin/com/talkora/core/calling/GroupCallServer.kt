package com.talkora.core.calling

import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.UserId
import com.talkora.core.data.awaitSession
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.result.PostgrestResult
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
internal data class GroupCallPersonRow(
    @SerialName("user_id") val userId: String,
    val username: String = "",
    @SerialName("display_name") val displayName: String = "",
    @SerialName("avatar_path") val avatarPath: String? = null,
    /** ringing, joined, left, declined or missed. */
    val state: String,
    @SerialName("joined_at") val joinedAt: String? = null,
) {
    val profile get() = Profile(
        id = UserId(userId),
        username = username,
        displayName = displayName.ifBlank { username },
        bio = "",
        photo = avatarPath?.takeIf { it.isNotBlank() }?.let { MediaRef("avatars/$it") },
    )
}

@Serializable
internal data class GroupCallCard(
    val id: String,
    @SerialName("conversation_id") val conversationId: String,
    val title: String = "Group call",
    @SerialName("started_by") val startedBy: String,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("ended_at") val endedAt: String? = null,
    /** My own state in it; null if the call never reached me (I joined the group later). */
    val me: String? = null,
    val people: List<GroupCallPersonRow> = emptyList(),
) {
    val ended get() = endedAt != null
    fun joined(user: String) = people.any { it.userId == user && it.state == "joined" }
}

@Serializable
internal data class GroupSignal(
    val id: Long,
    @SerialName("sender_id") val senderId: String,
    val kind: String,
    val payload: String,
)

/** The group call functions on the server (migration v70). Failures are thrown. */
internal class GroupCallServer(private val client: SupabaseClient) {
    suspend fun start(id: String, conversation: String, device: String): GroupCallCard = card("start_group_call") {
        put("call_id", id)
        put("conversation_id", conversation)
        put("device", device)
    }

    suspend fun join(id: String, device: String): GroupCallCard = card("join_group_call") {
        put("call_id", id)
        put("device", device)
    }

    suspend fun leave(id: String): GroupCallCard = card("leave_group_call") { put("call_id", id) }

    suspend fun decline(id: String): GroupCallCard = card("decline_group_call") { put("call_id", id) }

    suspend fun alive(id: String): GroupCallCard = card("group_call_alive") { put("call_id", id) }

    suspend fun mine(): List<GroupCallCard> =
        callJson.decodeFromString(ListSerializer(GroupCallCard.serializer()), rpc("my_group_calls").data.ifBlank { "[]" })

    suspend fun send(id: String, to: String, kind: String, payload: String) {
        rpc("send_group_signal") {
            put("call_id", id)
            put("recipient", to)
            put("kind", kind)
            put("payload", payload)
        }
    }

    suspend fun signals(id: String, after: Long): List<GroupSignal> = rpc("get_group_signals") {
        put("call_id", id)
        put("after_id", after)
    }.decodeList()

    private suspend fun card(name: String, arguments: JsonObjectBuilder.() -> Unit): GroupCallCard =
        callJson.decodeFromString(GroupCallCard.serializer(), rpc(name, arguments).data)

    private suspend fun rpc(name: String, arguments: JsonObjectBuilder.() -> Unit = {}): PostgrestResult {
        client.awaitSession()
        return client.postgrest.rpc(name, buildJsonObject(arguments))
    }
}
