package com.talkora.ui.components

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.CallOutcome
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageKind
import com.talkora.core.contracts.Presence
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val clockFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())
private val dayMonthFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault())
private val shortDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())

fun Instant.formatChatListTime(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val mins = Duration.between(this, now).toMinutes().coerceAtLeast(0)
    return when {
        mins < 1 -> "now"
        mins < 60 -> "${mins}min"
        mins < 24 * 60 -> "${mins / 60}h"
        else -> {
            val date = atZone(zone).toLocalDate()
            val today = now.atZone(zone).toLocalDate()
            if (date == today.minusDays(1)) "Yesterday" else shortDateFormatter.format(date)
        }
    }
}

/** Compact age label for friend requests: Just now, 5m, 22h, 1d, 3w, 4mo, 2y. */
fun Instant.formatRequestAge(now: Instant = Instant.now()): String {
    if (this == Instant.EPOCH) return ""
    val seconds = Duration.between(this, now).seconds.coerceAtLeast(0)
    if (seconds < 60) return "Just now"
    val mins = seconds / 60
    if (mins < 60) return "${mins}m"
    val hours = mins / 60
    if (hours < 24) return "${hours}h"
    val days = hours / 24
    return when {
        days < 7 -> "${days}d"
        days < 30 -> "${days / 7}w"
        days < 365 -> "${(days / 30).coerceIn(1, 11)}mo"
        else -> "${days / 365}y"
    }
}

fun Instant.formatMessageClock(zone: ZoneId = ZoneId.systemDefault()): String =
    clockFormatter.format(atZone(zone))

fun Instant.formatDateDivider(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val date = atZone(zone).toLocalDate()
    val today = now.atZone(zone).toLocalDate()
    return when (date) {
        today -> "Today, ${dayMonthFormatter.format(date)}"
        today.minusDays(1) -> "Yesterday, ${dayMonthFormatter.format(date)}"
        else -> dayMonthFormatter.format(date)
    }
}

fun Instant.localDate(zone: ZoneId = ZoneId.systemDefault()): LocalDate = atZone(zone).toLocalDate()

fun formatUnreadCount(count: Int): String = if (count >= 100) "99+" else count.toString()

fun formatDurationSeconds(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    val h = safe / 3600
    val m = (safe % 3600) / 60
    val s = safe % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

fun formatDurationMs(ms: Long): String = formatDurationSeconds((ms / 1000L).toInt())

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1.0) return "$bytes B"
    val mb = kb / 1024.0
    if (mb < 1.0) return String.format(Locale.US, "%.0f KB", kb)
    return String.format(Locale.US, "%.1f MB", mb)
}

fun Presence.formatLabel(now: Instant = Instant.now()): String? = when (this) {
    Presence.Online -> "Active now"
    Presence.Hidden -> null
    is Presence.LastSeen -> {
        val mins = Duration.between(at, now).toMinutes().coerceAtLeast(0)
        when {
            mins < 1 -> "Last seen just now"
            mins < 60 -> "Last seen ${mins}m ago"
            mins < 24 * 60 -> "Last seen ${mins / 60}h ago"
            else -> "Last seen ${shortDateFormatter.format(at.atZone(ZoneId.systemDefault()).toLocalDate())}"
        }
    }
}

fun formatLastMessagePreview(kind: MessageKind, text: String): String = when (kind) {
    MessageKind.TEXT -> com.talkora.ui.wallet.RelayGiftMessage.previewSummary(text)
        ?: com.talkora.ui.wallet.RelayStarSticker.previewSummary(text)
        ?: com.talkora.ui.conversation.StoryReplyCodec.previewSummary(text)
        ?: com.talkora.ui.conversation.RelayPoll.summaryOf(text)
        ?: text.ifBlank { "Message deleted" }
    MessageKind.IMAGE -> com.talkora.ui.conversation.StoryReplyCodec.previewSummary(text)
        ?: if (text.isNotBlank()) "Photo: $text" else "Photo"
    // A video message is listed as one; it never has a caption.
    MessageKind.VIDEO -> if (text == "Video message") text else if (text.isNotBlank()) "Video: $text" else "Video"
    MessageKind.FILE -> "\uD83D\uDCC4 " + text.ifBlank { "Document" }
    MessageKind.VOICE -> "Voice message"
    MessageKind.STICKER -> "Sticker"
    MessageKind.VIEW_ONCE -> "\u2460 View once"
    MessageKind.CALL -> text.ifBlank { "Call" }
    MessageKind.SYSTEM -> text
    MessageKind.LOCATION -> "\uD83D\uDCCD " + text.ifBlank { "Location" }
    MessageKind.GIF -> text.ifBlank { "GIF" }
}

fun MessageContent.previewSummary(): String = when (this) {
    is MessageContent.Text -> com.talkora.ui.wallet.RelayGiftMessage.previewSummary(text)
        ?: com.talkora.ui.wallet.RelayStarSticker.previewSummary(text)
        ?: com.talkora.ui.conversation.StoryReplyCodec.previewSummary(text)
        ?: com.talkora.ui.conversation.RelayPoll.summaryOf(text)
        ?: text
    is MessageContent.Image -> if (media.once) "\u2460 View once"
        else if (media.sticker) "Sticker"
        else com.talkora.ui.conversation.StoryReplyCodec.previewSummary(caption)
            ?: if (caption.isNotBlank()) "Photo: $caption" else "Photo"
    is MessageContent.Video -> if (media.once) "\u2460 View once" else if (media.round) "Video message" else if (caption.isNotBlank()) "Video: $caption" else "Video"
    is MessageContent.File -> media.fileName.ifBlank { "Document" }
    is MessageContent.Voice -> "Voice message"
    is MessageContent.Call -> if (video) "Video call" else "Voice call"
    is MessageContent.System -> text
    is MessageContent.Location -> "\uD83D\uDCCD " + (if (liveUntil != null) "Live location" else place.address ?: "Location")
    is MessageContent.Gif -> when (gif.kind) {
        com.talkora.core.contracts.GifKind.GIF -> "GIF"
        com.talkora.core.contracts.GifKind.STICKER -> "Sticker"
        com.talkora.core.contracts.GifKind.MEME -> "Meme"
    }
    MessageContent.Deleted -> "Message unsent"
    MessageContent.Waiting -> "Waiting for this message"
    MessageContent.Unavailable -> "Message unavailable on this phone"
    is MessageContent.Official -> message.title ?: message.text
}

fun CallOutcome.label(outgoing: Boolean): String = when (this) {
    CallOutcome.COMPLETED -> if (outgoing) "Outgoing" else "Incoming"
    CallOutcome.MISSED -> if (outgoing) "No answer" else "Missed"
    CallOutcome.DECLINED -> "Declined"
    CallOutcome.CANCELLED -> "Cancelled"
    CallOutcome.BUSY -> "Busy"
    CallOutcome.FAILED -> "Failed"
}

fun AppError.toUserMessage(): String = when (this) {
    AppError.Offline -> "You appear to be offline. Check your connection and try again."
    AppError.NotSignedIn -> "Please sign in to continue."
    AppError.EmailNotVerified -> "Please verify your email address first."
    AppError.PermissionDenied -> "You don't have permission to perform this action."
    AppError.NotFound -> "Item could not be found."
    AppError.NotAccepted -> "They have not accepted your request yet. Until then you can send a few text messages."
    AppError.NotFriends -> "Add them as a friend first to call or keep messaging."
    AppError.Blocked -> "This action isn't available because one of you has blocked the other."
    AppError.InvalidCredentials -> "Incorrect email or password."
    AppError.InvalidCode -> "That verification code is incorrect or expired."
    AppError.EmailInUse -> "An account with this email already exists."
    AppError.UsernameTaken -> "That username is already taken. Try another one."
    AppError.WeakPassword -> "That password is too weak. Use 8+ characters with upper and lower case letters and a number."
    AppError.RequiresRecentLogin -> "Please confirm your current password before continuing."
    AppError.AccountDeactivated -> "This account has been deleted."
    AppError.CodeRequired -> "Enter the code we emailed you to keep your account."
    is AppError.RateLimited -> if (retryAfterSeconds != null) {
        "Too many attempts. Try again in ${retryAfterSeconds}s."
    } else {
        "Too many attempts. Please wait a moment and try again."
    }
    is AppError.TooLarge -> "File is too large. Maximum size is ${formatFileSize(maxBytes)}."
    is AppError.UnsupportedType -> "Unsupported file type ($mimeType)."
    is AppError.PermissionMissing -> "Permission required: $permission"
    is AppError.InvalidInput -> when (field) {
        "email" -> "Please enter a valid email address."
        "username" -> "Username must be 3–20 lowercase letters, numbers, or underscores."
        "alreadyClaimed" -> "You've already linked who invited you."
        "inviteWindowExpired" -> "Invite rewards can only be claimed within 7 days of joining Relay."
        "bonusStarsNotWithdrawable" -> "Invite bonus Stars can be used for gifts and Relay Verified, but can't be withdrawn to eSewa."
        "insufficientStars" -> "Not enough Stars. Buy more Stars to continue."
        "slowDown" -> "Please wait a moment and try again."
        "tooShort" -> "Recording is too short. Hold a little longer to send."
        "replyTo" -> "That message can't be replied to anymore."
        "invalidPlan" -> "That plan isn't available."
        "invalidInput" -> "Something didn't look right. Check your details and try again."
        "invalidKey" -> "Check the API key and try again."
        "invalidModel" -> "Check the model name and try again."
        "invalidUrl" -> "Check the URL and try again."
        "tooManyLinks" -> "You've reached the maximum number of social links."
        "invalidLink", "invalidLinks" -> "Enter a valid website or profile link."
        "limitReached" -> "You've reached the limit for this feature."
        "notVerified" -> "That feature requires Relay Verified."
        "settingsTooLarge" -> "Settings data is too large to sync."
        "usernameCooldown" -> "You can only change your username once every 15 days."
        "passkeyDisabled" -> "Passkey sign-in isn't enabled on the server yet."
        "tooManyPasskeys" -> "You've reached the maximum number of passkeys for this account."
        "webauthnCredentialExists" -> "This passkey is already saved on your account."
        "webauthnCredentialNotFound" -> "That passkey isn't linked to any Relay account."
        "webauthnChallengeNotFound", "webauthnChallengeExpired" -> "Passkey check timed out. Try again."
        "webauthnVerificationFailed" -> "Couldn't verify your passkey. Try again."
        "displayName" -> "Please enter your name or nickname."
        "bio" -> "Bio must be 160 characters or fewer."
        "passwordPersonal" -> "Your password can't contain your name, username or email."
        "usernamePrefix" -> "Type at least 3 characters to search usernames."
        "text" -> "Message must be between 1 and 4000 characters."
        "humanCheck" -> "Couldn't confirm you're a person. Check your connection and try again."
        "pin" -> "The PIN is 6 digits."
        "invalidCard" -> "That card design isn't available."
        "verifiedRequired" -> "That needs Relay Verified."
        "needsUpdate" -> "Someone you picked has an older version of Relay. They need to update before they can join a group."
        "notAdmin" -> "Only group admins can do that."
        "noSection" -> "You don't have access to this section."
        "notMember" -> "You're no longer in this group."
        "groupFull" -> "A group can have up to 32 people."
        "groupName" -> "Give the group a name (up to 50 characters)."
        "members" -> "Pick at least one friend."
        "relayStays" -> "Relay is the app's own account, so it always stays in your friends."
        "relayTextOnly" -> "You can only send text to Relay."
        "relayNoCalls" -> "Relay can't take calls."
        "relayNoTimer" -> "Messages with Relay can't disappear."
        "notOpen" -> "Verification isn't open right now."
        "duplicateReceipt" -> "This receipt was already sent."
        "duplicateTransaction" -> "This transaction ID was already used."
        "invalidFile" -> "Send a photo (JPG, PNG or WebP) or a PDF, up to 5 MB."
        "invalidTransaction" -> "Check the transaction ID: letters and numbers only."
        "invalidAmount" -> "Check the amount."
        "alreadyDecided" -> "Someone on the team already decided this request."
        "alreadyApplied" -> "You already have a channel application waiting."
        "updateRequired" -> "Update Relay to apply for a channel."
        "channelDeleted" -> "This channel was deleted."
        "notOwner" -> "Only the person who started it can do that."
        "starsNeeded" -> "Joining this costs Stars. Open it again to see the price."
        "priceChanged" -> "The price to join just changed, so nothing was taken. Check the new price."
        "ownerAway" -> "You can't join this right now. Try again later."
        "refundShort" -> "They paid to join less than a day ago, so their Stars go back first. The owner doesn't have enough Stars right now."
        "channelFull" -> "This channel can't take more followers."
        "alreadyAsked" -> "Relay is already checking your request to delete this channel."
        "ownApplication" -> "You can't decide your own request. Someone else on the team has to."
        "reasonNeeded" -> "Write a reason the person will see."
        "noReceipt" -> "There's no receipt to check yet."
        "invalidFee" -> "Set a fee above zero."
        "invalidFaq" -> "Write a question and an answer."
        "nameTaken" -> "That name is already used."
        "lastOwner" -> "Relay needs at least one owner."
        "invalidRole" -> "Pick admin or owner."
        "invalidAudience" -> "Pick who should get it."
        "invalidTime" -> "Pick a time in the future."
        "invalidStatus", "invalidMode", "invalidDecision" -> "That can't be done right now. Refresh and try again."
        "tooMany" -> "That's too many at once."
        else -> "Please check your $field and try again."
    }
    AppError.Unknown -> "Something went wrong. Please try again."
}
