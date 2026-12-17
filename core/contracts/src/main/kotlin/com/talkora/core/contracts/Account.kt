package com.talkora.core.contracts

import android.net.Uri
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant

sealed interface SessionState {
    data object Loading : SessionState
    data object SignedOut : SessionState
    data class NeedsEmailVerification(val email: String) : SessionState
    /** The password was right, but this phone is new to the account: the code emailed to [email] finishes signing in. */
    data class NeedsDeviceCode(val email: String) : SessionState
    /** Signed in, but no username claimed yet. */
    data class NeedsProfile(val userId: UserId) : SessionState
    data class Ready(val userId: UserId) : SessionState
    /**
     * The account was deleted and is waiting out its 15 days before it is erased. Keeping it needs a code emailed to
     * [email]; [codeSentTo] is set once that code has been sent.
     */
    data class Deactivated(val email: String, val purgeAt: Instant, val codeSentTo: String?) : SessionState
}

data class PasskeyChallenge(
    val challengeId: String,
    /** PublicKeyCredentialCreationOptions or PublicKeyCredentialRequestOptions JSON for Credential Manager. */
    val optionsJson: String,
)

data class PasskeyInfo(
    val id: String,
    val friendlyName: String?,
    val createdAt: Instant,
    val lastUsedAt: Instant?,
)

/** One signed-in account remembered on this device for quick switching. */
data class SavedAccount(
    val userId: UserId,
    val username: String,
    val displayName: String,
    val email: String?,
    val photo: MediaRef?,
    val active: Boolean,
)

/** Switches between accounts saved on this device, each with its own isolated database and encryption keys. */
interface AccountSwitcher {
    val accounts: StateFlow<List<SavedAccount>>
    val canReturnToPrevious: StateFlow<Boolean>
    val canAddMore: StateFlow<Boolean>
    fun switchTo(userId: UserId)
    fun addAccount()
    fun cancelAddAccount()
}

interface AuthRepository {
    val session: StateFlow<SessionState>
    /** The signed-in account's email, for account settings. */
    val email: Flow<String?>
    /** [humanCheck] is the pass from the sign-up check, where the server asks for one. */
    suspend fun register(email: String, password: String, humanCheck: String? = null): AppResult<Unit>
    suspend fun verifyEmail(email: String, code: String): AppResult<Unit>
    suspend fun resendVerification(email: String): AppResult<Unit>
    suspend fun signIn(email: String, password: String): AppResult<Unit>
    /** Finishes signing in on a new phone with the code emailed after [signIn]. */
    suspend fun verifyDeviceCode(email: String, code: String): AppResult<Unit> = AppResult.Success(Unit)
    suspend fun resendDeviceCode(email: String): AppResult<Unit> = AppResult.Success(Unit)
    /** Leaves the new-phone code screen and goes back to Sign in. */
    fun cancelDeviceCode() {}
    /** Passkey (WebAuthn) sign-in when logged out. */
    suspend fun startPasskeySignIn(): AppResult<PasskeyChallenge>
    suspend fun finishPasskeySignIn(challengeId: String, credentialJson: String): AppResult<Unit>
    /** Passkey registration and management while signed in. */
    suspend fun startPasskeyRegistration(): AppResult<PasskeyChallenge>
    suspend fun finishPasskeyRegistration(challengeId: String, credentialJson: String): AppResult<PasskeyInfo>
    suspend fun listPasskeys(): AppResult<List<PasskeyInfo>>
    suspend fun renamePasskey(id: String, friendlyName: String): AppResult<PasskeyInfo>
    suspend fun deletePasskey(id: String): AppResult<Unit>
    /** Same result whether or not the email is registered. */
    suspend fun sendPasswordReset(email: String): AppResult<Unit>
    suspend fun resetPassword(email: String, code: String, newPassword: String): AppResult<Unit>
    suspend fun reauthenticate(password: String): AppResult<Unit>
    /** Emails a 6-digit security code to confirm sensitive changes like updating the password. */
    suspend fun requestPasswordChangeCode(): AppResult<Unit>
    suspend fun changePassword(new: String, code: String? = null): AppResult<Unit>
    suspend fun signOut(): AppResult<Unit>
    suspend fun signOutEverywhere(): AppResult<Unit>
    /** Needs a recent sign-in. */
    suspend fun deleteAccount(): AppResult<Unit>
    /** Keeps a deactivated account. Fails with [AppError.CodeRequired] after emailing a code when one is needed. */
    suspend fun keepAccount(): AppResult<Unit> = AppResult.Success(Unit)
    /** Keeps a deactivated account with the code [keepAccount] emailed. */
    suspend fun confirmKeepAccount(code: String): AppResult<Unit> = AppResult.Success(Unit)
    suspend fun resendKeepAccountCode(): AppResult<Unit> = AppResult.Success(Unit)
}

data class Profile(
    val id: UserId,
    val username: String,
    val displayName: String,
    val bio: String,
    val photo: MediaRef?,
    val usernameChangedAt: Instant? = null,
    val accentColor: String? = null,
    val coverPhoto: MediaRef? = null,
    val verifiedAt: Instant? = null,
    /** Public links shown on the person's About page. */
    val socialLinks: List<SocialLink> = emptyList(),
    /** The saved trading-card design key (mint, bloom, pop, code, gold, silver). */
    val cardDesign: String = "mint",
    /** Whether relay-chat-1fg.pages.dev/u/<username> may show the card. */
    val cardPublic: Boolean = false,
    /** The song on the person's profile, played as a short clip. Free for everyone. */
    val song: NoteSong? = null,
    /** A Relay Verified gradient for the display name (aurora, sunset, ocean, gold, candy), or null. */
    val nameStyle: String? = null,
)

enum class HighlightKind(val key: String) { PHOTO("photo"), VIDEO("video"), TEXT("text") }

data class HighlightItem(val id: String, val kind: HighlightKind, val media: MediaRef?, val caption: String, val durationMs: Int?)

/** Stories kept on a profile after their 24 hours. Friends can see them. */
data class Highlight(val id: String, val title: String, val items: List<HighlightItem>)

enum class SocialKind(val key: String, val label: String) {
    INSTAGRAM("instagram", "Instagram"),
    FACEBOOK("facebook", "Facebook"),
    OTHER("other", "Other"),
    ;

    companion object {
        fun fromKey(key: String?): SocialKind? = entries.firstOrNull { it.key == key }
    }
}

/** For Instagram and Facebook [value] is the username; for [SocialKind.OTHER] it is a full http(s) link. */
data class SocialLink(val kind: SocialKind, val value: String)

interface ProfileRepository {
    fun observeMe(): Flow<Profile?>
    fun observe(userId: UserId): Flow<Profile?>
    suspend fun isUsernameAvailable(username: String): AppResult<Boolean> = AppResult.Success(true)
    suspend fun claimUsername(username: String): AppResult<Unit>
    suspend fun update(displayName: String, bio: String): AppResult<Unit>
    suspend fun setPhoto(source: Uri): AppResult<Unit>
    suspend fun removePhoto(): AppResult<Unit>
    suspend fun setCoverPhoto(source: Uri): AppResult<Unit> = AppResult.Success(Unit)
    suspend fun removeCoverPhoto(): AppResult<Unit> = AppResult.Success(Unit)
    /** Replaces all my social links (at most 5). */
    suspend fun setSocialLinks(links: List<SocialLink>): AppResult<Unit> = AppResult.Success(Unit)
    /** Saves my card design (null keeps it) and whether its public page shows it. Verified designs need Verified. */
    suspend fun setProfileCard(design: String?, public: Boolean): AppResult<Unit> = AppResult.Success(Unit)
    /** Null removes the song. */
    suspend fun setProfileSong(song: NoteSong?): AppResult<Unit> = AppResult.Success(Unit)
    /** Relay Verified only; null goes back to the plain name. */
    suspend fun setNameStyle(style: String?): AppResult<Unit> = AppResult.Success(Unit)

    /** [user]'s story highlights: everyone's own, and friends'. Empty for anyone else. */
    suspend fun highlights(user: UserId): AppResult<List<Highlight>> = AppResult.Success(emptyList())
    /** A new highlight; returns its id. */
    suspend fun createHighlight(title: String): AppResult<String> = AppResult.Failure(AppError.Unknown)
    suspend fun renameHighlight(id: String, title: String): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /**
     * Keeps a story in highlight [highlightId]: [bytes] is a copy of the story's photo or video ([mime]),
     * or null for a text story, whose words are [caption].
     */
    suspend fun addToHighlight(highlightId: String, kind: HighlightKind, bytes: ByteArray?, mime: String?, caption: String, durationMs: Int?): AppResult<Unit> =
        AppResult.Failure(AppError.Unknown)
    suspend fun removeHighlightItem(itemId: String): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    suspend fun deleteHighlight(id: String): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** At least 3 characters; debounce in the UI. */
    suspend fun search(usernamePrefix: String): AppResult<List<Profile>>
    fun observeBlocked(): Flow<List<Profile>>
    suspend fun block(userId: UserId): AppResult<Unit>
    suspend fun unblock(userId: UserId): AppResult<Unit>
    suspend fun report(userId: UserId, messageId: MessageId?, reason: String): AppResult<Unit>
}

data class UserSettings(
    val messageNotifications: Boolean,
    val callNotifications: Boolean,
    val showPreview: Boolean,
    val shareLastSeen: Boolean,
    val shareReadReceipts: Boolean,
    val socialNotifications: Boolean = true,
    val walletNotifications: Boolean = true,
    val securityNotifications: Boolean = true,
)

interface SettingsRepository {
    fun observe(): Flow<UserSettings>
    suspend fun update(settings: UserSettings): AppResult<Unit>
}
