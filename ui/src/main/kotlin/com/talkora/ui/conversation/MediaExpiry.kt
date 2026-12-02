package com.talkora.ui.conversation

import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageKind
import com.talkora.core.contracts.TransferState

/** Files leave the server once delivered, or after 30 days. A phone that never got one is told so, plainly. */
internal fun expiredExplanation(kind: MessageKind, senderName: String, fromMe: Boolean = false): String {
    val what = when (kind) {
        MessageKind.IMAGE -> "photo"
        MessageKind.VIDEO -> "video"
        MessageKind.VOICE -> "voice message"
        else -> "file"
    }
    return if (fromMe) "This $what is no longer on the server. Send it again from the phone you sent it with."
    else "This $what is no longer on the server. Ask $senderName to send it again."
}

/** Forward, save and share need the file; an expired one is not on this phone. */
internal fun canPassOn(transfer: TransferState?): Boolean = transfer != TransferState.Expired

internal fun kindOf(content: MessageContent): MessageKind = when (content) {
    is MessageContent.Image -> MessageKind.IMAGE
    is MessageContent.Video -> MessageKind.VIDEO
    is MessageContent.Voice -> MessageKind.VOICE
    else -> MessageKind.FILE
}

/** What tapping a photo or video does, WhatsApp-style: fetch it first, then open it. */
internal enum class MediaTap { Open, Download, Wait, Expired }

internal fun mediaTap(transfer: TransferState?): MediaTap = when (transfer) {
    TransferState.Expired -> MediaTap.Expired
    is TransferState.InProgress -> MediaTap.Wait
    TransferState.NotDownloaded, is TransferState.Failed -> MediaTap.Download
    TransferState.Ready, null -> MediaTap.Open
}

/** The bubble loads the full picture only once it is on this phone; until then, its small preview. */
internal fun showsFullPicture(transfer: TransferState?): Boolean = transfer == TransferState.Ready || transfer == null
