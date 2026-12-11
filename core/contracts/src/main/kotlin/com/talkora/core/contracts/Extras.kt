package com.talkora.core.contracts

import kotlinx.coroutines.flow.StateFlow
import java.time.Instant

data class NoteSong(
    val title: String,
    val artist: String,
    val artworkUrl: String? = null,
    val previewUrl: String,
    val startMs: Int = 0,
    val durationMs: Long = 0L,
    val clipDurationMs: Int = 15_000,
)

/** A KLIPY GIF on a note. */
data class NoteGif(val url: String, val width: Int, val height: Int)

data class StatusNote(
    val userId: UserId,
    val text: String,
    val expiresAt: Instant,
    val updatedAt: Instant,
    val audience: String = "friends",
    val song: NoteSong? = null,
    val gif: NoteGif? = null,
    /** Whether I like this version of the note. */
    val likedByMe: Boolean = false,
    val likeCount: Int = 0,
    /** Who likes it, newest first: filled in on my own note only. */
    val likers: List<UserId> = emptyList(),
) {
    val isCloseFriends: Boolean get() = audience == "close_friends"
}

data class ActiveDevice(
    val fid: String,
    val model: String,
    val appVersion: String,
    val notificationsEnabled: Boolean,
    val updatedAt: Instant,
)

data class ReferralStats(
    val invitedCount: Int = 0,
    val referredBy: String? = null,
    val canClaim: Boolean = false,
    val starsEarned: Long = 0L,
)

/** 24h status notes, close friends list, active device manager, verified profile accent, and referral stats. */
interface ExtrasRepository {
    val notes: StateFlow<Map<UserId, StatusNote>>
    val closeFriends: StateFlow<Set<UserId>>
    suspend fun refreshNotes(): AppResult<Unit>
    suspend fun setStatusNote(note: String?, closeFriendsOnly: Boolean = false, song: NoteSong? = null, gif: NoteGif? = null): AppResult<Unit>
    suspend fun refreshCloseFriends(): AppResult<Unit>
    suspend fun setCloseFriend(friendId: UserId, close: Boolean): AppResult<Unit>
    suspend fun getMyDevices(): AppResult<List<ActiveDevice>>
    suspend fun revokeDevice(fid: String): AppResult<Unit>
    suspend fun setProfileAccent(hex: String?): AppResult<Unit>
    suspend fun claimReferral(referrerUsername: String): AppResult<Unit>
    suspend fun getReferralStats(): AppResult<ReferralStats>
    /** Likes or unlikes a friend's note: just a heart, no message. */
    suspend fun setNoteLike(owner: UserId, liked: Boolean): AppResult<Unit> = AppResult.Success(Unit)
}
