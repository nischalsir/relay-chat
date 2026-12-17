package com.talkora.core.data

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.PasskeyChallenge
import com.talkora.core.contracts.PasskeyInfo
import com.talkora.core.contracts.PasswordRules
import com.talkora.core.contracts.SessionState
import com.talkora.core.contracts.UserId
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.annotations.SupabaseExperimental
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.SignOutScope
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.providers.builtin.OTP
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(SupabaseExperimental::class)
internal class SupabaseAuthRepository(
    private val client: SupabaseClient,
    private val account: Account,
    private val store: SecureStore,
    private val throwaway: () -> SupabaseClient,
    /** Removes chats from the device. */
    private val wipe: suspend () -> Unit,
    scope: CoroutineScope,
    private val afterSignOut: () -> Unit = {},
    private val before: suspend () -> Unit = {},
    private val onGlobalSignOutFailed: () -> Unit = {},
    /** Kept for the life of the install, across sign-outs: it is how the server recognises this phone. */
    private val deviceStore: SecureStore = store,
    private val deviceName: String = "",
) : AuthRepository {
    private val unverified = MutableStateFlow<String?>(null)
    /** The email a new-phone sign-in code was sent to, while that code screen shows. */
    private val deviceCode = MutableStateFlow<String?>(null)
    /** Set while the signed-in account is deleted and waiting out its 15 days. */
    private val deactivated = MutableStateFlow<Deactivation?>(null)
    private val secretLock = kotlinx.coroutines.sync.Mutex()

    init {
        // Restore any pending signup verification email if the app was closed before entering the OTP.
        scope.launch {
            val saved = store.get(PENDING_EMAIL)?.takeIf { it.isNotBlank() }
            if (saved != null && unverified.value == null) unverified.value = saved
        }
        // Whenever an account is signed in here, tell the server about this phone. It is trusted when the sign-in
        // used an emailed code or a passkey, or when the session is older than the new-phone check.
        scope.launch {
            account.state
                .map { (it as? AccountState.SignedIn)?.userId }
                .distinctUntilChanged()
                .collect { userId ->
                    if (userId == null) {
                        deactivated.value = null
                    } else {
                        deviceCheck(client)
                        checkDeactivated()
                    }
                }
        }
    }

    private suspend fun setUnverified(email: String?) {
        unverified.value = email
        store.put(PENDING_EMAIL, email.orEmpty())
    }

    override val session: StateFlow<SessionState> =
        combine(account.state, unverified, deviceCode, deactivated, ::sessionFor)
            .stateIn(scope, SharingStarted.Eagerly, SessionState.Loading)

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
            setUnverified(address)
        }
    }

    override suspend fun verifyEmail(email: String, code: String): AppResult<Unit> = attempt {
        client.auth.verifyEmailOtp(OtpType.Email.SIGNUP, email.trim(), code.trim())
        // Hold VerifyEmailScreen until the profile loads so SplashScreen never flashes before Setup Profile.
        withTimeoutOrNull(10_000) {
            account.state.first { it is AccountState.SignedIn && it.profile != null }
        }
        setUnverified(null)
    }

    override suspend fun resendVerification(email: String): AppResult<Unit> =
        attempt { client.auth.resendEmail(OtpType.Email.SIGNUP, email.trim()) }

    override suspend fun signIn(email: String, password: String): AppResult<Unit> {
        val address = email.trim()
        // A phone this account hasn't trusted yet: the password is checked on a separate client, so this phone is
        // never signed in until the code emailed to the account is entered.
        when (val gate = attempt { passwordOpensOnThisPhone(address, password) }) {
            is AppResult.Failure -> {
                if (gate.error == AppError.EmailNotVerified) setUnverified(address)
                return fail(gate.error)
            }
            is AppResult.Success -> if (!gate.value) {
                val sent = attempt { sendDeviceCode(address) }
                if (sent is AppResult.Success) deviceCode.value = address
                return sent
            }
        }
        val result = attempt {
            signInWith(address, password)
            withTimeoutOrNull(10_000) {
                account.state.first { it is AccountState.SignedIn && it.profile != null }
            }
            checkDeactivated()
        }
        when {
            result is AppResult.Success -> setUnverified(null)
            result is AppResult.Failure && result.error == AppError.EmailNotVerified -> setUnverified(address)
        }
        return result
    }

    override suspend fun verifyDeviceCode(email: String, code: String): AppResult<Unit> {
        val clean = code.trim()
        if (clean.length < 6) return fail(AppError.InvalidCode)
        return attempt {
            client.auth.verifyEmailOtp(OtpType.Email.EMAIL, email.trim(), clean)
            deviceCheck(client)
            checkDeactivated()
            // Hold the code screen until the profile loads, as after verifying a new account's email.
            withTimeoutOrNull(10_000) {
                account.state.first { it is AccountState.SignedIn && it.profile != null }
            }
            deviceCode.value = null
            setUnverified(null)
        }
    }

    override suspend fun resendDeviceCode(email: String): AppResult<Unit> = attempt { sendDeviceCode(email.trim()) }

    override fun cancelDeviceCode() {
        deviceCode.value = null
    }

    /** Asks the server whether the signed-in account is deactivated. Unknown (offline) leaves the last answer. */
    private suspend fun checkDeactivated() {
        val status = try {
            client.postgrest.rpc("deactivation_status").decodeAs<DeactivationStatus>()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        val purgeAt = status.purgeAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
        deactivated.value = if (status.deactivated && purgeAt != null) {
            Deactivation(
                email = client.auth.currentUserOrNull()?.email.orEmpty(),
                purgeAt = purgeAt,
                codeSentTo = deactivated.value?.codeSentTo,
            )
        } else {
            null
        }
    }

    override suspend fun keepAccount(): AppResult<Unit> {
        val gone = deactivated.value ?: return done
        val result = attempt { client.postgrest.rpc("reactivate"); Unit }
        return when {
            result is AppResult.Success -> kept()
            result is AppResult.Failure && result.error == AppError.CodeRequired -> {
                val sent = attempt { sendDeviceCode(gone.email) }
                if (sent is AppResult.Failure) return sent
                deactivated.value = gone.copy(codeSentTo = gone.email)
                fail(AppError.CodeRequired)
            }
            else -> result
        }
    }

    override suspend fun confirmKeepAccount(code: String): AppResult<Unit> {
        val gone = deactivated.value ?: return done
        val clean = code.trim()
        if (clean.length < 6) return fail(AppError.InvalidCode)
        val result = attempt {
            client.auth.verifyEmailOtp(OtpType.Email.EMAIL, gone.email, clean)
            client.postgrest.rpc("reactivate")
            Unit
        }
        return if (result is AppResult.Success) kept() else result
    }

    override suspend fun resendKeepAccountCode(): AppResult<Unit> {
        val gone = deactivated.value ?: return done
        return attempt { sendDeviceCode(gone.email) }
    }

    /** The account is back: show its restored profile. */
    private suspend fun kept(): AppResult<Unit> {
        attempt { account.refresh() }
        deactivated.value = null
        return done
    }

    /** Signs in on a throwaway client: true when this phone may sign in with the password alone. */
    private suspend fun passwordOpensOnThisPhone(address: String, password: String): Boolean {
        val temporary = throwaway()
        try {
            temporary.auth.signInWith(Email) {
                email = address
                this.password = password
            }
            // Fail closed: require an explicit "trusted" verdict; transient/network errors surface instead of bypassing OTP.
            val verdict = deviceCheck(temporary) ?: throw java.io.IOException("device_check_failed")
            return verdict == DEVICE_TRUSTED
        } finally {
            withContext(NonCancellable) {
                attempt { temporary.auth.signOut(SignOutScope.LOCAL) }
                temporary.close()
            }
        }
    }

    /** Emails the account a 6-digit sign-in code. Never creates an account. */
    private suspend fun sendDeviceCode(address: String) {
        client.auth.signInWith(OTP) {
            email = address
            createUser = false
        }
    }

    /** "trusted" or "needs_code", or null when the server could not say. */
    private suspend fun deviceCheck(supabase: SupabaseClient): String? = try {
        val secret = deviceSecret()
        supabase.postgrest.rpc(
            "device_check",
            kotlinx.serialization.json.buildJsonObject {
                put("device_secret", kotlinx.serialization.json.JsonPrimitive(secret))
                put("device_name", kotlinx.serialization.json.JsonPrimitive(deviceName.take(80)))
            },
        ).decodeAs<String>()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** A random secret made once per install; the server keeps only its hash. */
    private suspend fun deviceSecret(): String = secretLock.withLock {
        deviceStore.get(DEVICE_SECRET)?.takeIf { it.length >= 32 }?.let { return@withLock it }
        val bytes = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        val fresh = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        deviceStore.put(DEVICE_SECRET, fresh)
        fresh
    }

    override suspend fun startPasskeySignIn(): AppResult<PasskeyChallenge> = attempt {
        passkeyOptions("authentication", accessToken = null)
    }

    /**
     * Asks Supabase Auth for passkey options over plain HTTP.
     *
     * supabase-kt 3.9.0 reads `expires_at` as an ISO date, but the server sends Unix seconds,
     * so `passkeys.startRegistration()` / `startAuthentication()` always fail to parse.
     * Only these two calls are affected; the verify calls still go through supabase-kt.
     */
    private suspend fun passkeyOptions(kind: String, accessToken: String?): PasskeyChallenge =
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            val url = java.net.URL("${client.supabaseHttpUrl.trimEnd('/')}/auth/v1/passkeys/$kind/options")
            val connection = (url.openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 15_000
                doOutput = true
                setRequestProperty("apikey", client.supabaseKey)
                setRequestProperty("Authorization", "Bearer ${accessToken ?: client.supabaseKey}")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
            }
            try {
                connection.outputStream.use { it.write("{}".toByteArray()) }
                val status = connection.responseCode
                val body = (if (status in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                parsePasskeyOptions(status, body)
            } finally {
                connection.disconnect()
            }
        }

    override suspend fun finishPasskeySignIn(challengeId: String, credentialJson: String): AppResult<Unit> {
        val result = attempt {
            client.auth.passkeys.verifyAuthentication(challengeId, credentialJson)
            withTimeoutOrNull(10_000) {
                account.state.first { it is AccountState.SignedIn && it.profile != null }
            }
            setUnverified(null)
        }
        return result
    }

    override suspend fun startPasskeyRegistration(): AppResult<PasskeyChallenge> = attempt {
        client.awaitSession()
        val token = client.auth.currentAccessTokenOrNull() ?: throw ServerCodeException("not_signed_in")
        passkeyOptions("registration", accessToken = token)
    }

    override suspend fun finishPasskeyRegistration(challengeId: String, credentialJson: String): AppResult<PasskeyInfo> = attempt {
        client.awaitSession()
        val res = client.auth.passkeys.verifyRegistration(challengeId, credentialJson)
        PasskeyInfo(
            id = res.id,
            friendlyName = res.friendlyName,
            createdAt = Instant.ofEpochMilli(res.createdAt.toEpochMilliseconds()),
            lastUsedAt = null,
        )
    }

    override suspend fun listPasskeys(): AppResult<List<PasskeyInfo>> = attempt {
        client.awaitSession()
        client.auth.passkeys.list().map { item ->
            PasskeyInfo(
                id = item.id,
                friendlyName = item.friendlyName,
                createdAt = Instant.ofEpochMilli(item.createdAt.toEpochMilliseconds()),
                lastUsedAt = item.lastUsedAt?.let { Instant.ofEpochMilli(it.toEpochMilliseconds()) },
            )
        }
    }

    override suspend fun renamePasskey(id: String, friendlyName: String): AppResult<PasskeyInfo> = attempt {
        client.awaitSession()
        val item = client.auth.passkeys.update(id, friendlyName.trim().take(120))
        PasskeyInfo(
            id = item.id,
            friendlyName = item.friendlyName,
            createdAt = Instant.ofEpochMilli(item.createdAt.toEpochMilliseconds()),
            lastUsedAt = item.lastUsedAt?.let { Instant.ofEpochMilli(it.toEpochMilliseconds()) },
        )
    }

    override suspend fun deletePasskey(id: String): AppResult<Unit> = attempt {
        client.awaitSession()
        client.auth.passkeys.delete(id)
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
                checkNotPersonalInDb(temporary, email.trim(), newPassword)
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

    override suspend fun requestPasswordChangeCode(): AppResult<Unit> = attempt {
        client.auth.reauthenticate()
    }

    override suspend fun changePassword(new: String, code: String?): AppResult<Unit> {
        if (new.length < MIN_PASSWORD) return fail(AppError.WeakPassword)
        val cleanCode = code?.trim()
        if (cleanCode != null && cleanCode.length < 6) return fail(AppError.InvalidCode)
        return attempt {
            checkNotPersonalInDb(client, client.auth.currentUserOrNull()?.email, new)
            client.auth.updateUser {
                password = new
                if (cleanCode != null) nonce = cleanCode
            }
            client.auth.signOut(SignOutScope.OTHERS)
        }
    }

    private suspend fun checkNotPersonalInDb(supabase: SupabaseClient, email: String?, password: String) {
        val uid = supabase.auth.currentUserOrNull()?.id
        val profile = uid?.let {
            try {
                supabase.postgrest.from("profiles")
                    .select(Columns.list("username", "display_name")) {
                        filter { eq("id", it) }
                        limit(1)
                    }
                    .decodeSingleOrNull<PersonalProfileRow>()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        val personal = PasswordRules.personalWords(profile?.displayName, profile?.username, email)
        if (PasswordRules.Rule.NOT_PERSONAL in PasswordRules.broken(password, personal)) {
            throw ServerCodeException("password_personal")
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
        if (result is AppResult.Success) {
            withContext(NonCancellable) { forget() }
        } else {
            onGlobalSignOutFailed()
        }
        return result
    }

    /** Needs [reauthenticate] in the last few minutes. */
    override suspend fun deleteAccount(): AppResult<Unit> {
        if (client.auth.currentSessionOrNull() == null) return fail(AppError.NotSignedIn)
        val result = attempt { client.functions.invoke("delete-account") }
        if (result is AppResult.Failure) return result
        withContext(NonCancellable) {
            attempt { before() }
            forget()
        }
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
        deviceCode.value = null
        deactivated.value = null
        wipe()
        afterSignOut()
    }

    private companion object {
        const val MIN_PASSWORD = com.talkora.core.contracts.PasswordRules.MIN_LENGTH
        const val PENDING_EMAIL = "pending_verification_email"
        const val DEVICE_SECRET = "device_secret"
        const val DEVICE_TRUSTED = "trusted"
        const val DEVICE_NEEDS_CODE = "needs_code"
    }
}

@Serializable
private data class DeactivationStatus(
    val deactivated: Boolean = false,
    @SerialName("purge_at") val purgeAt: String? = null,
)

@Serializable
private data class PersonalProfileRow(
    val username: String? = null,
    @SerialName("display_name") val displayName: String? = null,
)
