package com.talkora.core.contracts

import android.net.Uri
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

sealed interface SessionState {
    data object Loading : SessionState
    data object SignedOut : SessionState
    data class NeedsEmailVerification(val email: String) : SessionState
    /** Signed in, but no username claimed yet. */
    data class NeedsProfile(val userId: UserId) : SessionState
    data class Ready(val userId: UserId) : SessionState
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
    /** Same result whether or not the email is registered. */
    suspend fun sendPasswordReset(email: String): AppResult<Unit>
    suspend fun resetPassword(email: String, code: String, newPassword: String): AppResult<Unit>
    suspend fun reauthenticate(password: String): AppResult<Unit>
    suspend fun changePassword(new: String): AppResult<Unit>
    suspend fun signOut(): AppResult<Unit>
    suspend fun signOutEverywhere(): AppResult<Unit>
    /** Needs a recent sign-in. */
    suspend fun deleteAccount(): AppResult<Unit>
}

data class Profile(
    val id: UserId,
    val username: String,
    val displayName: String,
    val bio: String,
    val photo: MediaRef?,
)

interface ProfileRepository {
    fun observeMe(): Flow<Profile?>
    fun observe(userId: UserId): Flow<Profile?>
    suspend fun claimUsername(username: String): AppResult<Unit>
    suspend fun update(displayName: String, bio: String): AppResult<Unit>
    suspend fun setPhoto(source: Uri): AppResult<Unit>
    suspend fun removePhoto(): AppResult<Unit>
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
)

interface SettingsRepository {
    fun observe(): Flow<UserSettings>
    suspend fun update(settings: UserSettings): AppResult<Unit>
}
