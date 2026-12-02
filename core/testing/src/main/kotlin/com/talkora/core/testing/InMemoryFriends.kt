package com.talkora.core.testing

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.Friend
import com.talkora.core.contracts.FriendRepository
import com.talkora.core.contracts.FriendState
import com.talkora.core.contracts.UserId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant

/** Everyone in the sample chats starts as a friend. */
class InMemoryFriends(private val b: InMemoryBackend) : FriendRepository {
    private val list = MutableStateFlow<List<Friend>?>(
        b.people.map { p ->
            Friend(p.id, p.username, p.displayName, p.photo, FriendState.FRIEND, Instant.now(), b.conversations.value.firstOrNull { it.otherUser == p.id }?.id)
        },
    )

    override fun observe(): Flow<List<Friend>?> = list
    override suspend fun refresh(): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun add(user: UserId): AppResult<Boolean> {
        val person = b.profile(user) ?: return AppResult.Failure(AppError.NotFound)
        val asked = list.value.orEmpty().any { it.user == user && it.state == FriendState.INCOMING }
        list.update { now ->
            now.orEmpty().filterNot { it.user == user } +
                Friend(user, person.username, person.displayName, person.photo, if (asked) FriendState.FRIEND else FriendState.OUTGOING, Instant.now(), null)
        }
        return AppResult.Success(asked)
    }

    override suspend fun answer(user: UserId, accept: Boolean): AppResult<Unit> {
        list.update { now ->
            now.orEmpty().mapNotNull { if (it.user != user) it else if (accept) it.copy(state = FriendState.FRIEND) else null }
        }
        return AppResult.Success(Unit)
    }

    override suspend fun cancel(user: UserId): AppResult<Unit> = drop(user)
    override suspend fun remove(user: UserId): AppResult<Unit> = drop(user)

    private fun drop(user: UserId): AppResult<Unit> {
        list.update { now -> now.orEmpty().filterNot { it.user == user } }
        return AppResult.Success(Unit)
    }
}
