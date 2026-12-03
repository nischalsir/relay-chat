package com.talkora.core.testing

import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.SafetyNumber
import com.talkora.core.contracts.SafetyNumbers
import com.talkora.core.contracts.SafetyState
import com.talkora.core.contracts.UserId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Safety numbers for screens and tests: [digits] per person, and [changeCode] to act out a key change. */
class InMemorySafety(private val digits: (UserId) -> String? = { u -> (u.value.hashCode().toLong() and 0xffffffff).toString().padStart(10, '0').repeat(6) }) : SafetyNumbers {
    private val states = MutableStateFlow<Map<UserId, SafetyState>>(emptyMap())
    private val extra = mutableMapOf<UserId, Int>()

    private fun code(user: UserId) = digits(user)?.let { d -> extra[user]?.let { n -> d.dropLast(5) + n.toString().padStart(5, '0') } ?: d }

    fun changeCode(user: UserId) {
        extra[user] = (extra[user] ?: 0) + 1
        states.update { it + (user to SafetyState(changed = true, verified = false)) }
    }

    override suspend fun number(user: UserId): AppResult<SafetyNumber?> =
        AppResult.Success(code(user)?.let { SafetyNumber(it, "relay-safety:1:$it", states.value[user]?.verified == true) })

    override fun state(user: UserId): Flow<SafetyState> = states.map { it[user] ?: SafetyState() }

    override suspend fun check(user: UserId) = Unit

    override suspend fun setVerified(user: UserId, verified: Boolean): AppResult<Unit> {
        states.update { it + (user to SafetyState(changed = false, verified = verified)) }
        return AppResult.Success(Unit)
    }

    override fun dismissChange(user: UserId) = states.update { it + (user to (it[user] ?: SafetyState()).copy(changed = false)) }

    override suspend fun matches(user: UserId, scanned: String): AppResult<Boolean?> {
        val theirs = scanned.removePrefix("relay-safety:1:").takeIf { scanned.startsWith("relay-safety:1:") } ?: return AppResult.Success(null)
        return AppResult.Success(theirs == code(user))
    }
}
