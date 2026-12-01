package com.talkora.ui.profile

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.ProfileRepository
import com.talkora.core.contracts.SettingsRepository
import com.talkora.core.contracts.UserId
import com.talkora.core.contracts.UserSettings
import com.talkora.ui.components.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ProfileUiState(
    val me: Profile? = null,
    val settings: UserSettings = UserSettings(
        messageNotifications = true,
        callNotifications = true,
        showPreview = true,
        shareLastSeen = true,
        shareReadReceipts = true,
    ),
    val blockedUsers: List<Profile> = emptyList(),
    val busy: Boolean = false,
    val error: String? = null,
    val message: String? = null,
)

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val profileRepository: ProfileRepository,
    private val settingsRepository: SettingsRepository,
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val busy = MutableStateFlow(false)
    private val error = MutableStateFlow<String?>(null)
    private val message = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ProfileUiState> = combine(
        profileRepository.observeMe(),
        settingsRepository.observe(),
        profileRepository.observeBlocked(),
        busy,
        error,
        message,
    ) { values ->
        val me = values[0] as Profile?
        val settings = values[1] as UserSettings
        @Suppress("UNCHECKED_CAST")
        val blocked = values[2] as List<Profile>
        val isBusy = values[3] as Boolean
        val err = values[4] as String?
        val msg = values[5] as String?
        ProfileUiState(
            me = me,
            settings = settings,
            blockedUsers = blocked,
            busy = isBusy,
            error = err,
            message = msg,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ProfileUiState(),
    )

    fun clearFeedback() {
        error.value = null
        message.value = null
    }

    fun updateProfile(displayName: String, bio: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            busy.value = true
            error.value = null
            when (val res = profileRepository.update(displayName.trim(), bio.trim())) {
                is AppResult.Success -> {
                    busy.value = false
                    message.value = "Profile updated."
                    onSuccess()
                }
                is AppResult.Failure -> {
                    busy.value = false
                    error.value = res.error.toUserMessage()
                }
            }
        }
    }

    fun setPhoto(uri: Uri) {
        viewModelScope.launch {
            busy.value = true
            error.value = null
            when (val res = profileRepository.setPhoto(uri)) {
                is AppResult.Success -> {
                    busy.value = false
                    message.value = "Profile photo updated."
                }
                is AppResult.Failure -> {
                    busy.value = false
                    error.value = res.error.toUserMessage()
                }
            }
        }
    }

    fun removePhoto() {
        viewModelScope.launch {
            busy.value = true
            error.value = null
            when (val res = profileRepository.removePhoto()) {
                is AppResult.Success -> {
                    busy.value = false
                    message.value = "Profile photo removed."
                }
                is AppResult.Failure -> {
                    busy.value = false
                    error.value = res.error.toUserMessage()
                }
            }
        }
    }

    fun updateSettings(transform: (UserSettings) -> UserSettings) {
        val next = transform(uiState.value.settings)
        viewModelScope.launch {
            when (val res = settingsRepository.update(next)) {
                is AppResult.Success -> Unit
                is AppResult.Failure -> error.value = res.error.toUserMessage()
            }
        }
    }

    fun unblock(userId: UserId) {
        viewModelScope.launch {
            when (val res = profileRepository.unblock(userId)) {
                is AppResult.Success -> message.value = "User unblocked."
                is AppResult.Failure -> error.value = res.error.toUserMessage()
            }
        }
    }

    fun changePassword(currentPassword: String, newPassword: String, onSuccess: () -> Unit) {
        if (newPassword.length < 10) {
            error.value = "New password must be at least 10 characters."
            return
        }
        viewModelScope.launch {
            busy.value = true
            error.value = null
            val reauth = authRepository.reauthenticate(currentPassword)
            if (reauth is AppResult.Failure) {
                busy.value = false
                error.value = reauth.error.toUserMessage()
                return@launch
            }
            when (val res = authRepository.changePassword(newPassword)) {
                is AppResult.Success -> {
                    busy.value = false
                    message.value = "Password changed."
                    onSuccess()
                }
                is AppResult.Failure -> {
                    busy.value = false
                    error.value = res.error.toUserMessage()
                }
            }
        }
    }

    fun signOut() {
        viewModelScope.launch {
            busy.value = true
            val res = authRepository.signOut()
            busy.value = false
            if (res is AppResult.Failure) error.value = res.error.toUserMessage()
        }
    }

    fun signOutEverywhere() {
        viewModelScope.launch {
            busy.value = true
            val res = authRepository.signOutEverywhere()
            busy.value = false
            if (res is AppResult.Failure) error.value = res.error.toUserMessage()
        }
    }

    fun deleteAccount(currentPassword: String) {
        viewModelScope.launch {
            busy.value = true
            error.value = null
            val reauth = authRepository.reauthenticate(currentPassword)
            if (reauth is AppResult.Failure) {
                busy.value = false
                error.value = reauth.error.toUserMessage()
                return@launch
            }
            val res = authRepository.deleteAccount()
            busy.value = false
            if (res is AppResult.Failure) error.value = res.error.toUserMessage()
        }
    }
}
