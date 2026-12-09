package com.talkora.core.testing

import com.talkora.core.contracts.ActiveDevice
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ExtrasRepository
import com.talkora.core.contracts.ReferralStats
import com.talkora.core.contracts.StatusNote
import com.talkora.core.contracts.UserId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.time.temporal.ChronoUnit

class InMemoryExtrasRepository(private val b: InMemoryBackend) : ExtrasRepository {
    private val _notes = MutableStateFlow<Map<UserId, StatusNote>>(emptyMap())
    override val notes: StateFlow<Map<UserId, StatusNote>> = _notes

    private val _closeFriends = MutableStateFlow<Set<UserId>>(emptySet())
    override val closeFriends: StateFlow<Set<UserId>> = _closeFriends

    private val devices = MutableStateFlow(
        listOf(
            ActiveDevice("dev-1", "Pixel 9", "0.19.1", true, Instant.now()),
        ),
    )
    private var referredBy: String? = null
    private var invitedCount = 2

    override suspend fun refreshNotes(): AppResult<Unit> = ok

    override suspend fun setStatusNote(note: String?, closeFriendsOnly: Boolean, song: com.talkora.core.contracts.NoteSong?, gif: com.talkora.core.contracts.NoteGif?): AppResult<Unit> {
        val clean = note?.trim().orEmpty()
        if (clean.length > 60) return fail(AppError.InvalidInput("text"))
        if (clean.isEmpty() && song == null && gif == null) {
            _notes.update { it - b.me.id }
        } else {
            val now = Instant.now()
            val audience = if (closeFriendsOnly) "close_friends" else "friends"
            val shown = clean.ifEmpty { song?.let { "🎵 ${it.title}".take(60) } ?: "GIF" }
            _notes.update { it + (b.me.id to StatusNote(b.me.id, shown, now.plus(24, ChronoUnit.HOURS), now, audience, song, gif)) }
        }
        return ok
    }

    override suspend fun refreshCloseFriends(): AppResult<Unit> = ok

    override suspend fun setCloseFriend(friendId: UserId, close: Boolean): AppResult<Unit> {
        _closeFriends.update { if (close) it + friendId else it - friendId }
        return ok
    }

    override suspend fun getMyDevices(): AppResult<List<ActiveDevice>> = AppResult.Success(devices.value)

    override suspend fun revokeDevice(fid: String): AppResult<Unit> {
        devices.update { list -> list.filterNot { it.fid == fid } }
        return ok
    }

    override suspend fun setProfileAccent(hex: String?): AppResult<Unit> {
        b.myProfile.update { it.copy(accentColor = hex) }
        return ok
    }

    override suspend fun claimReferral(referrerUsername: String): AppResult<Unit> {
        val clean = referrerUsername.trim().removePrefix("@").lowercase()
        if (clean.isBlank() || clean == b.me.username) return fail(AppError.PermissionDenied)
        if (referredBy == null) referredBy = clean
        return ok
    }

    override suspend fun getReferralStats(): AppResult<ReferralStats> =
        AppResult.Success(ReferralStats(invitedCount = invitedCount, referredBy = referredBy))
}
