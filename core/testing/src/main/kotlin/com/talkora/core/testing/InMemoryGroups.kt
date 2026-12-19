package com.talkora.core.testing

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.GroupInvite
import com.talkora.core.contracts.GroupMember
import com.talkora.core.contracts.GroupRepository
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.Receipt
import com.talkora.core.contracts.UserId
import java.util.UUID

/** Groups for screens and tests: kept in memory, with the people [profiles] knows. */
class InMemoryGroups(private val me: UserId = UserId("me"), private val profiles: (UserId) -> Profile? = { null }) : GroupRepository {
    private class Group(var name: String, val members: MutableMap<UserId, Boolean>)
    private val groups = mutableMapOf<ConversationId, Group>()

    private fun profile(id: UserId) = profiles(id) ?: Profile(id, id.value, id.value, "", null)

    override suspend fun create(name: String, members: List<UserId>): AppResult<ConversationId> {
        if (name.isBlank()) return AppResult.Failure(AppError.InvalidInput("groupName"))
        if (members.isEmpty()) return AppResult.Failure(AppError.InvalidInput("members"))
        val id = ConversationId(UUID.randomUUID().toString())
        groups[id] = Group(name.trim(), (listOf(me to true) + members.map { it to false }).toMap().toMutableMap())
        return AppResult.Success(id)
    }

    override suspend fun members(id: ConversationId): AppResult<List<GroupMember>> =
        groups[id]?.let { g -> AppResult.Success(g.members.map { (u, a) -> GroupMember(profile(u), a) }.sortedByDescending { it.admin }) }
            ?: AppResult.Failure(AppError.NotFound)

    private fun admin(id: ConversationId, block: (Group) -> Unit): AppResult<Unit> {
        val g = groups[id] ?: return AppResult.Failure(AppError.NotFound)
        if (g.members[me] != true) return AppResult.Failure(AppError.InvalidInput("notAdmin"))
        block(g)
        return AppResult.Success(Unit)
    }

    override suspend fun add(id: ConversationId, members: List<UserId>) = admin(id) { g -> members.forEach { g.members.putIfAbsent(it, false) } }
    override suspend fun remove(id: ConversationId, member: UserId) = admin(id) { it.members.remove(member) }
    override suspend fun rename(id: ConversationId, name: String) = admin(id) { it.name = name.trim() }
    override suspend fun setAdmin(id: ConversationId, member: UserId, admin: Boolean) = admin(id) { it.members[member] = admin }
    override suspend fun leave(id: ConversationId): AppResult<Unit> {
        groups[id]?.members?.remove(me)
        return AppResult.Success(Unit)
    }

    override suspend fun receipts(message: MessageId): AppResult<List<Receipt>> = AppResult.Success(emptyList())

    /** Paid groups I'm invited to, at their price now, and what I paid so far. */
    val invited = mutableListOf<GroupInvite>()
    var paid = 0
        private set

    override suspend fun invites(): AppResult<List<GroupInvite>> = AppResult.Success(invited.toList())

    override suspend fun join(id: ConversationId, price: Int): AppResult<Unit> {
        val invite = invited.firstOrNull { it.id == id } ?: return AppResult.Failure(AppError.NotFound)
        if (invite.price != price) return AppResult.Failure(AppError.InvalidInput("priceChanged"))
        paid += price
        invited.remove(invite)
        return AppResult.Success(Unit)
    }

    override suspend fun removeInvite(id: ConversationId, user: UserId?): AppResult<Unit> {
        invited.removeAll { it.id == id }
        return AppResult.Success(Unit)
    }

    fun nameOf(id: ConversationId) = groups[id]?.name
}
