package com.talkora.core.data

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ChannelRepository
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.GroupMember
import com.talkora.core.contracts.GroupRepository
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.Receipt
import com.talkora.core.contracts.UserId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.util.UUID




/** Group chats on the server; after each change the chat list is read again so the phone shows it at once. */
internal class SupabaseGroupRepository(
    private val remote: ChatRemote,
    private val dao: ChatDao,
    private val engine: SyncEngine,
    private val account: Account,
) : GroupRepository {
    override suspend fun create(name: String, members: List<UserId>): AppResult<ConversationId> {
        val title = name.trim()
        if (title.isEmpty() || title.length > GroupRepository.NAME_MAX) return fail(AppError.InvalidInput("groupName"))
        if (members.isEmpty() || members.size >= GroupRepository.MAX) return fail(AppError.InvalidInput("members"))
        val made = attempt {
            val id = remote.createGroup(UUID.randomUUID().toString(), title, members.map { it.value })
            engine.refresh()
            id
        }
        if (made is AppResult.Failure) return made
        val id = (made as AppResult.Success).value
        // Never open a chat this phone doesn't have.
        if (dao.conversation(id) == null) return fail(AppError.Unknown)
        return AppResult.Success(ConversationId(id))
    }

    override suspend fun members(id: ConversationId): AppResult<List<GroupMember>> = attempt {
        val cards = remote.groupMembers(id.value)
        dao.putPeople(cards.map { PersonRow(it.userId, it.name, it.avatarPath?.let { p -> "avatars/$p" }) })
        cards.map { c ->
            GroupMember(
                Profile(
                    id = UserId(c.userId), username = c.username.orEmpty(), displayName = c.name, bio = "",
                    photo = c.avatarPath?.let { MediaRef("avatars/$it") },
                ),
                admin = c.admin,
            )
        }
    }

    override suspend fun add(id: ConversationId, members: List<UserId>) = changed { remote.addGroupMembers(id.value, members.map { it.value }) }

    override suspend fun remove(id: ConversationId, member: UserId) = changed { remote.removeGroupMember(id.value, member.value) }

    override suspend fun leave(id: ConversationId) = changed { remote.leaveGroup(id.value) }

    override suspend fun rename(id: ConversationId, name: String): AppResult<Unit> {
        val title = name.trim()
        if (title.isEmpty() || title.length > GroupRepository.NAME_MAX) return fail(AppError.InvalidInput("groupName"))
        return changed { remote.renameGroup(id.value, title) }
    }

    override suspend fun setAdmin(id: ConversationId, member: UserId, admin: Boolean) =
        changed { remote.setGroupAdmin(id.value, member.value, admin) }

    override suspend fun receipts(message: MessageId): AppResult<List<Receipt>> = attempt {
        remote.groupReceipts(message.value).map { r ->
            Receipt(
                UserId(r.userId), r.name.orEmpty(),
                r.deliveredAt?.let { Instant.ofEpochMilli(millis(it)) }, r.readAt?.let { Instant.ofEpochMilli(millis(it)) },
            )
        }
    }

    private suspend fun changed(block: suspend () -> Unit): AppResult<Unit> {
        if (account.userId == null) return fail(AppError.NotSignedIn)
        return attempt {
            block()
            engine.refresh()
        }
    }
}
