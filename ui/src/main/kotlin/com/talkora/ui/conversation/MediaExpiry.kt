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
