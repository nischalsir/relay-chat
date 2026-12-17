package com.talkora.core.contracts

sealed interface AppResult<out T> {
    data class Success<T>(val value: T) : AppResult<T>
    data class Failure(val error: AppError) : AppResult<Nothing>
}

sealed interface AppError {
    data object Offline : AppError
    data object NotSignedIn : AppError
    data object EmailNotVerified : AppError
    /** The server refused the action. */
    data object PermissionDenied : AppError
    data object NotFound : AppError
    /** They have not accepted the message request yet. */
    data object NotAccepted : AppError
    data object Blocked : AppError
    /** Only friends can chat or call. */
    data object NotFriends : AppError
    data object InvalidCredentials : AppError
    /** Wrong or expired email code. */
    data object InvalidCode : AppError
    /** May never be returned: the backend can hide whether an email is registered. */
    data object EmailInUse : AppError
    data object UsernameTaken : AppError
    data object WeakPassword : AppError
    data object RequiresRecentLogin : AppError
    /** This account, or the person it is trying to reach, was deleted and is waiting out its 15 days. */
    data object AccountDeactivated : AppError
    /** Keeping a deactivated account needs the code that was just emailed. */
    data object CodeRequired : AppError
    data class RateLimited(val retryAfterSeconds: Int?) : AppError
    data class TooLarge(val maxBytes: Long) : AppError
    data class UnsupportedType(val mimeType: String) : AppError
    data class PermissionMissing(val permission: String) : AppError
    data class InvalidInput(val field: String) : AppError
    data object Unknown : AppError
}

@JvmInline
value class UserId(val value: String)

@JvmInline
value class ConversationId(val value: String)

@JvmInline
value class MessageId(val value: String)

@JvmInline
value class CallId(val value: String)

/** Opaque handle to a stored file. Load it with Coil; the data layer provides a fetcher. */
@JvmInline
value class MediaRef(val path: String)

/** The server's photo for an account deleted less than 15 days ago: drawn as a blank person, like Instagram. */
const val DELETED_ACCOUNT_PHOTO = "relay:deactivated"

val MediaRef.isDeletedAccount: Boolean get() = path == DELETED_ACCOUNT_PHOTO

/** Where a notification tap should land. */
sealed interface StartTarget {
    data class Conversation(val id: ConversationId, val message: MessageId?) : StartTarget
    /** [answer]: "Answer" was pressed on the notification. */
    data class Call(val id: CallId, val answer: Boolean = false) : StartTarget
    /** A group call's notification. [join]: "Join" was pressed. */
    data class GroupCall(val id: CallId, val join: Boolean = false) : StartTarget
    /** From a shared Relay link. [referrer] is set when opened from an invite link (?ref=...). */
    data class AddUser(val username: String, val referrer: String? = null) : StartTarget
    /** A friend request or answer. [requests] opens the Requests sub-tab directly. */
    data class Friends(val requests: Boolean = false) : StartTarget
    /** A new version was announced: the Updates page. */
    data object Updates : StartTarget
    /** Stars, gifts, invite rewards, or eSewa payout update: the Wallet page. */
    data object Wallet : StartTarget
    /** Relay Verified status or expiry reminder. */
    data object Verified : StartTarget
    /** Account security alert (e.g. new device sign-in): Account & security page. */
    data object Security : StartTarget
}

/** Extras on the app's launch intent. */
object LaunchExtras {
    const val CALL_ID = "talkora.call"
    const val ANSWER = "talkora.answer"
    const val GROUP_CALL_ID = "talkora.group_call"
    const val CONVERSATION_ID = "talkora.conversation"
    const val FRIENDS = "talkora.friends"
    const val FRIENDS_REQUESTS = "talkora.friends_requests"
    const val UPDATES = "talkora.updates"
    const val WALLET = "talkora.wallet"
    const val VERIFIED = "talkora.verified"
    const val SECURITY = "talkora.security"
}
