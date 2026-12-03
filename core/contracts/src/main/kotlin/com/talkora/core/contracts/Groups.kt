package com.talkora.core.contracts

import java.time.Instant

data class GroupMember(val profile: Profile, val admin: Boolean)

/** How far one member got with a message of mine. */
data class Receipt(val user: UserId, val name: String, val deliveredAt: Instant?, val readAt: Instant?)

/** Group chats: up to [MAX] friends. Admins add, remove and rename; anyone can leave. */
interface GroupRepository {
    /** [members] are friends; I am added. Fails with InvalidInput("needsUpdate") if one of them has an older app. */
    suspend fun create(name: String, members: List<UserId>): AppResult<ConversationId>
    /** Everyone in it now, admins first. */
    suspend fun members(id: ConversationId): AppResult<List<GroupMember>>
    suspend fun add(id: ConversationId, members: List<UserId>): AppResult<Unit>
    suspend fun remove(id: ConversationId, member: UserId): AppResult<Unit>
    suspend fun leave(id: ConversationId): AppResult<Unit>
    suspend fun rename(id: ConversationId, name: String): AppResult<Unit>
    suspend fun setAdmin(id: ConversationId, member: UserId, admin: Boolean): AppResult<Unit>
    /** For a message I sent: each member, and when it reached and was read by them. */
    suspend fun receipts(message: MessageId): AppResult<List<Receipt>>

    companion object {
        const val MAX = 32
        const val NAME_MAX = 50
    }
}
