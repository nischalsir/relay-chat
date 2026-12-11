package com.talkora.core.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.FriendRepository
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.MessageRepository
import com.talkora.core.contracts.MessageStatus
import com.talkora.core.contracts.SessionState
import com.talkora.core.contracts.UserId
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** Reply, React, Mark as read, and Confirm/Delete friend requests, without opening the app. */
@AndroidEntryPoint
internal class MessageActionReceiver : BroadcastReceiver() {
    @Inject lateinit var auth: AuthRepository
    @Inject lateinit var messages: MessageRepository
    @Inject lateinit var friends: FriendRepository
    @Inject lateinit var notifications: MessageNotifications

    override fun onReceive(context: Context, intent: Intent) {
        val expectedAccount = intent.getStringExtra(ACCOUNT)
        if (intent.action == FRIEND_CONFIRM || intent.action == FRIEND_DELETE) {
            val senderId = intent.getStringExtra(SENDER)?.takeIf { it.isNotBlank() } ?: return
            val accept = intent.action == FRIEND_CONFIRM
            val waiting = goAsync()
            CoroutineScope(Dispatchers.Default).launch {
                try {
                    withTimeoutOrNull(8_500) {
                        if (expectedAccount != null) {
                            val ready = withTimeoutOrNull(2_000) { auth.session.first { it !is SessionState.Loading } } as? SessionState.Ready
                            if (ready?.userId?.value != expectedAccount) {
                                notifications.clearFriend(senderId)
                                return@withTimeoutOrNull
                            }
                        }
                        val done = friends.answer(UserId(senderId), accept)
                        if (done is AppResult.Success) {
                            notifications.clearFriend(senderId)
                        }
                    }
                } finally {
                    waiting.finish()
                }
            }
            return
        }
        val conversation = ConversationId(intent.getStringExtra(CONVERSATION)?.takeIf { it.isNotBlank() } ?: return)
        val last = intent.getStringExtra(MESSAGE) ?: return
        val action = intent.action
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(TEXT)?.toString()?.trim()
        val emoji = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(EMOJI)?.toString()?.let(::reactionFrom)
        val hasRemoteInput = action == REPLY || action == REACT
        val waiting = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            var resolved = false
            try {
                // Keep total BroadcastReceiver work well within Android's 10s ANR limit.
                withTimeoutOrNull(8_500) {
                    if (expectedAccount != null) {
                        val ready = withTimeoutOrNull(1_500) { auth.session.first { it !is SessionState.Loading } } as? SessionState.Ready
                        if (ready?.userId?.value != expectedAccount) {
                            notifications.clear(conversation.value)
                            resolved = true
                            return@withTimeoutOrNull
                        }
                    }
                    when (action) {
                        READ -> {
                            // Not fetched yet if the app has just been started for this.
                            withTimeoutOrNull(2_000) {
                                messages.observe(conversation).first { page -> page.messages.any { it.id.value == last } }
                            }
                            withTimeoutOrNull(2_000) { messages.markRead(conversation, MessageId(last)) }
                            notifications.clear(conversation.value)
                            resolved = true
                        }
                        REACT -> {
                            if (emoji == null) {
                                notifications.refresh(conversation.value, last, expectedAccount)
                                resolved = true
                            } else {
                                // Run the actual reaction immediately so observe/markRead never starve it.
                                val done = messages.react(conversation, MessageId(last), emoji)
                                notifications.addReply(
                                    conversation.value,
                                    if (done is AppResult.Success) "Reacted $emoji" else "Reaction not sent",
                                    last,
                                    expectedAccount,
                                )
                                resolved = true
                                withTimeoutOrNull(1_500) {
                                    messages.observe(conversation).first { page -> page.messages.any { it.id.value == last } }
                                    messages.markRead(conversation, MessageId(last))
                                }
                            }
                        }
                        REPLY -> {
                            if (text.isNullOrEmpty()) {
                                notifications.refresh(conversation.value, last, expectedAccount)
                                resolved = true
                            } else {
                                // Send immediately without blocking behind observe/markRead.
                                val sent = messages.sendText(conversation, text, null)
                                notifications.addReply(
                                    conversation.value,
                                    if (sent is AppResult.Success) text else "Not sent: $text",
                                    last,
                                    expectedAccount,
                                )
                                resolved = true
                                coroutineScope {
                                    launch {
                                        withTimeoutOrNull(1_500) {
                                            messages.observe(conversation).first { page -> page.messages.any { it.id.value == last } }
                                            messages.markRead(conversation, MessageId(last))
                                        }
                                    }
                                    if (sent is AppResult.Success) {
                                        // Otherwise it waits safely and is sent when the app next runs.
                                        launch {
                                            withTimeoutOrNull(2_000) {
                                                messages.observe(conversation).first { page ->
                                                    page.messages.any { it.id == sent.value && (it.status ?: MessageStatus.SENDING) >= MessageStatus.SENT }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } finally {
                // Always clear Android's RemoteInput spinner, even on timeout or failure.
                if (!resolved && hasRemoteInput) {
                    runCatching { notifications.refresh(conversation.value, last, expectedAccount) }
                }
                waiting.finish()
            }
        }
    }

    companion object {
        const val REPLY = "com.talkora.message.REPLY"
        const val READ = "com.talkora.message.READ"
        const val REACT = "com.talkora.message.REACT"
        const val FRIEND_CONFIRM = "com.talkora.friend.CONFIRM"
        const val FRIEND_DELETE = "com.talkora.friend.DELETE"
        const val EMOJI = "emoji"

        /** The quick reactions, as in the chat's reaction bar. */
        val REACTIONS = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

        /** Only one of [REACTIONS] is sent; anything else (a keyboard could still type) is ignored. */
        fun reactionFrom(choice: String): String? = choice.trim().takeIf { it in REACTIONS }
        const val CONVERSATION = "conversation"
        const val MESSAGE = "message"
        const val SENDER = "sender"
        const val ACCOUNT = "account"
        const val TEXT = "text"
    }
}
