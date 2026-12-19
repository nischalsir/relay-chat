package com.talkora.core.contracts

import java.time.Instant

data class GroupMember(val profile: Profile, val admin: Boolean)

/** How far one member got with a message of mine. */
data class Receipt(val user: UserId, val name: String, val deliveredAt: Instant?, val readAt: Instant?)

/** A paid group an admin added me to: I'm in once I pay [price]. */
data class GroupInvite(val id: ConversationId, val title: String, val members: Int, val price: Int, val invitedBy: String?)

/** What joining a group costs, if it's [owner]'s (mine) to change, and who is invited but hasn't joined (admins only). */
data class JoinSettings(val price: Int, val owner: Boolean, val invited: List<Profile>)

/** Group chats: up to [MAX] friends. Admins add, remove and rename; anyone can leave. */
interface GroupRepository {
    /** [members] are friends; I am added. Fails with InvalidInput("needsUpdate") if one of them has an older app. */
    suspend fun create(name: String, members: List<UserId>): AppResult<ConversationId>
    /** Everyone in it now, admins first. */
    suspend fun members(id: ConversationId): AppResult<List<GroupMember>>
    suspend fun add(id: ConversationId, members: List<UserId>): AppResult<Unit>
    suspend fun remove(id: ConversationId, member: UserId): AppResult<Unit>
    suspend fun leave(id: ConversationId): AppResult<Unit>
    /** Null when the server doesn't have prices yet. */
    suspend fun joinSettings(id: ConversationId): AppResult<JoinSettings?> = AppResult.Success(null)
    /** Whoever made the group only: 0 makes joining free. */
    suspend fun setJoinStars(id: ConversationId, stars: Int): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** Paid groups I'm invited to, newest first. */
    suspend fun invites(): AppResult<List<GroupInvite>> = AppResult.Success(emptyList())
    /** Joins a group I'm invited to, paying [price]; trying again never pays twice. Nothing is taken when the price is now another one ("priceChanged"). */
    suspend fun join(id: ConversationId, price: Int): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** Turns down my own invite, or as an admin takes back [user]'s. */
    suspend fun removeInvite(id: ConversationId, user: UserId? = null): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    suspend fun rename(id: ConversationId, name: String): AppResult<Unit>
    suspend fun setAdmin(id: ConversationId, member: UserId, admin: Boolean): AppResult<Unit>
    /** For a message I sent: each member, and when it reached and was read by them. */
    suspend fun receipts(message: MessageId): AppResult<List<Receipt>>

    companion object {
        const val MAX = 32
        const val NAME_MAX = 50
    }
}
