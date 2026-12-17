package com.talkora.ui.auth

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.PasswordRules
import com.talkora.core.contracts.PhoneRepository
import com.talkora.core.contracts.ProfileRepository
import com.talkora.core.contracts.SessionState
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.phone.PhoneDraft
import com.talkora.ui.phone.phoneMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.random.Random

enum class UsernameAvailability { NONE, CHECKING, AVAILABLE, TAKEN }

enum class SetupField { NAME, USERNAME, PHONE, BIO }

data class AuthUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val infoMessage: String? = null,
    val resetCodeSentTo: String? = null,
    val resetComplete: Boolean = false,
    val pickedAvatarUri: Uri? = null,
    val photoError: String? = null,
    val setupFieldErrors: Map<SetupField, String> = emptyMap(),
    val usernameAvailability: UsernameAvailability = UsernameAvailability.NONE,
    val checkedUsername: String = "",
    val usernameSuggestions: List<String> = emptyList(),
    /** The server keeps phone numbers, so setup asks for one and won't finish without it. */
    val phoneNeeded: Boolean = false,
    /** The number typed on Create account, saved once the account exists (at the end of profile setup). */
    val signupPhone: PhoneDraft? = null,
)

internal object UsernameSuggestions {
    private val validPattern = Regex("^[a-z0-9_]{3,20}$")
    private val prefixes = listOf("its", "hey", "im", "hi", "the")
    private val tags = listOf("x", "io", "me", "hq", "co", "up", "go", "v")

    /** Builds a randomized candidate pool using underscores, digits, and short affixes (never fixed). */
    fun candidates(rawBase: String, random: Random = Random.Default): List<String> {
        val original = rawBase.trim().lowercase()
        val base = original.filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }.trim('_')
        if (base.length < 2) return emptyList()
        val letterBase = base.trimEnd { it.isDigit() || it == '_' }.ifEmpty { base }
        val root = if (letterBase.length >= 3) letterBase else base
        val randLetter = ('a' + random.nextInt(26))
        val prefix = prefixes[random.nextInt(prefixes.size)]
        val tag = tags[random.nextInt(tags.size)]

        val pool = listOf(
            "${root.take(17)}_${random.nextInt(10, 100)}",
            "${root.take(16)}_${random.nextInt(100, 1000)}",
            "${root.take(18)}${random.nextInt(10, 100)}",
            "${root.take(17)}${random.nextInt(100, 1000)}",
            "${root.take(17)}_${randLetter}${random.nextInt(1, 10)}",
            "${prefix}_${root.take(20 - prefix.length - 1)}",
            "${root.take(16)}_${tag}${random.nextInt(1, 10)}",
            "${root.take(17)}_${random.nextInt(10, 100)}",
            "${root.take(16)}${random.nextInt(1000, 10000)}",
            "${base.take(17)}_${random.nextInt(10, 100)}",
        )
        return pool
            .map { it.lowercase() }
            .filter { it != original && validPattern.matches(it) }
            .distinct()
            .shuffled(random)
    }
}

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val profileRepository: ProfileRepository,
    private val phones: PhoneRepository = PhoneRepository.None,
) : ViewModel() {

    val session: StateFlow<SessionState> = authRepository.session

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private var actionJob: Job? = null
    private var usernameCheckJob: Job? = null
    private var latestUsernameInput: String = ""

    init {
        viewModelScope.launch {
            authRepository.session.collect { current ->
                if (current is SessionState.NeedsProfile) {
                    val needed = phones.available()
                    _uiState.update { it.copy(phoneNeeded = needed) }
                }
            }
        }
        viewModelScope.launch {
            var previous: SessionState? = null
            authRepository.session.collect { current ->
                if (previous != null && previous != current) {
                    if (current == SessionState.SignedOut) {
                        onSessionReset()
                    } else {
                        usernameCheckJob?.cancel()
                        usernameCheckJob = null
                        latestUsernameInput = ""
                        _uiState.update {
                            it.copy(
                                pickedAvatarUri = null,
                                photoError = null,
                                setupFieldErrors = emptyMap(),
                                usernameAvailability = UsernameAvailability.NONE,
                                checkedUsername = "",
                                usernameSuggestions = emptyList(),
                                error = null,
                                infoMessage = null,
                            )
                        }
                    }
                }
                previous = current
            }
        }
    }

    private fun cancelInFlight() {
        actionJob?.cancel()
        actionJob = null
        usernameCheckJob?.cancel()
        usernameCheckJob = null
        latestUsernameInput = ""
    }

    fun onSessionReset() {
        cancelInFlight()
        _uiState.value = AuthUiState()
    }

    fun clearMessages() {
        _uiState.update { it.copy(error = null, infoMessage = null) }
    }

    fun resetPasswordFlowState() {
        _uiState.update { it.copy(error = null, infoMessage = null, resetCodeSentTo = null, resetComplete = false) }
    }

    fun setLoginNotice(message: String) {
        _uiState.update {
            it.copy(
                loading = false,
                error = null,
                infoMessage = message,
                resetCodeSentTo = null,
                resetComplete = false,
            )
        }
    }

    fun signIn(email: String, password: String) {
        val trimmedEmail = email.trim()
        if (trimmedEmail.isBlank() || password.isBlank()) {
            _uiState.update { it.copy(error = "Enter your email and password.") }
            return
        }
        actionJob?.cancel()
        actionJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            when (val res = authRepository.signIn(trimmedEmail, password)) {
                is AppResult.Success -> _uiState.update { it.copy(loading = false) }
                is AppResult.Failure -> _uiState.update {
                    // An unverified email moves to the code screen by itself.
                    if (res.error == AppError.EmailNotVerified) it.copy(loading = false, error = null)
                    else it.copy(loading = false, error = res.error.toUserMessage())
                }
            }
        }
    }

    /** Whether the form can be sent; if not, says why. */
    fun canRegister(email: String, password: String, confirmPassword: String): Boolean {
        val problem = when {
            "@" !in email.trim() || email.trim().length < 3 -> "Please enter a valid email address."
            !PasswordRules.isStrong(password, PasswordRules.personalWords(email)) ->
                PasswordRules.problem(password, PasswordRules.personalWords(email))
            password != confirmPassword -> "Passwords do not match"
            else -> null
        }
        if (problem != null) _uiState.update { it.copy(error = problem) }
        return problem == null
    }

    /** The sign-up check did not pass (or its page did not load). */
    /** Keeps the number from Create account until the account is ready to save it. */
    fun setSignupPhone(draft: PhoneDraft?) {
        _uiState.update { it.copy(signupPhone = draft?.takeIf { d -> d.e164 != null }) }
    }

    fun humanCheckFailed() {
        _uiState.update { it.copy(loading = false, error = AppError.InvalidInput("humanCheck").toUserMessage()) }
    }

    fun register(email: String, password: String, confirmPassword: String, humanCheck: String? = null) {
        if (!canRegister(email, password, confirmPassword)) return
        val trimmedEmail = email.trim()
        actionJob?.cancel()
        actionJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            when (val res = authRepository.register(trimmedEmail, password, humanCheck)) {
                is AppResult.Success -> _uiState.update { it.copy(loading = false) }
                is AppResult.Failure -> _uiState.update {
                    it.copy(loading = false, error = res.error.toUserMessage())
                }
            }
        }
    }

    fun signInWithPasskey(runCeremony: suspend (requestJson: String) -> PasskeyCeremonyResult) {
        if (_uiState.value.loading) return
        actionJob?.cancel()
        actionJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            val challenge = when (val started = authRepository.startPasskeySignIn()) {
                is AppResult.Success -> started.value
                is AppResult.Failure -> {
                    _uiState.update { it.copy(loading = false, error = started.error.toUserMessage()) }
                    return@launch
                }
            }
            when (val ceremony = runCeremony(challenge.optionsJson)) {
                PasskeyCeremonyResult.Cancelled -> _uiState.update { it.copy(loading = false) }
                is PasskeyCeremonyResult.Error -> _uiState.update { it.copy(loading = false, error = ceremony.message) }
                is PasskeyCeremonyResult.Success -> {
                    when (val res = authRepository.finishPasskeySignIn(challenge.challengeId, ceremony.credentialJson)) {
                        is AppResult.Success -> _uiState.update { it.copy(loading = false) }
                        is AppResult.Failure -> _uiState.update { it.copy(loading = false, error = res.error.toUserMessage()) }
                    }
                }
            }
        }
    }

    fun verifyEmail(email: String, code: String) {
        val clean = code.trim()
        if (clean.length < 6) {
            _uiState.update { it.copy(error = "Enter the 6-digit verification code.") }
            return
        }
        actionJob?.cancel()
        actionJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            when (val res = authRepository.verifyEmail(email, clean)) {
                is AppResult.Success -> _uiState.update { it.copy(loading = false) }
                is AppResult.Failure -> _uiState.update {
                    it.copy(loading = false, error = res.error.toUserMessage())
                }
            }
        }
    }

    fun verifyDeviceCode(email: String, code: String) {
        val clean = code.trim()
        if (clean.length < 6) {
            _uiState.update { it.copy(error = "Enter the 6-digit sign-in code.") }
            return
        }
        actionJob?.cancel()
        actionJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            when (val res = authRepository.verifyDeviceCode(email, clean)) {
                is AppResult.Success -> _uiState.update { it.copy(loading = false) }
                is AppResult.Failure -> _uiState.update { it.copy(loading = false, error = res.error.toUserMessage()) }
            }
        }
    }

    fun resendDeviceCode(email: String, onDone: (sent: Boolean) -> Unit = {}) {
        actionJob?.cancel()
        actionJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            var sent = false
            try {
                when (val res = authRepository.resendDeviceCode(email)) {
                    is AppResult.Success -> {
                        sent = true
                        _uiState.update { it.copy(loading = false, infoMessage = "We sent a new code to $email.") }
                    }
                    is AppResult.Failure -> _uiState.update { it.copy(loading = false, error = res.error.toUserMessage()) }
                }
            } finally {
                onDone(sent)
            }
        }
    }

    /** Back to Sign in from the new-phone code screen. */
    /** "Keep my account": reactivates at once after a fresh code sign-in, otherwise emails a code and asks for it. */
    fun keepAccount() {
        actionJob?.cancel()
        actionJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            when (val res = authRepository.keepAccount()) {
                is AppResult.Success -> _uiState.update { it.copy(loading = false) }
                // The session moves to the code screen; nothing went wrong.
                is AppResult.Failure -> if (res.error == AppError.CodeRequired) {
                    _uiState.update { it.copy(loading = false) }
                } else {
                    _uiState.update { it.copy(loading = false, error = res.error.toUserMessage()) }
                }
            }
        }
    }

    fun confirmKeepAccount(code: String) {
        val clean = code.trim()
        if (clean.length < 6) {
            _uiState.update { it.copy(error = "Enter the 6-digit code.") }
            return
        }
        actionJob?.cancel()
        actionJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            when (val res = authRepository.confirmKeepAccount(clean)) {
                is AppResult.Success -> _uiState.update { it.copy(loading = false) }
                is AppResult.Failure -> _uiState.update { it.copy(loading = false, error = res.error.toUserMessage()) }
            }
        }
    }

    fun resendKeepAccountCode(email: String, onDone: (sent: Boolean) -> Unit = {}) {
        actionJob?.cancel()
        actionJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            var sent = false
            try {
                when (val res = authRepository.resendKeepAccountCode()) {
                    is AppResult.Success -> {
                        sent = true
                        _uiState.update { it.copy(loading = false, infoMessage = "We sent a new code to $email.") }
                    }
                    is AppResult.Failure -> _uiState.update { it.copy(loading = false, error = res.error.toUserMessage()) }
                }
            } finally {
                onDone(sent)
            }
        }
    }

    fun cancelDeviceCode() {
        actionJob?.cancel()
        _uiState.update { it.copy(loading = false, error = null, infoMessage = null) }
        authRepository.cancelDeviceCode()
    }

    fun resendVerification(email: String, onDone: (sent: Boolean) -> Unit = {}) {
        actionJob?.cancel()
        actionJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            var sent = false
            try {
                when (val res = authRepository.resendVerification(email)) {
                    is AppResult.Success -> {
                        sent = true
                        _uiState.update {
                            it.copy(
                                loading = false,
                                infoMessage = "We sent a new code to $email.",
                            )
                        }
                    }
                    is AppResult.Failure -> _uiState.update {
                        it.copy(loading = false, error = res.error.toUserMessage())
                    }
                }
            } finally {
                onDone(sent)
            }
        }
    }

    fun sendPasswordReset(email: String) {
        val trimmedEmail = email.trim()
        if ("@" !in trimmedEmail || trimmedEmail.length < 3) {
            _uiState.update { it.copy(error = "Please enter a valid email address.") }
            return
        }
        actionJob?.cancel()
        actionJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            when (val res = authRepository.sendPasswordReset(trimmedEmail)) {
                is AppResult.Success -> _uiState.update {
                    it.copy(
                        loading = false,
                        resetCodeSentTo = trimmedEmail,
                        infoMessage = null,
                    )
                }
                is AppResult.Failure -> _uiState.update {
                    it.copy(loading = false, error = res.error.toUserMessage())
                }
            }
        }
    }

    fun resetPassword(email: String, code: String, newPassword: String) {
        if (!Regex("^\\d{6}$").matches(code.trim())) {
            _uiState.update { it.copy(error = "The code is 6 digits.") }
            return
        }
        PasswordRules.problem(newPassword, PasswordRules.personalWords(email))?.let { problem ->
            _uiState.update { it.copy(error = problem) }
            return
        }
        actionJob?.cancel()
        actionJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            when (val res = authRepository.resetPassword(email.trim(), code.trim(), newPassword)) {
                is AppResult.Success -> _uiState.update {
                    it.copy(
                        loading = false,
                        resetComplete = true,
                        infoMessage = "Password updated. Sign in with your new password.",
                    )
                }
                is AppResult.Failure -> _uiState.update {
                    it.copy(loading = false, error = res.error.toUserMessage())
                }
            }
        }
    }

    fun onAvatarPicked(uri: Uri) {
        _uiState.update { it.copy(pickedAvatarUri = uri, photoError = null, error = null) }
    }

    fun clearSetupFieldError(field: SetupField) {
        if (field in _uiState.value.setupFieldErrors) {
            _uiState.update { it.copy(setupFieldErrors = it.setupFieldErrors - field) }
        }
    }

    /** Debounced live check against the server's username_available RPC (matches Flutter's UsernameCheck). */
    fun onSetupUsernameChanged(raw: String) {
        clearSetupFieldError(SetupField.USERNAME)
        val clean = raw.trim().lowercase()
        latestUsernameInput = clean
        usernameCheckJob?.cancel()
        if (clean.length < 3) {
            _uiState.update {
                it.copy(
                    usernameAvailability = UsernameAvailability.NONE,
                    checkedUsername = clean,
                    usernameSuggestions = emptyList(),
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                usernameAvailability = UsernameAvailability.CHECKING,
                checkedUsername = clean,
                usernameSuggestions = emptyList(),
            )
        }
        usernameCheckJob = viewModelScope.launch {
            delay(400)
            val result = profileRepository.isUsernameAvailable(clean)
            if (latestUsernameInput != clean) return@launch
            when (result) {
                is AppResult.Success -> if (result.value) {
                    _uiState.update {
                        it.copy(
                            usernameAvailability = UsernameAvailability.AVAILABLE,
                            checkedUsername = clean,
                            usernameSuggestions = emptyList(),
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            usernameAvailability = UsernameAvailability.TAKEN,
                            checkedUsername = clean,
                            usernameSuggestions = emptyList(),
                        )
                    }
                    val suggestions = findAvailableSuggestions(clean)
                    if (latestUsernameInput == clean) {
                        _uiState.update { it.copy(usernameSuggestions = suggestions) }
                    }
                }
                is AppResult.Failure -> _uiState.update {
                    it.copy(
                        usernameAvailability = UsernameAvailability.NONE,
                        checkedUsername = clean,
                        usernameSuggestions = emptyList(),
                    )
                }
            }
        }
    }

    /** Picks a pre-verified suggestion chip and marks it immediately available. */
    fun selectUsernameSuggestion(suggestion: String) {
        val clean = suggestion.trim().lowercase()
        latestUsernameInput = clean
        usernameCheckJob?.cancel()
        _uiState.update {
            it.copy(
                usernameAvailability = UsernameAvailability.AVAILABLE,
                checkedUsername = clean,
                usernameSuggestions = emptyList(),
                setupFieldErrors = it.setupFieldErrors - SetupField.USERNAME,
            )
        }
    }

    private suspend fun findAvailableSuggestions(takenUsername: String): List<String> = coroutineScope {
        val candidates = UsernameSuggestions.candidates(takenUsername)
        val picked = mutableListOf<String>()
        for (batch in candidates.chunked(3)) {
            if (latestUsernameInput != takenUsername || picked.size >= 3) break
            val checked = batch.map { candidate ->
                async {
                    val ok = (profileRepository.isUsernameAvailable(candidate) as? AppResult.Success)?.value == true
                    if (ok) candidate else null
                }
            }.awaitAll().filterNotNull()
            for (c in checked) {
                if (picked.size < 3) picked += c
            }
        }
        picked
    }

    fun completeProfileSetup(username: String, displayName: String, bio: String, phone: PhoneDraft? = null) {
        val phoneNeeded = _uiState.value.phoneNeeded
        val cleanUser = username.trim().lowercase()
        val cleanName = displayName.trim()
        val cleanBio = bio.trim()
        // Validate in screen order (Name -> Username -> Bio), matching Flutter's setup_rules.dart.
        val firstProblem: Pair<SetupField, String>? = when {
            cleanName.isEmpty() ->
                SetupField.NAME to "Please enter your name or nickname."
            cleanName.length > 50 ->
                SetupField.NAME to "Name must be 50 characters or fewer."
            !Regex("^[a-z0-9_]{3,20}$").matches(cleanUser) ->
                SetupField.USERNAME to "Username must be 3–20 lowercase letters, numbers, or underscores."
            phoneNeeded && phone?.e164 == null ->
                SetupField.PHONE to if (phone?.number.isNullOrBlank()) "Please enter your phone number." else "Enter your full number with its country code."
            cleanBio.length > 160 ->
                SetupField.BIO to "Bio must be 160 characters or fewer."
            else -> null
        }
        if (firstProblem != null) {
            _uiState.update {
                it.copy(
                    error = null,
                    setupFieldErrors = mapOf(firstProblem),
                )
            }
            return
        }
        actionJob?.cancel()
        actionJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, photoError = null, setupFieldErrors = emptyMap()) }
            val photoUri = _uiState.value.pickedAvatarUri
            if (photoUri != null) {
                val photoRes = profileRepository.setPhoto(photoUri)
                if (photoRes is AppResult.Failure) {
                    _uiState.update {
                        it.copy(
                            loading = false,
                            photoError = "Couldn't use that photo. Try another one.",
                        )
                    }
                    return@launch
                }
            }
            val updateRes = profileRepository.update(cleanName, cleanBio)
            if (updateRes is AppResult.Failure) {
                applySetupError(updateRes.error, cleanUser)
                return@launch
            }
            val number = phone?.e164
            if (phoneNeeded && number != null) {
                val phoneRes = phones.save(number, phone.region)
                if (phoneRes is AppResult.Failure) {
                    _uiState.update {
                        it.copy(loading = false, setupFieldErrors = it.setupFieldErrors + (SetupField.PHONE to phoneRes.error.phoneMessage()))
                    }
                    return@launch
                }
            }
            when (val claimRes = profileRepository.claimUsername(cleanUser)) {
                is AppResult.Success -> _uiState.update {
                    it.copy(
                        loading = false,
                        pickedAvatarUri = null,
                        setupFieldErrors = emptyMap(),
                        photoError = null,
                        usernameSuggestions = emptyList(),
                    )
                }
                is AppResult.Failure -> {
                    applySetupError(claimRes.error, cleanUser)
                    if (claimRes.error == AppError.UsernameTaken) {
                        latestUsernameInput = cleanUser
                        val suggestions = findAvailableSuggestions(cleanUser)
                        if (latestUsernameInput == cleanUser) {
                            _uiState.update { it.copy(usernameSuggestions = suggestions) }
                        }
                    }
                }
            }
        }
    }

    private fun applySetupError(error: AppError, attemptedUsername: String = "") {
        val field: SetupField? = when (error) {
            AppError.UsernameTaken -> SetupField.USERNAME
            is AppError.InvalidInput -> when (error.field) {
                "username", "usernameCooldown" -> SetupField.USERNAME
                "displayName" -> SetupField.NAME
                "bio" -> SetupField.BIO
                else -> null
            }
            else -> null
        }
        val msg = when {
            error == AppError.UsernameTaken && attemptedUsername.isNotBlank() ->
                "The username $attemptedUsername is taken."
            error is AppError.InvalidInput && error.field == "displayName" ->
                "Please enter your name or nickname."
            else -> error.toUserMessage()
        }
        _uiState.update {
            if (field == null) it.copy(loading = false, error = msg)
            else it.copy(
                loading = false,
                error = null,
                usernameAvailability = if (error == AppError.UsernameTaken) UsernameAvailability.TAKEN else it.usernameAvailability,
                checkedUsername = if (error == AppError.UsernameTaken) attemptedUsername else it.checkedUsername,
                setupFieldErrors = it.setupFieldErrors + (field to msg),
            )
        }
    }

    fun signOut() {
        onSessionReset()
        viewModelScope.launch {
            authRepository.signOut()
        }
    }
}
