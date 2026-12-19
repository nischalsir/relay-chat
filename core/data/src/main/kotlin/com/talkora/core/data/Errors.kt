package com.talkora.core.data

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import io.github.jan.supabase.auth.exception.AuthErrorCode
import io.github.jan.supabase.auth.exception.AuthRestException
import io.github.jan.supabase.auth.exception.AuthWeakPasswordException
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.exceptions.UnauthorizedRestException
import kotlinx.coroutines.CancellationException
import java.io.IOException

internal val done: AppResult<Unit> = AppResult.Success(Unit)

internal fun fail(error: AppError): AppResult<Nothing> = AppResult.Failure(error)

/** Runs [block] and turns every failure into a value. */
suspend fun <T> attempt(block: suspend () -> T): AppResult<T> = try {
    AppResult.Success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    fail(e.toAppError())
}

internal fun Throwable.toAppError(): AppError = when (this) {
    is ServerCodeException -> serverCode(code)
    is EncodeFailed -> error
    is AuthWeakPasswordException -> AppError.WeakPassword
    // The sign-up check (signup-check function) refused or could not ask Cloudflare.
    is AuthRestException if listOfNotNull(message, error, description).any { "human_check" in it } -> AppError.InvalidInput("humanCheck")
    is AuthRestException -> when (errorCode) {
        AuthErrorCode.InvalidCredentials -> AppError.InvalidCredentials
        AuthErrorCode.EmailNotConfirmed -> AppError.EmailNotVerified
        AuthErrorCode.OtpExpired, AuthErrorCode.OtpDisabled,
        AuthErrorCode.ReauthenticationNotValid, AuthErrorCode.ReauthNonceMissing,
        -> AppError.InvalidCode
        AuthErrorCode.WeakPassword -> AppError.WeakPassword
        AuthErrorCode.SamePassword -> AppError.InvalidInput("password")
        AuthErrorCode.UserAlreadyExists, AuthErrorCode.EmailExists -> AppError.EmailInUse
        AuthErrorCode.ValidationFailed -> AppError.InvalidInput("email")
        AuthErrorCode.OverRequestRateLimit, AuthErrorCode.OverEmailSendRateLimit -> AppError.RateLimited(null)
        AuthErrorCode.ReauthenticationNeeded -> AppError.RequiresRecentLogin
        AuthErrorCode.SessionNotFound, AuthErrorCode.SessionExpired, AuthErrorCode.BadJwt,
        AuthErrorCode.NoAuthorization, AuthErrorCode.RefreshTokenNotFound, AuthErrorCode.UserNotFound,
        -> AppError.NotSignedIn
        else -> serverCode(error)
    }
    // A proxy or gateway that timed out or could not reach the server: the network, not a refusal.
    is RestException if gatewayStatus(statusCode) -> AppError.Offline
    is RestException -> serverCode(bodyCode(error) ?: error)
        .let { if (it == AppError.Unknown && this is UnauthorizedRestException) AppError.NotSignedIn else it }
    is IOException -> AppError.Offline
    else -> AppError.Unknown
}

/** HTTP statuses a proxy or gateway sends when the request never got a real answer. */
internal fun gatewayStatus(code: Int): Boolean = code == 408 || code in 502..504 || code in 520..530

private val functionError = Regex("^\\s*\\{\\s*\"error\"\\s*:\\s*\"([a-z_]+)\"\\s*\\}\\s*$") // Android needs the brace escaped.

/** Edge Function failures arrive as the whole body: {"error":"code"}. */
private fun bodyCode(body: String): String? = functionError.find(body)?.groupValues?.get(1)

/** Codes raised by our database and Edge Functions. */
internal fun serverCode(code: String): AppError = when (code) {
    "not_signed_in" -> AppError.NotSignedIn
    "email_not_verified" -> AppError.EmailNotVerified
    "rate_limited" -> AppError.RateLimited(null)
    "requires_recent_login" -> AppError.RequiresRecentLogin
    "account_deactivated" -> AppError.AccountDeactivated
    "requires_code" -> AppError.CodeRequired
    "username_taken" -> AppError.UsernameTaken
    "not_found", "call_over", "already_opened" -> AppError.NotFound
    "blocked" -> AppError.Blocked
    "not_accepted" -> AppError.NotAccepted
    "not_friends" -> AppError.NotFriends
    "invalid_nickname" -> AppError.InvalidInput("nickname")
    "not_allowed", "invalid_message", "invalid_media", "invalid_call", "in_call" -> AppError.PermissionDenied
    "invalid_text" -> AppError.InvalidInput("text")
    "invalid_reply" -> AppError.InvalidInput("replyTo")
    "invalid_emoji" -> AppError.InvalidInput("emoji")
    "invalid_username" -> AppError.InvalidInput("username")
    "username_cooldown" -> AppError.InvalidInput("usernameCooldown")
    "invalid_display_name" -> AppError.InvalidInput("displayName")
    "invalid_bio" -> AppError.InvalidInput("bio")
    "password_personal" -> AppError.InvalidInput("passwordPersonal")
    "invalid_prefix" -> AppError.InvalidInput("usernamePrefix")
    "invalid_reason" -> AppError.InvalidInput("reason")
    "needs_update" -> AppError.InvalidInput("needsUpdate")
    "not_admin" -> AppError.InvalidInput("notAdmin")
    "no_section" -> AppError.InvalidInput("noSection")
    "not_member" -> AppError.InvalidInput("notMember")
    "group_full" -> AppError.InvalidInput("groupFull")
    "invalid_name" -> AppError.InvalidInput("groupName")
    "invalid_members" -> AppError.InvalidInput("members")
    "encrypted_only" -> AppError.PermissionDenied
    "invalid_user", "invalid_path", "invalid_settings" -> AppError.PermissionDenied
    // Passkeys (Supabase Auth WebAuthn).
    "passkey_disabled", "too_many_passkeys", "webauthn_credential_exists", "webauthn_credential_not_found",
    "webauthn_challenge_not_found", "webauthn_challenge_expired", "webauthn_verification_failed",
    // Relay.
    "relay_stays", "relay_no_calls", "relay_no_timer", "relay_text_only", "not_open", "duplicate_receipt",
    "duplicate_transaction", "invalid_file", "invalid_transaction", "invalid_amount", "already_decided", "reason_needed",
    "no_receipt", "invalid_fee", "invalid_faq", "name_taken", "last_owner", "invalid_role", "invalid_audience",
    "invalid_time", "invalid_status", "invalid_mode", "invalid_decision", "too_many",
    "already_verified", "trial_already_used", "trial_unavailable", "invalid_key", "invalid_model", "invalid_url",
    "invalid_card", "verified_required", "invalid_input", "invalid_plan",
    // Stars Wallet, Gifts & Referrals.
    "insufficient_stars", "slow_down", "invalid_pack", "invalid_gift", "invalid_quantity", "withdrawal_pending", "already_claimed",
    "bonus_stars_not_withdrawable", "invite_window_expired",
    // Profile extras & settings.
    "too_many_links", "invalid_link", "invalid_links", "limit_reached", "not_verified", "settings_too_large",
    // Channels.
    "already_applied", "channel_full", "last_admin", "update_required", "own_application",
    "channel_deleted", "not_owner", "already_asked",
    // Stars to join.
    "stars_needed", "price_changed", "owner_away", "refund_short",
    // Phone numbers.
    "invalid_phone", "phone_taken", "no_phone",
    // Group calls.
    "call_full", "busy",
    -> AppError.InvalidInput(code.split('_').mapIndexed { i, w -> if (i == 0) w else w.replaceFirstChar { it.uppercase() } }.joinToString(""))
    else -> AppError.Unknown
}
