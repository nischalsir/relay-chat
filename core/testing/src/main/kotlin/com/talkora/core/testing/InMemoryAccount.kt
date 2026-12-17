package com.talkora.core.testing

import android.net.Uri
import com.talkora.core.contracts.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

private const val MIN_PASSWORD = com.talkora.core.contracts.PasswordRules.MIN_LENGTH
/** When an in-memory deactivated account would be erased: a fixed date, so screens show the same text every run. */
val DEACTIVATED_UNTIL: java.time.Instant = java.time.Instant.parse("2027-01-01T12:00:00Z")

/** Password "wrong" fails. An email containing "new" goes through verification and profile setup. */
class InMemoryAuthRepository(private val b: InMemoryBackend) : AuthRepository {
    override val session: StateFlow<SessionState> = b.session
    override val email: Flow<String?> = flowOf("you@example.com")
    private val passkeys = MutableStateFlow<List<PasskeyInfo>>(emptyList())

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
        // An account deleted less than 15 days ago: signing in shows the reactivation screen.
        "deactivated" in email -> moveTo(SessionState.Deactivated(email, DEACTIVATED_UNTIL, null))
        else -> moveTo(SessionState.Ready(b.me.id))
    }

    override suspend fun keepAccount(): AppResult<Unit> {
        val gone = b.session.value as? SessionState.Deactivated ?: return ok
        // "recent" stands for a sign-in made with an emailed code a moment ago: no second code is needed.
        if ("recent" in gone.email) return moveTo(SessionState.Ready(b.me.id))
        moveTo(gone.copy(codeSentTo = gone.email))
        return fail(AppError.CodeRequired)
    }

    override suspend fun confirmKeepAccount(code: String): AppResult<Unit> =
        if (code == InMemoryBackend.CODE) moveTo(SessionState.Ready(b.me.id)) else fail(AppError.InvalidCode)

    override suspend fun resendKeepAccountCode(): AppResult<Unit> = ok

    override suspend fun startPasskeySignIn(): AppResult<PasskeyChallenge> = AppResult.Success(
        PasskeyChallenge("inmem-auth-challenge", """{"challenge":"inmem","rpId":"relay-chat-1fg.pages.dev"}"""),
    )

    override suspend fun finishPasskeySignIn(challengeId: String, credentialJson: String): AppResult<Unit> =
        if (challengeId.isBlank() || credentialJson.isBlank()) fail(AppError.InvalidInput("webauthnVerificationFailed"))
        else moveTo(SessionState.Ready(b.me.id))

    override suspend fun startPasskeyRegistration(): AppResult<PasskeyChallenge> = AppResult.Success(
        PasskeyChallenge("inmem-reg-challenge", """{"challenge":"inmem","rp":{"id":"relay-chat-1fg.pages.dev","name":"Relay"}}"""),
    )

    override suspend fun finishPasskeyRegistration(challengeId: String, credentialJson: String): AppResult<PasskeyInfo> {
        if (challengeId.isBlank() || credentialJson.isBlank()) return fail(AppError.InvalidInput("webauthnVerificationFailed"))
        val created = PasskeyInfo(
            id = "pk-${passkeys.value.size + 1}",
            friendlyName = "This device",
            createdAt = java.time.Instant.now(),
            lastUsedAt = null,
        )
        passkeys.update { it + created }
        return AppResult.Success(created)
    }

    override suspend fun listPasskeys(): AppResult<List<PasskeyInfo>> = AppResult.Success(passkeys.value)

    override suspend fun renamePasskey(id: String, friendlyName: String): AppResult<PasskeyInfo> {
        val current = passkeys.value.firstOrNull { it.id == id } ?: return fail(AppError.NotFound)
        val updated = current.copy(friendlyName = friendlyName.trim().take(120))
        passkeys.update { list -> list.map { if (it.id == id) updated else it } }
        return AppResult.Success(updated)
    }

    override suspend fun deletePasskey(id: String): AppResult<Unit> {
        passkeys.update { list -> list.filterNot { it.id == id } }
        return ok
    }

    override suspend fun sendPasswordReset(email: String): AppResult<Unit> = ok

    override suspend fun resetPassword(email: String, code: String, newPassword: String): AppResult<Unit> = when {
        code != InMemoryBackend.CODE -> fail(AppError.InvalidCode)
        newPassword.length < MIN_PASSWORD -> fail(AppError.WeakPassword)
        else -> ok
    }

    override suspend fun reauthenticate(password: String): AppResult<Unit> =
        if (password == "wrong") fail(AppError.InvalidCredentials) else ok

    override suspend fun requestPasswordChangeCode(): AppResult<Unit> = ok

    override suspend fun changePassword(new: String, code: String?): AppResult<Unit> = when {
        new.length < MIN_PASSWORD -> fail(AppError.WeakPassword)
        code != null && code != InMemoryBackend.CODE -> fail(AppError.InvalidCode)
        else -> ok
    }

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

    override suspend fun isUsernameAvailable(username: String): AppResult<Boolean> {
        val clean = username.trim().lowercase()
        if (!Regex("^[a-z0-9_]{3,20}$").matches(clean)) return AppResult.Success(false)
        return AppResult.Success(b.people.none { it.username == clean } && (b.myProfile.value.username == clean || b.myProfile.value.username != clean))
    }

    override suspend fun claimUsername(username: String): AppResult<Unit> {
        val clean = username.trim().lowercase()
        if (!Regex("^[a-z0-9_]{3,20}$").matches(clean)) return fail(AppError.InvalidInput("username"))
        val cur = b.myProfile.value
        if (cur.username == clean) return ok
        val changedAt = cur.usernameChangedAt
        if (cur.username.isNotBlank() && changedAt != null && changedAt.plus(15, java.time.temporal.ChronoUnit.DAYS).isAfter(java.time.Instant.now())) {
            return fail(AppError.InvalidInput("usernameCooldown"))
        }
        if (b.people.any { it.username == clean }) return fail(AppError.UsernameTaken)
        b.myProfile.update {
            it.copy(
                username = clean,
                usernameChangedAt = if (cur.username.isNotBlank()) java.time.Instant.now() else cur.usernameChangedAt,
            )
        }
        b.session.value = SessionState.Ready(b.me.id)
        return ok
    }

    override suspend fun update(displayName: String, bio: String): AppResult<Unit> {
        if (displayName.isBlank() || displayName.length > 50) return fail(AppError.InvalidInput("displayName"))
        if (bio.length > 160) return fail(AppError.InvalidInput("bio"))
        b.myProfile.update { it.copy(displayName = displayName, bio = bio) }
        return ok
    }

    override suspend fun setSocialLinks(links: List<com.talkora.core.contracts.SocialLink>): AppResult<Unit> {
        if (links.size > 5) return fail(AppError.InvalidInput("links"))
        b.myProfile.update { it.copy(socialLinks = links) }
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

class InMemoryAccountSwitcher(private val b: InMemoryBackend) : AccountSwitcher {
    private val _accounts = MutableStateFlow(
        listOf(
            SavedAccount(
                userId = b.me.id,
                username = b.me.username,
                displayName = b.me.displayName,
                email = "you@example.com",
                photo = b.me.photo,
                active = true,
            ),
        ),
    )
    override val accounts: StateFlow<List<SavedAccount>> = _accounts
    private val _canReturn = MutableStateFlow(false)
    override val canReturnToPrevious: StateFlow<Boolean> = _canReturn
    override val canAddMore: StateFlow<Boolean> = MutableStateFlow(true)

    override fun switchTo(userId: UserId) {
        _accounts.update { list -> list.map { it.copy(active = it.userId == userId) } }
        _canReturn.value = false
        b.session.value = SessionState.Ready(userId)
    }

    override fun addAccount() {
        _canReturn.value = true
        b.session.value = SessionState.SignedOut
    }

    override fun cancelAddAccount() {
        _canReturn.value = false
        val active = _accounts.value.firstOrNull { it.active } ?: _accounts.value.firstOrNull()
        if (active != null) b.session.value = SessionState.Ready(active.userId)
    }
}
