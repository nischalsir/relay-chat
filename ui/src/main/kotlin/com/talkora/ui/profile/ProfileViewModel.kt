package com.talkora.ui.profile

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.ActiveDevice
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.ExtrasRepository
import com.talkora.core.contracts.PasskeyInfo
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.ProfileRepository
import com.talkora.core.contracts.ReferralStats
import com.talkora.core.contracts.SettingsRepository
import com.talkora.core.contracts.SocialLink
import com.talkora.core.contracts.StatusNote
import com.talkora.core.contracts.UserId
import com.talkora.core.contracts.UserSettings
import com.talkora.ui.auth.PasskeyCeremonyResult
import com.talkora.ui.components.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ProfileUiState(
    val me: Profile? = null,
    val email: String? = null,
    val settings: UserSettings = UserSettings(
        messageNotifications = true,
        callNotifications = true,
        showPreview = true,
        shareLastSeen = true,
        shareReadReceipts = true,
    ),
    val blockedUsers: List<Profile> = emptyList(),
    val passkeys: List<PasskeyInfo> = emptyList(),
    val devices: List<ActiveDevice> = emptyList(),
    val referrals: ReferralStats = ReferralStats(),
    val busy: Boolean = false,
    val passwordCodeSent: Boolean = false,
    val error: String? = null,
    val message: String? = null,
)

private object NoopExtrasRepository : ExtrasRepository {
    override val notes: StateFlow<Map<UserId, StatusNote>> = MutableStateFlow(emptyMap())
    override val closeFriends: StateFlow<Set<UserId>> = MutableStateFlow(emptySet())
    override suspend fun refreshNotes(): AppResult<Unit> = AppResult.Success(Unit)
    override suspend fun setStatusNote(note: String?, closeFriendsOnly: Boolean, song: com.talkora.core.contracts.NoteSong?, gif: com.talkora.core.contracts.NoteGif?): AppResult<Unit> = AppResult.Success(Unit)
    override suspend fun refreshCloseFriends(): AppResult<Unit> = AppResult.Success(Unit)
    override suspend fun setCloseFriend(friendId: UserId, close: Boolean): AppResult<Unit> = AppResult.Success(Unit)
    override suspend fun getMyDevices(): AppResult<List<ActiveDevice>> = AppResult.Success(emptyList())
    override suspend fun revokeDevice(fid: String): AppResult<Unit> = AppResult.Success(Unit)
    override suspend fun setProfileAccent(hex: String?): AppResult<Unit> = AppResult.Success(Unit)
    override suspend fun claimReferral(referrerUsername: String): AppResult<Unit> = AppResult.Success(Unit)
    override suspend fun getReferralStats(): AppResult<ReferralStats> = AppResult.Success(ReferralStats())
}

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val profileRepository: ProfileRepository,
    private val settingsRepository: SettingsRepository,
    private val authRepository: AuthRepository,
    private val extrasRepository: ExtrasRepository,
) : ViewModel() {
    /** Secondary constructor for unit tests that don't exercise extras. */
    constructor(
        profileRepository: ProfileRepository,
        settingsRepository: SettingsRepository,
        authRepository: AuthRepository,
    ) : this(profileRepository, settingsRepository, authRepository, NoopExtrasRepository)

    private val busy = MutableStateFlow(false)
    private var claimingPending = false
    private val passwordCodeSent = MutableStateFlow(false)
    private val passkeys = MutableStateFlow<List<PasskeyInfo>>(emptyList())
    private val devices = MutableStateFlow<List<ActiveDevice>>(emptyList())
    private val referrals = MutableStateFlow(ReferralStats())
    private val error = MutableStateFlow<String?>(null)
    private val message = MutableStateFlow<String?>(null)

    private val extrasState = combine(passkeys, devices, referrals) { p, d, r -> Triple(p, d, r) }

    val uiState: StateFlow<ProfileUiState> = combine(
        profileRepository.observeMe(),
        authRepository.email,
        settingsRepository.observe(),
        profileRepository.observeBlocked(),
        extrasState,
        busy,
        passwordCodeSent,
        error,
        message,
    ) { values ->
        val me = values[0] as Profile?
        val email = values[1] as String?
        val settings = values[2] as UserSettings
        @Suppress("UNCHECKED_CAST")
        val blocked = values[3] as List<Profile>
        @Suppress("UNCHECKED_CAST")
        val extras = values[4] as Triple<List<PasskeyInfo>, List<ActiveDevice>, ReferralStats>
        val isBusy = values[5] as Boolean
        val codeSent = values[6] as Boolean
        val err = values[7] as String?
        val msg = values[8] as String?
        ProfileUiState(
            me = me,
            email = email,
            settings = settings,
            blockedUsers = blocked,
            passkeys = extras.first,
            devices = extras.second,
            referrals = extras.third,
            busy = isBusy,
            passwordCodeSent = codeSent,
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

    fun updateProfile(
        displayName: String,
        bio: String,
        username: String? = null,
        links: List<SocialLink>? = null,
        onSuccess: () -> Unit = {},
    ) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            error.value = null
            val current = uiState.value.me
            // Checked before anything is saved, so a refused list never leaves half a profile behind.
            if (links != null && links != current?.socialLinks.orEmpty() && !SocialLinkRules.allowed(links)) {
                busy.value = false
                error.value = "You can add up to ${SocialLinkRules.MAX} social links, each platform once."
                return@launch
            }
            val wantedUsername = username?.trim()?.removePrefix("@")?.lowercase()
            val usernameChanged = current != null && wantedUsername != null && wantedUsername != current.username
            if (usernameChanged) {
                if (!Regex("^[a-z0-9_]{3,20}$").matches(wantedUsername)) {
                    busy.value = false
                    error.value = "Username must be 3–20 lowercase letters, numbers, or underscores."
                    return@launch
                }
                when (val uRes = profileRepository.claimUsername(wantedUsername)) {
                    is AppResult.Success -> Unit
                    is AppResult.Failure -> {
                        busy.value = false
                        error.value = uRes.error.toUserMessage()
                        return@launch
                    }
                }
            }
            val cleanName = displayName.trim()
            val cleanBio = bio.trim()
            val profileChanged = !usernameChanged || cleanName != current?.displayName || cleanBio != current.bio
            if (profileChanged) {
                when (val res = profileRepository.update(cleanName, cleanBio)) {
                    is AppResult.Success -> Unit
                    is AppResult.Failure -> {
                        busy.value = false
                        error.value = res.error.toUserMessage()
                        return@launch
                    }
                }
            }
            if (links != null && links != current?.socialLinks.orEmpty()) {
                when (val res = profileRepository.setSocialLinks(links)) {
                    is AppResult.Success -> Unit
                    is AppResult.Failure -> {
                        busy.value = false
                        error.value = "Your links couldn't be saved. " + res.error.toUserMessage()
                        return@launch
                    }
                }
            }
            busy.value = false
            message.value = if (usernameChanged) "Profile and username updated." else "Profile updated."
            onSuccess()
        }
    }

    fun setPhoto(uri: Uri) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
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
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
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

    fun setCoverPhoto(uri: Uri) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            error.value = null
            when (val res = profileRepository.setCoverPhoto(uri)) {
                is AppResult.Success -> {
                    busy.value = false
                    message.value = "Cover photo updated."
                }
                is AppResult.Failure -> {
                    busy.value = false
                    error.value = res.error.toUserMessage()
                }
            }
        }
    }

    fun setProfileSong(song: com.talkora.core.contracts.NoteSong?) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            error.value = null
            when (val res = profileRepository.setProfileSong(song)) {
                is AppResult.Success -> message.value = if (song == null) "Profile song removed." else "Profile song saved."
                is AppResult.Failure -> error.value = res.error.toUserMessage()
            }
            busy.value = false
        }
    }

    fun setNameStyle(style: String?) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            error.value = null
            when (val res = profileRepository.setNameStyle(style)) {
                is AppResult.Success -> message.value = if (style == null) "Your name is plain again." else "Name style saved."
                is AppResult.Failure -> error.value = res.error.toUserMessage()
            }
            busy.value = false
        }
    }

    fun removeCoverPhoto() {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            error.value = null
            when (val res = profileRepository.removeCoverPhoto()) {
                is AppResult.Success -> {
                    busy.value = false
                    message.value = "Cover photo removed."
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

    fun requestPasswordChangeCode(
        currentPassword: String,
        newPassword: String,
        confirmPassword: String,
        onSent: () -> Unit = {},
    ) {
        if (busy.value) return
        if (currentPassword.isBlank()) {
            error.value = "Enter your current password."
            return
        }
        passwordProblem(newPassword)?.let { problem ->
            error.value = problem
            return
        }
        if (newPassword != confirmPassword) {
            error.value = "New passwords do not match."
            return
        }
        if (newPassword == currentPassword) {
            error.value = "Choose a new password different from your current one."
            return
        }
        busy.value = true
        viewModelScope.launch {
            error.value = null
            message.value = null
            val reauth = authRepository.reauthenticate(currentPassword)
            if (reauth is AppResult.Failure) {
                busy.value = false
                error.value = reauth.error.toUserMessage()
                return@launch
            }
            when (val sent = authRepository.requestPasswordChangeCode()) {
                is AppResult.Success -> {
                    busy.value = false
                    passwordCodeSent.value = true
                    message.value = "A 6-digit verification code was sent to your email. Check your spam or junk folder if you don't see it."
                    onSent()
                }
                is AppResult.Failure -> {
                    busy.value = false
                    error.value = sent.error.toUserMessage()
                }
            }
        }
    }

    fun resendPasswordChangeCode(onSent: () -> Unit = {}) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            error.value = null
            when (val sent = authRepository.requestPasswordChangeCode()) {
                is AppResult.Success -> {
                    busy.value = false
                    message.value = "A new 6-digit code was sent to your email. Check your spam or junk folder if you don't see it."
                    onSent()
                }
                is AppResult.Failure -> {
                    busy.value = false
                    error.value = sent.error.toUserMessage()
                }
            }
        }
    }

    fun confirmPasswordChange(newPassword: String, code: String, onSuccess: () -> Unit) {
        if (busy.value) return
        val clean = code.trim()
        if (clean.length < 6) {
            error.value = "Enter the 6-digit verification code."
            return
        }
        passwordProblem(newPassword)?.let { problem ->
            error.value = problem
            return
        }
        busy.value = true
        viewModelScope.launch {
            error.value = null
            when (val res = authRepository.changePassword(newPassword, clean)) {
                is AppResult.Success -> {
                    busy.value = false
                    passwordCodeSent.value = false
                    message.value = "Password changed. Other devices were signed out."
                    onSuccess()
                }
                is AppResult.Failure -> {
                    busy.value = false
                    error.value = res.error.toUserMessage()
                }
            }
        }
    }

    fun cancelPasswordChange() {
        passwordCodeSent.value = false
        clearFeedback()
    }

    /** Words from my own name, username and email that a new password must not contain. */
    fun passwordPersonalWords(): List<String> = uiState.value.let { s ->
        com.talkora.core.contracts.PasswordRules.personalWords(s.me?.displayName, s.me?.username, s.email)
    }

    private fun passwordProblem(password: String): String? =
        com.talkora.core.contracts.PasswordRules.problem(password, passwordPersonalWords())

    fun changePassword(currentPassword: String, newPassword: String, onSuccess: () -> Unit) {
        if (busy.value) return
        passwordProblem(newPassword)?.let { problem ->
            error.value = problem
            return
        }
        busy.value = true
        viewModelScope.launch {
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

    fun loadPasskeys() {
        viewModelScope.launch {
            when (val res = authRepository.listPasskeys()) {
                is AppResult.Success -> passkeys.value = res.value
                is AppResult.Failure -> Unit // Silently ignore if passkeys aren't enabled yet on server.
            }
        }
    }

    fun loadDevices() {
        viewModelScope.launch {
            when (val res = extrasRepository.getMyDevices()) {
                is AppResult.Success -> devices.value = res.value
                is AppResult.Failure -> Unit
            }
        }
    }

    fun revokeDevice(fid: String) {
        if (busy.value) return
        viewModelScope.launch {
            busy.value = true
            error.value = null
            when (val res = extrasRepository.revokeDevice(fid)) {
                is AppResult.Success -> {
                    devices.update { list -> list.filterNot { it.fid == fid } }
                    busy.value = false
                    message.value = "Device removed."
                }
                is AppResult.Failure -> {
                    busy.value = false
                    error.value = res.error.toUserMessage()
                }
            }
        }
    }

    fun setProfileAccent(hex: String?) {
        if (busy.value) return
        viewModelScope.launch {
            busy.value = true
            error.value = null
            when (val res = extrasRepository.setProfileAccent(hex)) {
                is AppResult.Success -> {
                    busy.value = false
                    message.value = if (hex == null) "Profile accent reset." else "Profile accent updated."
                }
                is AppResult.Failure -> {
                    busy.value = false
                    error.value = if (res.error == com.talkora.core.contracts.AppError.PermissionDenied) {
                        "Custom profile accents are a Verified perk. Get verified in the Relay chat to unlock them."
                    } else {
                        res.error.toUserMessage()
                    }
                }
            }
        }
    }

    fun loadReferrals() {
        viewModelScope.launch {
            when (val res = extrasRepository.getReferralStats()) {
                is AppResult.Success -> referrals.value = res.value
                is AppResult.Failure -> Unit
            }
        }
    }

    fun claimReferral(
        referrerUsername: String,
        onResult: ((ok: Boolean, text: String) -> Unit)? = null,
    ) {
        if (busy.value) return
        val clean = Invite.parseReferrer(referrerUsername)
        if (clean == null) {
            val msg = "Enter a valid Relay username (3–20 letters, numbers or _) or paste their invite link."
            if (onResult == null) error.value = msg else onResult.invoke(false, msg)
            return
        }
        val self = uiState.value.me?.username
        if (self != null && clean.equals(self, ignoreCase = true)) {
            val msg = "You can't enter your own username."
            if (onResult == null) error.value = msg else onResult.invoke(false, msg)
            return
        }
        busy.value = true
        viewModelScope.launch {
            if (onResult == null) error.value = null
            when (val res = extrasRepository.claimReferral(clean)) {
                is AppResult.Success -> {
                    busy.value = false
                    val msg = "Invite linked to @$clean! You and @$clean both got 3 days of Relay Verified."
                    if (onResult == null) message.value = msg
                    loadReferrals()
                    onResult?.invoke(true, msg)
                }
                is AppResult.Failure -> {
                    busy.value = false
                    val msg = when (res.error) {
                        AppError.NotFound -> "Nobody is called @$clean on Relay."
                        AppError.PermissionDenied -> "You can't link that username as your inviter."
                        else -> res.error.toUserMessage()
                    }
                    if (onResult == null) error.value = msg
                    onResult?.invoke(false, msg)
                }
            }
        }
    }

    /** Automatically claims a ?ref= invite link captured before/during sign-in. */
    fun claimPendingReferral(
        referrerUsername: String,
        onDone: (claimed: Boolean, shouldClear: Boolean, cleanRef: String) -> Unit,
    ) {
        if (claimingPending) return
        val clean = Invite.parseReferrer(referrerUsername) ?: run {
            onDone(false, true, "")
            return
        }
        claimingPending = true
        viewModelScope.launch {
            try {
                val self = uiState.value.me?.username ?: profileRepository.observeMe().firstOrNull()?.username
                if (self != null && clean.equals(self, ignoreCase = true)) {
                    onDone(false, true, clean)
                    return@launch
                }
                when (val res = extrasRepository.claimReferral(clean)) {
                    is AppResult.Success -> {
                        loadReferrals()
                        onDone(true, true, clean)
                    }
                    is AppResult.Failure -> {
                        // Retry later on offline / transient unknown / not-signed-in / daily cap; clear on permanent errors.
                        val retryable = res.error == AppError.Offline ||
                            res.error == AppError.NotSignedIn ||
                            res.error == AppError.Unknown ||
                            res.error is AppError.RateLimited
                        onDone(false, !retryable, clean)
                    }
                }
            } finally {
                claimingPending = false
            }
        }
    }

    fun addPasskey(runCeremony: suspend (requestJson: String) -> PasskeyCeremonyResult) {
        if (busy.value) return
        viewModelScope.launch {
            busy.value = true
            error.value = null
            message.value = null
            val challenge = when (val started = authRepository.startPasskeyRegistration()) {
                is AppResult.Success -> started.value
                is AppResult.Failure -> {
                    busy.value = false
                    error.value = started.error.toUserMessage()
                    return@launch
                }
            }
            when (val ceremony = runCeremony(challenge.optionsJson)) {
                PasskeyCeremonyResult.Cancelled -> busy.value = false
                is PasskeyCeremonyResult.Error -> {
                    busy.value = false
                    error.value = ceremony.message
                }
                is PasskeyCeremonyResult.Success -> {
                    when (val done = authRepository.finishPasskeyRegistration(challenge.challengeId, ceremony.credentialJson)) {
                        is AppResult.Success -> {
                            passkeys.update { it + done.value }
                            busy.value = false
                            message.value = "Passkey added. You can use it to sign in when logged out."
                        }
                        is AppResult.Failure -> {
                            busy.value = false
                            error.value = done.error.toUserMessage()
                        }
                    }
                }
            }
        }
    }

    fun deletePasskey(id: String) {
        if (busy.value) return
        viewModelScope.launch {
            busy.value = true
            error.value = null
            when (val res = authRepository.deletePasskey(id)) {
                is AppResult.Success -> {
                    passkeys.update { list -> list.filterNot { it.id == id } }
                    busy.value = false
                    message.value = "Passkey removed."
                }
                is AppResult.Failure -> {
                    busy.value = false
                    error.value = res.error.toUserMessage()
                }
            }
        }
    }

    fun signOut() {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            val res = authRepository.signOut()
            busy.value = false
            if (res is AppResult.Failure) error.value = res.error.toUserMessage()
        }
    }

    fun signOutEverywhere() {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            val res = authRepository.signOutEverywhere()
            busy.value = false
            if (res is AppResult.Failure) error.value = res.error.toUserMessage()
        }
    }

    fun deleteAccount(currentPassword: String) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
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
