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

private val friendJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

/** The friends list from get_friends' raw JSON. */
internal fun decodeFriendRows(json: String): List<Friend> =
    friendJson.decodeFromString<List<FriendRow>>(json).map { it.toFriend() }

/** This account's saved list, or null when there is none or it no longer reads. */
internal fun cachedFriends(cache: ProfileCache?, me: String): List<Friend>? =
    cache?.getFriendRows(me)?.let { runCatching { decodeFriendRows(it) }.getOrNull() }

internal class SupabaseFriendRepository(
    private val client: SupabaseClient,
    private val account: Account,
    /** The server says something changed (true), or realtime came back and something may have (false). */
    hints: SharedFlow<Boolean>,
    scope: CoroutineScope,
    private val cache: ProfileCache? = null,
) : FriendRepository {
    /** Per account, so a second account never sees the first one's friends. */
    private val lists = MutableStateFlow(emptyMap<String, List<Friend>>())
    /** One fetch at a time per account; a reconnect within 30 s of the last fetch asks nothing. */
    private val gates = java.util.concurrent.ConcurrentHashMap<String, RefreshGate>()

    init {
        scope.launch {
            hints.collect { changed ->
                if (changed) {
                    refresh()
                } else {
                    val me = account.userId ?: return@collect
                    attempt { gate(me).run(force = false) { load(me) } }
                }
            }
        }
    }

    private fun gate(me: String) = gates.getOrPut(me) { RefreshGate(minGapMs = 30_000) }

    /** The saved list shows at once; the server is asked once per app start, then only when something changes. */
    override fun observe(): Flow<List<Friend>?> = channelFlow {
        launch {
            val me = account.userId ?: return@launch
            if (!gate(me).everRan) attempt { gate(me).run(force = false) { load(me) } }
        }
        combine(lists, account.state) { all, _ -> account.userId?.let { me -> all[me] ?: cachedFriends(cache, me) } }
            .distinctUntilChanged()
            .collect { send(it) }
    }

    override suspend fun refresh(): AppResult<Unit> = attempt {
        val me = account.userId ?: return@attempt
        gate(me).run(force = true) { load(me) }
    }

    private suspend fun load(me: String) {
        val raw = rpc("get_friends").data
        val rows = decodeFriendRows(raw)
        lists.update { it + (me to rows) }
        cache?.putFriendRows(me, raw)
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
