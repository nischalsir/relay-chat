package com.talkora.core.data

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import io.github.jan.supabase.auth.exception.AuthErrorCode
import io.github.jan.supabase.auth.exception.AuthRestException
import io.github.jan.supabase.auth.exception.AuthWeakPasswordException
import io.github.jan.supabase.exceptions.RestException
import kotlinx.coroutines.CancellationException
import java.io.IOException

internal val done: AppResult<Unit> = AppResult.Success(Unit)

internal fun fail(error: AppError): AppResult<Nothing> = AppResult.Failure(error)

/** Runs [block] and turns every failure into a value. */
internal suspend fun <T> attempt(block: suspend () -> T): AppResult<T> = try {
    AppResult.Success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    fail(e.toAppError())
}

internal fun Throwable.toAppError(): AppError = when (this) {
    is AuthWeakPasswordException -> AppError.WeakPassword
    is AuthRestException -> when (errorCode) {
        AuthErrorCode.InvalidCredentials -> AppError.InvalidCredentials
        AuthErrorCode.EmailNotConfirmed -> AppError.EmailNotVerified
        AuthErrorCode.OtpExpired, AuthErrorCode.OtpDisabled -> AppError.InvalidCode
        AuthErrorCode.WeakPassword -> AppError.WeakPassword
        AuthErrorCode.SamePassword -> AppError.InvalidInput("password")
        AuthErrorCode.UserAlreadyExists, AuthErrorCode.EmailExists -> AppError.EmailInUse
        AuthErrorCode.ValidationFailed -> AppError.InvalidInput("email")
        AuthErrorCode.OverRequestRateLimit, AuthErrorCode.OverEmailSendRateLimit -> AppError.RateLimited(null)
        AuthErrorCode.ReauthenticationNeeded -> AppError.RequiresRecentLogin
        AuthErrorCode.SessionNotFound, AuthErrorCode.SessionExpired, AuthErrorCode.BadJwt,
        AuthErrorCode.NoAuthorization, AuthErrorCode.RefreshTokenNotFound, AuthErrorCode.UserNotFound,
        -> AppError.NotSignedIn
        else -> AppError.Unknown
    }
    is RestException -> serverCode(error)
    is IOException -> AppError.Offline
    else -> AppError.Unknown
}

/** Codes raised by our database functions. */
private fun serverCode(code: String): AppError = when (code) {
    "not_signed_in" -> AppError.NotSignedIn
    "email_not_verified" -> AppError.EmailNotVerified
    "rate_limited" -> AppError.RateLimited(null)
    "username_taken" -> AppError.UsernameTaken
    "not_found" -> AppError.NotFound
    "invalid_username" -> AppError.InvalidInput("username")
    "invalid_display_name" -> AppError.InvalidInput("displayName")
    "invalid_bio" -> AppError.InvalidInput("bio")
    "invalid_prefix" -> AppError.InvalidInput("usernamePrefix")
    "invalid_reason" -> AppError.InvalidInput("reason")
    "invalid_user", "invalid_path", "invalid_settings" -> AppError.PermissionDenied
    else -> AppError.Unknown
}
