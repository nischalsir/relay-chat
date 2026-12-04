package com.talkora.ui.auth

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.PasswordRules
import com.talkora.core.contracts.ProfileRepository
import com.talkora.core.contracts.SessionState
import com.talkora.ui.components.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AuthUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val infoMessage: String? = null,
    val resetCodeSentTo: String? = null,
    val resetComplete: Boolean = false,
    val pickedAvatarUri: Uri? = null,
)

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val profileRepository: ProfileRepository,
) : ViewModel() {

    val session: StateFlow<SessionState> = authRepository.session

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    fun clearMessages() {
        _uiState.update { it.copy(error = null, infoMessage = null) }
    }

    fun resetPasswordFlowState() {
        _uiState.update { it.copy(error = null, infoMessage = null, resetCodeSentTo = null, resetComplete = false) }
    }

    fun signIn(email: String, password: String) {
        val trimmedEmail = email.trim()
        if (trimmedEmail.isBlank() || password.isBlank()) {
            _uiState.update { it.copy(error = "Enter your email and password.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            when (val res = authRepository.signIn(trimmedEmail, password)) {
                is AppResult.Success -> _uiState.update { it.copy(loading = false) }
                is AppResult.Failure -> _uiState.update {
                    it.copy(loading = false, error = res.error.toUserMessage())
                }
            }
        }
    }

    /** Whether the form can be sent; if not, says why. */
    fun canRegister(email: String, password: String, confirmPassword: String): Boolean {
        val problem = when {
            "@" !in email.trim() -> "Please enter a valid email address."
            !PasswordRules.isStrong(password, PasswordRules.personalWords(email)) ->
                PasswordRules.problem(password, PasswordRules.personalWords(email))
            password != confirmPassword -> "Passwords do not match."
            else -> null
        }
        if (problem != null) _uiState.update { it.copy(error = problem) }
        return problem == null
    }

    /** The sign-up check did not pass (or its page did not load). */
    fun humanCheckFailed() {
        _uiState.update { it.copy(loading = false, error = AppError.InvalidInput("humanCheck").toUserMessage()) }
    }

    fun register(email: String, password: String, confirmPassword: String, humanCheck: String? = null) {
        if (!canRegister(email, password, confirmPassword)) return
        val trimmedEmail = email.trim()
        viewModelScope.launch {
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
        viewModelScope.launch {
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
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            when (val res = authRepository.verifyEmail(email, clean)) {
                is AppResult.Success -> _uiState.update { it.copy(loading = false) }
                is AppResult.Failure -> _uiState.update {
                    it.copy(loading = false, error = res.error.toUserMessage())
                }
            }
        }
    }

    fun resendVerification(email: String, onSent: () -> Unit = {}) {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            when (val res = authRepository.resendVerification(email)) {
                is AppResult.Success -> {
                    _uiState.update {
                        it.copy(
                            loading = false,
                            infoMessage = "A new code has been sent to $email. Check your spam or junk folder if you don't see it.",
                        )
                    }
                    onSent()
                }
                is AppResult.Failure -> _uiState.update {
                    it.copy(loading = false, error = res.error.toUserMessage())
                }
            }
        }
    }

    fun sendPasswordReset(email: String) {
        val trimmedEmail = email.trim()
        if ("@" !in trimmedEmail) {
            _uiState.update { it.copy(error = "Please enter a valid email address.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            when (val res = authRepository.sendPasswordReset(trimmedEmail)) {
                is AppResult.Success -> _uiState.update {
                    it.copy(
                        loading = false,
                        resetCodeSentTo = trimmedEmail,
                        infoMessage = "If an account exists for $trimmedEmail, a reset code was sent. Check your spam or junk folder if you don't see it.",
                    )
                }
                is AppResult.Failure -> _uiState.update {
                    it.copy(loading = false, error = res.error.toUserMessage())
                }
            }
        }
    }

    fun resetPassword(email: String, code: String, newPassword: String) {
        if (code.trim().length < 6) {
            _uiState.update { it.copy(error = "Enter the 6-digit reset code.") }
            return
        }
        PasswordRules.problem(newPassword, PasswordRules.personalWords(email))?.let { problem ->
            _uiState.update { it.copy(error = problem) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, infoMessage = null) }
            when (val res = authRepository.resetPassword(email.trim(), code.trim(), newPassword)) {
                is AppResult.Success -> _uiState.update {
                    it.copy(
                        loading = false,
                        resetComplete = true,
                        infoMessage = "Password updated. You can sign in now.",
                    )
                }
                is AppResult.Failure -> _uiState.update {
                    it.copy(loading = false, error = res.error.toUserMessage())
                }
            }
        }
    }

    fun onAvatarPicked(uri: Uri) {
        _uiState.update { it.copy(pickedAvatarUri = uri, error = null) }
    }

    fun completeProfileSetup(username: String, displayName: String, bio: String) {
        val cleanUser = username.trim().lowercase()
        val cleanName = displayName.trim()
        val cleanBio = bio.trim()
        if (!Regex("^[a-z0-9_]{3,20}$").matches(cleanUser)) {
            _uiState.update {
                it.copy(error = "Username must be 3–20 lowercase letters, numbers, or underscores.")
            }
            return
        }
        if (cleanName.isBlank() || cleanName.length > 50) {
            _uiState.update { it.copy(error = "Enter a display name (1–50 characters).") }
            return
        }
        if (cleanBio.length > 160) {
            _uiState.update { it.copy(error = "Bio must be 160 characters or fewer.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            val photoUri = _uiState.value.pickedAvatarUri
            if (photoUri != null) {
                val photoRes = profileRepository.setPhoto(photoUri)
                if (photoRes is AppResult.Failure) {
                    _uiState.update { it.copy(loading = false, error = photoRes.error.toUserMessage()) }
                    return@launch
                }
            }
            val updateRes = profileRepository.update(cleanName, cleanBio)
            if (updateRes is AppResult.Failure) {
                _uiState.update { it.copy(loading = false, error = updateRes.error.toUserMessage()) }
                return@launch
            }
            when (val claimRes = profileRepository.claimUsername(cleanUser)) {
                is AppResult.Success -> _uiState.update { it.copy(loading = false, pickedAvatarUri = null) }
                is AppResult.Failure -> _uiState.update {
                    it.copy(loading = false, error = claimRes.error.toUserMessage())
                }
            }
        }
    }

    fun signOut() {
        _uiState.value = AuthUiState()
        viewModelScope.launch {
            authRepository.signOut()
        }
    }
}
