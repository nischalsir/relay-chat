package com.talkora.core.contracts

import kotlinx.coroutines.flow.Flow

/** The code two people compare to be sure nobody is reading along: 60 digits, and the same as a QR code. */
data class SafetyNumber(val digits: String, val qr: String, val verified: Boolean)

/** What the chat says about the other person's code. */
data class SafetyState(
    /** It changed since this phone last saw it (a reinstall, a new phone, or a key the server swapped). */
    val changed: Boolean = false,
    val verified: Boolean = false,
)

interface SafetyNumbers {
    /** Null when the other person has no phone that encrypts yet. Also counts as seeing it (see [check]). */
    suspend fun number(user: UserId): AppResult<SafetyNumber?>

    fun state(user: UserId): Flow<SafetyState>

    /** Works the code out again and notes if it changed since last time. Quietly does nothing offline. */
    suspend fun check(user: UserId)

    suspend fun setVerified(user: UserId, verified: Boolean): AppResult<Unit>

    /** The change was seen; the chat stops mentioning it. */
    fun dismissChange(user: UserId)

    /** Whether a scanned code is this chat's code; null if what was scanned is not a safety code at all. */
    suspend fun matches(user: UserId, scanned: String): AppResult<Boolean?>

    companion object {
        /** 12 groups of 5 digits, as shown. */
        fun groups(digits: String): List<String> = digits.chunked(5)
    }
}
