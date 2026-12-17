package com.talkora.core.notifications

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.talkora.core.contracts.AppLockState
import com.talkora.core.contracts.AppWindow
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.CallManager
import com.talkora.core.contracts.CallPhase
import com.talkora.core.contracts.PrivacyLocks
import com.talkora.core.contracts.SessionState
import com.talkora.core.contracts.SettingsRepository
import com.talkora.core.data.Avatars
import com.talkora.core.data.CallWaker
import com.talkora.core.data.OpenChat
import com.talkora.core.data.PushSync
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

@AndroidEntryPoint
internal class PushService : FirebaseMessagingService() {
    @Inject lateinit var handler: PushHandler
    @Inject lateinit var registrar: PushRegistrar

    override fun onRegistered(installationId: String) = registrar.registered(installationId)

    /** Android keeps the app awake only until this returns. */
    override fun onMessageReceived(message: RemoteMessage) = runBlocking { handler.handle(message.data) }
}

internal class PushHandler @Inject constructor(
    @param:dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val auth: AuthRepository,
    private val notifications: MessageNotifications,
    private val openChat: OpenChat,
    private val sync: PushSync,
    private val waker: CallWaker,
    private val calls: CallManager,
    private val groupCalls: com.talkora.core.contracts.GroupCallManager,
    private val avatars: Avatars,
    private val locks: PrivacyLocks,
    private val settings: SettingsRepository,
) {
    suspend fun handle(data: Map<String, String>) {
        // Someone else may have signed in on this phone since.
        val me = withTimeoutOrNull(5_000) { auth.session.first { it !is SessionState.Loading } } as? SessionState.Ready
        // Offline at start the profile may not be known yet; the account in the push is then not provable, so it is dropped.
        if (me == null || data["account"] != me.userId.value) return
        // A push got through, so this phone is online: friends keep seeing it so.
        sync.heartbeatSoon()
        val conversation = data["conversationId"].orEmpty()
        when (data["kind"]) {
            "message" -> coroutineScope {
                sync.hurry(conversation)
                // At once, and whatever else happens: the sender should see that it arrived.
                val confirming = data["seq"]?.toLongOrNull()?.let { seq -> async { withTimeoutOrNull(15_000) { sync.delivered(conversation, seq) } } }
                val hidden = conversation.isNotBlank() && conversation in locks.chats.value
                val visibleAndUnlocked = AppWindow.focused.value &&
                    !AppLockState.locked.value &&
                    (!hidden || AppLockState.chatsOpen.value)
                if (conversation.isNotBlank() && visibleAndUnlocked && openChat.id.value?.value == conversation) return@coroutineScope
                val request = data["request"] == "true"
                val showPreview = try {
                    withTimeoutOrNull(1_500) { settings.observe().first().showPreview }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                } ?: true
                // Encrypted: the push carries nothing readable, so the phone opens the message first (only if previews are allowed).
                val opened = if (data["type"] == "encrypted" && !request && !hidden && showPreview) sync.opened(data["messageId"].orEmpty()) else null
                notifications.add(
                    MessageNotifications.Incoming(
                        conversation, data["messageId"] ?: return@coroutineScope, data["senderId"].orEmpty(),
                        if (hidden) "Locked chat" else data["senderName"].orEmpty(),
                        if (hidden) "New message" else if (request) "Wants to send you a message"
                        else if (!showPreview) "New message"
                        else if (data["type"] == "encrypted") opened ?: "New message"
                        else MessageNotifications.describe(data["type"], data["preview"].orEmpty()),
                        data["sentAt"]?.toLongOrNull() ?: System.currentTimeMillis(),
                        when {
                            hidden -> null
                            data["senderId"] == com.talkora.core.contracts.RELAY_USER_ID -> RelayPicture.of(context)
                            else -> avatarOf(data["senderAvatar"])
                        },
                        // A channel's followers can't answer its posts: no Reply or React buttons.
                        request || data["channel"] == "true",
                        group = data["groupName"]?.takeIf { !hidden && it.isNotBlank() },
                        accountId = me.userId.value,
                        hidden = hidden,
                    ),
                )
                // Kept awake until the message is stored, so opening the chat from the notification shows it.
                val stored = async { withTimeoutOrNull(8_000) { sync.arrived(data["messageId"].orEmpty()) } }
                confirming?.await()
                stored.await()
            }
            "unsent" -> {
                notifications.remove(conversation, data["messageId"] ?: return)
                sync.hurry(conversation)
                delay(2_000)
            }
            "read" -> notifications.clear(conversation)
            "friend" -> {
                sync.nudge()
                val allowSocial = try {
                    withTimeoutOrNull(1_500) { settings.observe().first().socialNotifications }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                } ?: true
                if (!allowSocial) return
                notifications.friend(
                    senderId = data["senderId"].orEmpty(),
                    name = data["senderName"].orEmpty(),
                    request = data["what"] == "request",
                    picture = avatarOf(data["senderAvatar"]),
                    accountId = me.userId.value,
                )
            }
            "alert" -> {
                sync.nudge()
                val category = data["category"].orEmpty()
                val prefs = try {
                    withTimeoutOrNull(1_500) { settings.observe().first() }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                val allowed = when (category) {
                    "wallet" -> prefs?.walletNotifications ?: true
                    "social" -> prefs?.socialNotifications ?: true
                    "security" -> prefs?.securityNotifications ?: true
                    else -> true
                }
                if (!allowed) return
                notifications.alert(
                    category = category,
                    event = data["event"].orEmpty(),
                    title = data["title"].orEmpty(),
                    body = data["body"].orEmpty(),
                    target = data["target"].orEmpty(),
                    conversationId = conversation,
                    picture = avatarOf(data["senderAvatar"]),
                )
            }
            // Sent by the server when a release is published. A phone already on it, or newer, shows nothing.
            "update" -> {
                val version = data["version"]?.removePrefix("v").orEmpty()
                if (version.isBlank() || !newer(version, currentVersion())) return
                notifications.update(version, data["title"].orEmpty(), data["notes"].orEmpty())
            }
            "call" -> {
                if (data["missed"] == "true") return missed(data)
                if ((data["expiresAt"]?.toLongOrNull() ?: Long.MAX_VALUE) < System.currentTimeMillis()) return
                if (data["group"] == "true") {
                    groupCalls.look()
                    withTimeoutOrNull(12_000) { groupCalls.current.first { it?.id?.value == data["callId"] } }
                    delay(1_000)
                    return
                }
                waker.look()
                withTimeoutOrNull(12_000) { calls.current.first { it?.id?.value == data["callId"] } }
                delay(1_000)
            }
            "call_over" -> {
                if (data["group"] == "true") {
                    groupCalls.look()
                    // The server sends this only to people who never answered, whether or not this phone rang.
                    if (data["outcome"] == "missed") missed(data)
                    delay(2_000)
                    return
                }
                val here = calls.current.value
                waker.look()
                val ringingHere = here?.id?.value == data["callId"] && here?.phase == CallPhase.INCOMING_RINGING
                // A phone that was ringing says so by itself.
                if (!ringingHere && data["outcome"] in setOf("missed", "cancelled")) missed(data)
                delay(2_000)
            }
        }
    }

    private fun currentVersion(): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty()

    private fun newer(latest: String, current: String): Boolean {
        fun parts(v: String): List<Int>? = v.trim().removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: return null }
        val a = parts(latest) ?: return false
        val b = parts(current) ?: return true
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private suspend fun avatarOf(path: String?) = path?.takeIf { it.isNotBlank() }?.let { avatars.round("avatars/$it") }

    private suspend fun missed(data: Map<String, String>) {
        val conversationId = data["conversationId"].orEmpty()
        val hidden = conversationId.isNotBlank() && conversationId in locks.chats.value
        notifications.missedCall(
            data["callId"].orEmpty(),
            conversationId,
            if (hidden) "Missed call" else data["callerName"].orEmpty(),
            if (hidden) false else data["video"] == "true",
            if (hidden) null else avatarOf(data["callerAvatar"]),
        )
    }
}

