package com.talkora.core.data.e2e

import android.content.Context
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.SafetyNumber
import com.talkora.core.contracts.SafetyNumbers
import com.talkora.core.contracts.SafetyState
import com.talkora.core.contracts.UserId
import com.talkora.core.data.attempt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * Safety numbers. Every code is verified automatically: the newest one this phone works out for a person is the one
 * it trusts, so a reinstall or a new phone never shows a "code changed" warning. Scanning still compares codes.
 */
internal class SafetyNumberService(
    context: Context,
    private val keys: suspend (me: String, other: String) -> Pair<List<ByteArray>, List<ByteArray>>?,
    private val signedIn: () -> String?,
    prefsName: String = "safety",
) : SafetyNumbers {
    private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val states = MutableStateFlow<Map<String, SafetyState>>(emptyMap())

    private fun key(kind: String, me: String, other: String) = "$kind:$me:$other"

    private fun stateKey(me: String, other: String) = "$me:$other"

    private fun stored(me: String, other: String): SafetyState {
        val seen = prefs.getString(key(SEEN, me, other), null)
        return SafetyState(
            changed = prefs.getBoolean(key(CHANGED, me, other), false),
            verified = seen != null && prefs.getString(key(VERIFIED, me, other), null) == seen,
        )
    }

    private fun publish(me: String, other: String) = states.update { it + (stateKey(me, other) to stored(me, other)) }

    override fun state(user: UserId): Flow<SafetyState> {
        signedIn()?.let { me ->
            val k = stateKey(me, user.value)
            if (k !in states.value) publish(me, user.value)
        }
        return states.map { map ->
            val me = signedIn() ?: return@map SafetyState()
            map[stateKey(me, user.value)] ?: SafetyState()
        }
    }

    /** Part of signing out: clears cached and persisted safety states so accounts never bleed into each other. */
    fun clear() {
        states.value = emptyMap()
        prefs.edit().clear().apply()
    }

    /** The current code, noted as seen. */
    private suspend fun current(me: String, other: String): String? {
        val (mine, theirs) = keys(me, other) ?: return null
        val number = withContext(Dispatchers.Default) { SafetyMath.number(me, mine, other, theirs) }
        val seen = prefs.getString(key(SEEN, me, other), null)
        if (seen != number || prefs.getString(key(VERIFIED, me, other), null) != number || prefs.getBoolean(key(CHANGED, me, other), false)) {
            prefs.edit()
                .putString(key(SEEN, me, other), number)
                .putString(key(VERIFIED, me, other), number)
                .putBoolean(key(CHANGED, me, other), false)
                .apply()
        }
        publish(me, other)
        return number
    }

    override suspend fun number(user: UserId): AppResult<SafetyNumber?> {
        val me = signedIn() ?: return AppResult.Failure(AppError.NotSignedIn)
        return attempt {
            current(me, user.value)?.let { SafetyNumber(it, SafetyMath.qr(it), stored(me, user.value).verified) }
        }
    }

    override suspend fun check(user: UserId) {
        val me = signedIn() ?: return
        try {
            current(me, user.value)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    override suspend fun setVerified(user: UserId, verified: Boolean): AppResult<Unit> {
        val me = signedIn() ?: return AppResult.Failure(AppError.NotSignedIn)
        return attempt {
            val number = current(me, user.value) ?: throw IllegalStateException("no code")
            prefs.edit().apply {
                if (verified) putString(key(VERIFIED, me, user.value), number).putBoolean(key(CHANGED, me, user.value), false)
                else remove(key(VERIFIED, me, user.value))
            }.apply()
            publish(me, user.value)
        }
    }

    override fun dismissChange(user: UserId) {
        val me = signedIn() ?: return
        prefs.edit().putBoolean(key(CHANGED, me, user.value), false).apply()
        publish(me, user.value)
    }

    override suspend fun matches(user: UserId, scanned: String): AppResult<Boolean?> {
        val me = signedIn() ?: return AppResult.Failure(AppError.NotSignedIn)
        val theirs = SafetyMath.fromQr(scanned) ?: return AppResult.Success(null)
        return attempt { current(me, user.value) == theirs }
    }

    private companion object {
        const val SEEN = "seen"
        const val CHANGED = "changed"
        const val VERIFIED = "verified"
    }
}
