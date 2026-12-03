package com.talkora.core.testing

import android.net.Uri
import com.talkora.core.contracts.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

private const val MIN_PASSWORD = 10

/** Password "wrong" fails. An email containing "new" goes through verification and profile setup. */
class InMemoryAuthRepository(private val b: InMemoryBackend) : AuthRepository {
    override val session: StateFlow<SessionState> = b.session
    override val email: Flow<String?> = flowOf("you@example.com")

    override suspend fun register(email: String, password: String, humanCheck: String?): AppResult<Unit> = when {
        "@" !in email -> fail(AppError.InvalidInput("email"))
        password.length < MIN_PASSWORD -> fail(AppError.WeakPassword)
        else -> moveTo(SessionState.NeedsEmailVerification(email))
    }

    override suspend fun verifyEmail(email: String, code: String): AppResult<Unit> =
        if (code == InMemoryBackend.CODE) moveTo(SessionState.NeedsProfile(b.me.id)) else fail(AppError.InvalidCode)

    override suspend fun resendVerification(email: String): AppResult<Unit> = ok

    override suspend fun signIn(email: String, password: String): AppResult<Unit> = when {
        password == "wrong" -> fail(AppError.InvalidCredentials)
        "new" in email -> moveTo(SessionState.NeedsEmailVerification(email))
        else -> moveTo(SessionState.Ready(b.me.id))
    }

    override suspend fun sendPasswordReset(email: String): AppResult<Unit> = ok

    override suspend fun resetPassword(email: String, code: String, newPassword: String): AppResult<Unit> = when {
        code != InMemoryBackend.CODE -> fail(AppError.InvalidCode)
        newPassword.length < MIN_PASSWORD -> fail(AppError.WeakPassword)
        else -> ok
    }

    override suspend fun reauthenticate(password: String): AppResult<Unit> =
        if (password == "wrong") fail(AppError.InvalidCredentials) else ok

    override suspend fun changePassword(new: String): AppResult<Unit> =
        if (new.length < MIN_PASSWORD) fail(AppError.WeakPassword) else ok

    override suspend fun signOut(): AppResult<Unit> = moveTo(SessionState.SignedOut)
    override suspend fun signOutEverywhere(): AppResult<Unit> = signOut()
    override suspend fun deleteAccount(): AppResult<Unit> = signOut()

    private fun moveTo(state: SessionState): AppResult<Unit> {
        b.session.value = state
        return ok
    }
}

class InMemoryProfileRepository(private val b: InMemoryBackend) : ProfileRepository {
    override fun observeMe(): Flow<Profile?> = b.myProfile

    override fun observe(userId: UserId): Flow<Profile?> =
        if (userId == b.me.id) b.myProfile else flowOf(b.profile(userId))

    override suspend fun claimUsername(username: String): AppResult<Unit> {
        if (!Regex("^[a-z0-9_]{3,20}$").matches(username)) return fail(AppError.InvalidInput("username"))
        if (b.people.any { it.username == username }) return fail(AppError.UsernameTaken)
        b.myProfile.update { it.copy(username = username) }
        b.session.value = SessionState.Ready(b.me.id)
        return ok
    }

    override suspend fun update(displayName: String, bio: String): AppResult<Unit> {
        if (displayName.isBlank() || displayName.length > 50) return fail(AppError.InvalidInput("displayName"))
        if (bio.length > 160) return fail(AppError.InvalidInput("bio"))
        b.myProfile.update { it.copy(displayName = displayName, bio = bio) }
        return ok
    }

    /** Not simulated: needs a real file store. */
    override suspend fun setPhoto(source: Uri): AppResult<Unit> = fail(AppError.Unknown)

    override suspend fun removePhoto(): AppResult<Unit> {
        b.myProfile.update { it.copy(photo = null) }
        return ok
    }

    override suspend fun search(usernamePrefix: String): AppResult<List<Profile>> {
        if (usernamePrefix.length < 3) return fail(AppError.InvalidInput("usernamePrefix"))
        val prefix = usernamePrefix.lowercase()
        return AppResult.Success(b.people.filter { it.username.startsWith(prefix) && it.id !in b.blocked.value })
    }

    override fun observeBlocked(): Flow<List<Profile>> = b.blocked.map { ids -> b.people.filter { it.id in ids } }

    override suspend fun block(userId: UserId): AppResult<Unit> {
        b.blocked.update { it + userId }
        return ok
    }

    override suspend fun unblock(userId: UserId): AppResult<Unit> {
        b.blocked.update { it - userId }
        return ok
    }

    override suspend fun report(userId: UserId, messageId: MessageId?, reason: String): AppResult<Unit> = ok
}

class InMemorySettingsRepository(private val b: InMemoryBackend) : SettingsRepository {
    override fun observe(): Flow<UserSettings> = b.settings

    override suspend fun update(settings: UserSettings): AppResult<Unit> {
        b.settings.value = settings
        return ok
    }
}
