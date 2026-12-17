package com.talkora.core.data

import com.talkora.core.contracts.SessionState
import com.talkora.core.contracts.UserId
import java.time.Instant

/** A deleted account waiting out its 15 days, as the server reported it for the signed-in user. */
internal data class Deactivation(val email: String, val purgeAt: Instant, val codeSentTo: String?)

/**
 * Which screen the app shows. A code being waited for comes first; then a deactivated account, whatever its
 * profile; then today's routing.
 */
internal fun sessionFor(
    state: AccountState,
    unverified: String?,
    deviceCode: String?,
    deactivated: Deactivation?,
): SessionState {
    val waiting: SessionState? = deviceCode?.let { SessionState.NeedsDeviceCode(it) }
        ?: unverified?.let { SessionState.NeedsEmailVerification(it) }
    return when (state) {
        AccountState.Loading -> waiting ?: SessionState.Loading
        AccountState.SignedOut -> waiting ?: SessionState.SignedOut
        is AccountState.SignedIn -> when {
            deactivated != null -> waiting as? SessionState.NeedsDeviceCode
                ?: SessionState.Deactivated(deactivated.email, deactivated.purgeAt, deactivated.codeSentTo)
            state.profile == null -> waiting ?: SessionState.Loading
            state.profile.username == null -> SessionState.NeedsProfile(UserId(state.userId))
            else -> SessionState.Ready(UserId(state.userId))
        }
    }
}
