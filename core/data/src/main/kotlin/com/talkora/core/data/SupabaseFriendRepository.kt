package com.talkora.core.data

import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.Friend
import com.talkora.core.contracts.FriendRepository
import com.talkora.core.contracts.FriendState
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MutualFriendPreview
import com.talkora.core.contracts.UserId
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.result.PostgrestResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

@Serializable
internal data class MutualAvatarRow(
    val name: String = "",
    @SerialName("avatar_path") val avatarPath: String? = null,
) {
    fun toPreview() = MutualFriendPreview(
        name = name,
        photo = avatarPath?.takeIf { it.isNotBlank() }?.let { MediaRef("avatars/$it") },
    )
}

@Serializable
internal data class FriendRow(
    @SerialName("user_id") val userId: String,
    val username: String? = null,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_path") val avatarPath: String? = null,
    val state: String,
    val since: String,
    @SerialName("conversation_id") val conversationId: String? = null,
    @SerialName("mutual_count") val mutualCount: Int = 0,
    @SerialName("mutual_avatars") val mutualAvatars: List<MutualAvatarRow> = emptyList(),
) {
    fun toFriend() = Friend(
        user = UserId(userId),
        username = username.orEmpty(),
        displayName = displayName.orEmpty(),
        photo = avatarPath?.let { MediaRef("avatars/$it") },
        state = when (state) {
            "incoming" -> FriendState.INCOMING
            "outgoing" -> FriendState.OUTGOING
            else -> FriendState.FRIEND
        },
        since = runCatching { Instant.parse(since) }.getOrElse { runCatching { java.time.OffsetDateTime.parse(since).toInstant() }.getOrDefault(Instant.EPOCH) },
        conversation = conversationId?.let(::ConversationId),
        mutualCount = mutualCount.coerceAtLeast(0),
        mutualPreviews = mutualAvatars.map { it.toPreview() },
    )
}

internal class SupabaseFriendRepository(
    private val client: SupabaseClient,
    private val account: Account,
    /** The server says something changed: a request, an answer, a removal. */
    hints: SharedFlow<Unit>,
    scope: CoroutineScope,
) : FriendRepository {
    /** Per account, so a second account never sees the first one's friends. */
    private val lists = MutableStateFlow(emptyMap<String, List<Friend>>())

    init {
        scope.launch { hints.collect { refresh() } }
    }

    override fun observe(): Flow<List<Friend>?> = channelFlow {
        launch { refresh() }
        combine(lists, account.state) { all, _ -> account.userId?.let { all[it] } }
            .distinctUntilChanged()
            .collect { send(it) }
    }

    override suspend fun refresh(): AppResult<Unit> = attempt {
        val me = account.userId ?: return@attempt
        val rows = rpc("get_friends").decodeList<FriendRow>().map { it.toFriend() }
        lists.update { it + (me to rows) }
    }

    override suspend fun add(user: UserId): AppResult<Boolean> = attempt {
        val result = rpc("add_friend") { put("user_id", user.value) }.decodeAs<String>()
        refresh()
        result == "friends"
    }

    override suspend fun answer(user: UserId, accept: Boolean): AppResult<Unit> = change {
        rpc("answer_friend") {
            put("user_id", user.value)
            put("accept", accept)
        }
    }

    override suspend fun cancel(user: UserId): AppResult<Unit> = change { rpc("cancel_friend_request") { put("user_id", user.value) } }

    override suspend fun remove(user: UserId): AppResult<Unit> = change { rpc("remove_friend") { put("user_id", user.value) } }

    /** Then the list as the server now has it. */
    private suspend fun change(call: suspend () -> Unit): AppResult<Unit> = attempt {
        call()
        refresh()
    }

    private suspend fun rpc(name: String, arguments: JsonObjectBuilder.() -> Unit = {}): PostgrestResult {
        client.awaitSession()
        return client.postgrest.rpc(name, buildJsonObject(arguments))
    }
}
