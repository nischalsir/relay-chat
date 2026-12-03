package com.talkora.core.data

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.SessionState
import com.talkora.core.contracts.UserId
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.SignOutScope
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.functions.functions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

internal class SupabaseAuthRepository(
    private val client: SupabaseClient,
    private val account: Account,
    private val store: SecureStore,
    private val throwaway: () -> SupabaseClient,
    /** Removes chats from the device. */
    private val wipe: suspend () -> Unit,
    scope: CoroutineScope,
    private val before: suspend () -> Unit = {},
) : AuthRepository {
    private val unverified = MutableStateFlow<String?>(null)

    override val session: StateFlow<SessionState> = combine(account.state, unverified) { state, email ->
        when (state) {
            AccountState.Loading -> SessionState.Loading
            AccountState.SignedOut -> email?.let { SessionState.NeedsEmailVerification(it) } ?: SessionState.SignedOut
            is AccountState.SignedIn -> when {
                state.profile == null -> SessionState.Loading
                state.profile.username == null -> SessionState.NeedsProfile(UserId(state.userId))
                else -> SessionState.Ready(UserId(state.userId))
            }
        }
    }.stateIn(scope, SharingStarted.Eagerly, SessionState.Loading)

    override val email: Flow<String?> =
        client.auth.sessionStatus.map { client.auth.currentUserOrNull()?.email }.distinctUntilChanged()

    override suspend fun register(email: String, password: String, humanCheck: String?): AppResult<Unit> {
        val address = email.trim()
        if ('@' !in address) return fail(AppError.InvalidInput("email"))
        if (password.length < MIN_PASSWORD) return fail(AppError.WeakPassword)
        return attempt {
            client.auth.signUpWith(Email) {
                this.email = address
                this.password = password
                if (humanCheck != null) data = kotlinx.serialization.json.buildJsonObject {
                    put("turnstile", kotlinx.serialization.json.JsonPrimitive(humanCheck))
                }
            }
            unverified.value = address
        }
    }

    override suspend fun verifyEmail(email: String, code: String): AppResult<Unit> = attempt {
        client.auth.verifyEmailOtp(OtpType.Email.SIGNUP, email.trim(), code.trim())
        unverified.value = null
    }

    override suspend fun resendVerification(email: String): AppResult<Unit> =
        attempt { client.auth.resendEmail(OtpType.Email.SIGNUP, email.trim()) }

    override suspend fun signIn(email: String, password: String): AppResult<Unit> {
        val address = email.trim()
        val result = attempt { signInWith(address, password) }
        when {
            result is AppResult.Success -> unverified.value = null
            result is AppResult.Failure && result.error == AppError.EmailNotVerified -> unverified.value = address
        }
        return result
    }

    override suspend fun sendPasswordReset(email: String): AppResult<Unit> =
        attempt { client.auth.resetPasswordForEmail(email.trim()) }

    /**
     * Verifying a reset code signs in, so it is done on a separate client. The app is never signed in by a
     * reset, whether or not the new password is accepted. Success ends every existing session.
     */
    override suspend fun resetPassword(email: String, code: String, newPassword: String): AppResult<Unit> {
        if (newPassword.length < MIN_PASSWORD) return fail(AppError.WeakPassword)
        val temporary = throwaway()
        return try {
            attempt {
                temporary.auth.verifyEmailOtp(OtpType.Email.RECOVERY, email.trim(), code.trim())
                temporary.auth.updateUser { password = newPassword }
                temporary.auth.signOut(SignOutScope.GLOBAL)
            }
        } finally {
            withContext(NonCancellable) {
                attempt { temporary.auth.signOut(SignOutScope.LOCAL) }
                temporary.close()
            }
        }
    }

    override suspend fun reauthenticate(password: String): AppResult<Unit> {
        val email = client.auth.currentUserOrNull()?.email ?: return fail(AppError.NotSignedIn)
        return attempt { signInWith(email, password) }
    }

    override suspend fun changePassword(new: String): AppResult<Unit> {
        if (new.length < MIN_PASSWORD) return fail(AppError.WeakPassword)
        return attempt {
            client.auth.updateUser { password = new }
            client.auth.signOut(SignOutScope.OTHERS)
        }
    }

    override suspend fun signOut(): AppResult<Unit> = withContext(NonCancellable) {
        attempt { before() }
        // Signing out must work offline, so the device is cleared whatever the server says.
        attempt { client.auth.signOut(SignOutScope.LOCAL) }
        forget()
        done
    }

    /** Fails, without signing out here, if the server could not be told. */
    override suspend fun signOutEverywhere(): AppResult<Unit> {
        if (client.auth.currentSessionOrNull() == null) return fail(AppError.Offline)
        attempt { before() }
        val result = attempt { client.auth.signOut(SignOutScope.GLOBAL) }
        if (result is AppResult.Success) withContext(NonCancellable) { forget() }
        return result
    }

    /** Needs [reauthenticate] in the last few minutes. */
    override suspend fun deleteAccount(): AppResult<Unit> {
        if (client.auth.currentSessionOrNull() == null) return fail(AppError.NotSignedIn)
        val result = attempt { client.functions.invoke("delete-account") }
        if (result is AppResult.Failure) return result
        withContext(NonCancellable) { forget() }
        return done
    }

    private suspend fun signInWith(address: String, secret: String) {
        client.auth.signInWith(Email) {
            email = address
            password = secret
        }
    }

    private suspend fun forget() {
        client.auth.clearSession()
        store.clear()
        unverified.value = null
        wipe()
    }

    private companion object {
        const val MIN_PASSWORD = 10
    }
}
