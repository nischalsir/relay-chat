package com.talkora.core.contracts

import java.time.Instant
import kotlinx.coroutines.flow.Flow

/** Only friends can chat or call. Someone new is asked first; the chat opens once they say yes. */
enum class FriendState { FRIEND, INCOMING, OUTGOING }

data class Friend(
    val user: UserId,
    val username: String,
    val displayName: String,
    val photo: MediaRef?,
    val state: FriendState,
    /** When they became friends, or when the request was made. */
    val since: Instant,
    /** Their chat, if one was ever opened. */
    val conversation: ConversationId?,
) {
    val name: String get() = displayName.ifBlank { username }
}

interface FriendRepository {
    /** Friends and requests both ways; null until first loaded. Stays fresh while observed. */
    fun observe(): Flow<List<Friend>?>
    suspend fun refresh(): AppResult<Unit>
    /** Asks them; if they had already asked, they are friends now and this gives true. */
    suspend fun add(user: UserId): AppResult<Boolean>
    /** Saying no tells them nothing. */
    suspend fun answer(user: UserId, accept: Boolean): AppResult<Unit>
    suspend fun cancel(user: UserId): AppResult<Unit>
    /** Their chat stays, to read, but nothing more can be sent in it. */
    suspend fun remove(user: UserId): AppResult<Unit>
}
