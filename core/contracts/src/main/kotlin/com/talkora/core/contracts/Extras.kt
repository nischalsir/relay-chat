package com.talkora.core.contracts

import kotlinx.coroutines.flow.StateFlow
import java.time.Instant

data class StatusNote(
    val userId: UserId,
    val text: String,
    val expiresAt: Instant,
    val updatedAt: Instant,
)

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
)

/** 24h status notes, close friends list, active device manager, verified profile accent, and referral stats. */
interface ExtrasRepository {
    val notes: StateFlow<Map<UserId, StatusNote>>
    val closeFriends: StateFlow<Set<UserId>>
    suspend fun refreshNotes(): AppResult<Unit>
    suspend fun setStatusNote(note: String?): AppResult<Unit>
    suspend fun refreshCloseFriends(): AppResult<Unit>
    suspend fun setCloseFriend(friendId: UserId, close: Boolean): AppResult<Unit>
    suspend fun getMyDevices(): AppResult<List<ActiveDevice>>
    suspend fun revokeDevice(fid: String): AppResult<Unit>
    suspend fun setProfileAccent(hex: String?): AppResult<Unit>
    suspend fun claimReferral(referrerUsername: String): AppResult<Unit>
    suspend fun getReferralStats(): AppResult<ReferralStats>
}
