package com.talkora.core.notifications

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.os.Bundle
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.talkora.core.contracts.AppSounds
import com.talkora.core.contracts.LaunchExtras
import com.talkora.core.contracts.NotificationChannels
import com.talkora.core.contracts.SoundRepository
import java.util.concurrent.ConcurrentHashMap

/** One notification per chat, holding its unread messages. */
internal class MessageNotifications(private val context: Context, private val sounds: SoundRepository) {
    private data class ChatMeta(
        val hidden: Boolean,
        val request: Boolean,
        val accountId: String?,
    )

    private val manager = NotificationManagerCompat.from(context)
    private val system = context.getSystemService(NotificationManager::class.java)
    private val metadata = ConcurrentHashMap<String, ChatMeta>()

    init {
        manager.createNotificationChannelsCompat(
            listOf(
                NotificationChannelCompat.Builder(NotificationChannels.CALLS_MISSED, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                    .setName("Missed calls").build(),
                NotificationChannelCompat.Builder(NotificationChannels.UPDATES, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                    .setName("App updates").setDescription("When a new version of Relay is out").build(),
                NotificationChannelCompat.Builder(NotificationChannels.SOCIAL, NotificationManagerCompat.IMPORTANCE_HIGH)
                    .setName("Friends, notes & groups").setDescription("Friend requests, note likes, story reactions and group invites").setVibrationEnabled(true).build(),
                NotificationChannelCompat.Builder(NotificationChannels.WALLET, NotificationManagerCompat.IMPORTANCE_HIGH)
                    .setName("Stars & rewards").setDescription("Invite rewards (+50 ★), gifts, top-ups and eSewa payouts").setVibrationEnabled(true).build(),
                NotificationChannelCompat.Builder(NotificationChannels.SECURITY, NotificationManagerCompat.IMPORTANCE_HIGH)
                    .setName("Security alerts").setDescription("New device sign-ins and account security alerts").setVibrationEnabled(true).build(),
            ),
        )
    }

    /** Android never changes a channel's sound, so each sound has its own channel and only the ones in use exist. */
    @Synchronized
    fun channel(conversation: String? = null): String {
        val own = conversation?.let { sounds.chats.value[it] }
        val sound = AppSounds.message(own ?: sounds.message.value)
        val id = if (own != null) NotificationChannels.MESSAGES + "_chat_" + conversation + "_" + sound.id else NotificationChannels.MESSAGES + "_" + sound.id
        if (manager.getNotificationChannelCompat(id) == null) {
            val channel = NotificationChannelCompat.Builder(id, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(if (own != null) "Messages (own sound)" else "Messages").setVibrationEnabled(true)
            val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            when {
                sound.id == AppSounds.SILENT -> channel.setSound(null, null)
                sound.res != null -> channel.setSound(AppSounds.uri(context, sound), attributes)
                AppSounds.isCustom(sound.id) -> customUri(sound.id)?.let { channel.setSound(it, attributes) }
            }
            manager.createNotificationChannel(channel.build())
        }
        val general = NotificationChannels.MESSAGES + "_" + AppSounds.message(sounds.message.value).id
        val used = sounds.chats.value.map { (chat, sid) -> NotificationChannels.MESSAGES + "_chat_" + chat + "_" + AppSounds.message(sid).id }.toSet() + general + id
        manager.notificationChannelsCompat.map { it.id }
            .filter { it.startsWith(NotificationChannels.MESSAGES) && it !in used }.forEach(manager::deleteNotificationChannel)
        return id
    }

    data class Incoming(
        val conversationId: String, val messageId: String, val senderId: String, val senderName: String,
        val text: String, val sentAt: Long, val picture: Bitmap? = null,
        /** Someone new: there is nothing to reply to before accepting. */
        val request: Boolean = false,
        /** Set for a group chat: its name, shown over the messages. */
        val group: String? = null,
        /** Account that owns this notification, verified in [MessageActionReceiver]. */
        val accountId: String? = null,
        /** Hidden/locked chat: notification stays generic and non-actionable. */
        val hidden: Boolean = false,
    )

    @Synchronized
    fun add(message: Incoming) {
        val tag = message.conversationId.ifBlank { "story_react" }
        val old = styleOf(tag)
        // Pushes may be repeated.
        if (old?.messages?.any { it.extras.getString(MESSAGE) == message.messageId } == true) return
        val icon = message.picture?.let(IconCompat::createWithBitmap)
        val sender = Person.Builder().setKey(message.senderId).setName(message.senderName.ifBlank { "Relay" }).setIcon(icon).build()
        val actionable = !message.request && !message.hidden && message.conversationId.isNotBlank()
        if (actionable) remember(message.conversationId, sender)
        metadata[tag] = ChatMeta(hidden = message.hidden, request = message.request, accountId = message.accountId)
        val style = copyOf(old)
        if (message.group != null) style.setConversationTitle(message.group).setGroupConversation(true)
        style.addMessage(
            // Gifts travel as code inside the text: show words, never the code.
            NotificationCompat.MessagingStyle.Message(com.talkora.core.contracts.GiftText.readable(message.text) ?: message.text, message.sentAt, sender)
                .apply { extras.putString(MESSAGE, message.messageId) },
        )
        show(
            conversationId = message.conversationId,
            style = style,
            lastMessage = message.messageId,
            quiet = false,
            picture = message.picture,
            request = message.request,
            hidden = message.hidden,
            accountId = message.accountId,
        )
    }

    /** An answer typed in the notification. */
    @Synchronized
    fun addReply(conversationId: String, text: String, lastMessage: String, accountId: String? = null) {
        val meta = metaOf(conversationId)
        val style = copyOf(styleOf(conversationId))
        style.addMessage(NotificationCompat.MessagingStyle.Message(text, System.currentTimeMillis(), null as Person?))
        show(
            conversationId = conversationId,
            style = style,
            lastMessage = lastMessage,
            quiet = true,
            request = meta?.request == true,
            hidden = meta?.hidden == true,
            accountId = meta?.accountId ?: accountId,
        )
    }

    /** Re-posts the existing notification quietly so an active RemoteInput spinner stops without altering messages. */
    @Synchronized
    fun refresh(conversationId: String, lastMessage: String, accountId: String? = null) {
        val old = styleOf(conversationId)
        if (old == null) {
            clear(conversationId)
            return
        }
        val meta = metaOf(conversationId)
        show(
            conversationId = conversationId,
            style = copyOf(old, limit = MAX_LINES),
            lastMessage = lastMessage,
            quiet = true,
            request = meta?.request == true,
            hidden = meta?.hidden == true,
            accountId = meta?.accountId ?: accountId,
        )
    }

    @Synchronized
    fun remove(conversationId: String, messageId: String) {
        val old = styleOf(conversationId) ?: return
        val kept = old.messages.filter { it.extras.getString(MESSAGE) != messageId }
        if (kept.size == old.messages.size) return
        val last = kept.lastOrNull { it.extras.containsKey(MESSAGE) }?.extras?.getString(MESSAGE)
        if (last == null) return clear(conversationId)
        val meta = metaOf(conversationId)
        val style = NotificationCompat.MessagingStyle(me())
        old.conversationTitle?.let { style.setConversationTitle(it).setGroupConversation(true) }
        kept.forEach(style::addMessage)
        show(
            conversationId = conversationId,
            style = style,
            lastMessage = last,
            quiet = true,
            request = meta?.request == true,
            hidden = meta?.hidden == true,
            accountId = meta?.accountId,
        )
    }

    fun clear(conversationId: String) {
        metadata.remove(conversationId.ifBlank { "story_react" })
        manager.cancel(conversationId, ID)
    }

    fun clearFriend(senderId: String) = manager.cancel("friend:$senderId", FRIEND_ID)

    /** Part of signing out. */
    fun clearAll() {
        metadata.clear()
        manager.cancelAll()
        runCatching {
            val ids = ShortcutManagerCompat.getShortcuts(
                context,
                ShortcutManagerCompat.FLAG_MATCH_DYNAMIC or ShortcutManagerCompat.FLAG_MATCH_CACHED,
            ).map { it.id }.distinct()
            if (ids.isNotEmpty()) ShortcutManagerCompat.removeLongLivedShortcuts(context, ids)
            ShortcutManagerCompat.removeAllDynamicShortcuts(context)
        }
    }

    @SuppressLint("MissingPermission")
    fun missedCall(callId: String, conversationId: String, name: String, video: Boolean, picture: Bitmap?) {
        val publicVersion = NotificationCompat.Builder(context, NotificationChannels.CALLS_MISSED)
            .setSmallIcon(R.drawable.ic_relay_mark)
            .setContentTitle("Relay")
            .setContentText("Missed call")
            .build()
        val notification = NotificationCompat.Builder(context, NotificationChannels.CALLS_MISSED)
            .setSmallIcon(R.drawable.ic_relay_mark)
            .setContentTitle(name.ifBlank { "Relay" })
            .setContentText(if (video) "Missed video call" else "Missed call")
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(open(conversationId))
            .setOnlyAlertOnce(true)
            .apply { picture?.let(::setLargeIcon) }
            .setAutoCancel(true)
            .build()
        manager.notify(callId.hashCode(), notification)
    }

    /** A new version is out. One notification, replaced by the next version's; a tap opens the Updates page. */
    @SuppressLint("MissingPermission")
    fun update(version: String, title: String, notes: String) {
        if (!manager.areNotificationsEnabled()) return
        val intent = internalLaunchIntent()
            .putExtra(LaunchExtras.UPDATES, true)
        val heading = title.ifBlank { "Relay $version is out" }
        val body = notes.lineSequence().map { it.trim().removePrefix("-").removePrefix("*").trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }.take(4).joinToString("\n")
            .ifBlank { "Tap to see what's new and update." }
        val notification = NotificationCompat.Builder(context, NotificationChannels.UPDATES)
            .setSmallIcon(R.drawable.ic_relay_mark)
            .setColor(0xFF0A84FF.toInt())
            .setLargeIcon(RelayPicture.of(context))
            .setContentTitle(heading)
            .setContentText(body.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSubText("Update")
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(context, UPDATE_ID, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
        runCatching { manager.notify(UPDATE_TAG, UPDATE_ID, notification) }
    }

    /** Categorized alert notification (Wallet & Rewards, Social, or Security). */
    @SuppressLint("MissingPermission")
    fun alert(
        category: String,
        event: String,
        title: String,
        body: String,
        target: String,
        conversationId: String = "",
        picture: Bitmap? = null,
    ) {
        if (!manager.areNotificationsEnabled()) return
        val channelId = when (category) {
            "wallet" -> NotificationChannels.WALLET
            "security" -> NotificationChannels.SECURITY
            else -> NotificationChannels.SOCIAL
        }
        val accent = when (category) {
            "wallet" -> 0xFFF59E0B.toInt()
            "security" -> 0xFFEF4444.toInt()
            else -> 0xFF0A84FF.toInt()
        }
        val intent = when (target) {
            "wallet" -> internalLaunchIntent().putExtra(LaunchExtras.WALLET, true)
            "verified" -> internalLaunchIntent().putExtra(LaunchExtras.VERIFIED, true)
            "security" -> internalLaunchIntent().putExtra(LaunchExtras.SECURITY, true)
            "conversation" -> if (conversationId.isNotBlank()) openIntent(conversationId) else internalLaunchIntent()
            else -> internalLaunchIntent()
        }
        val tag = "alert:$category:$event:${conversationId.ifBlank { title.hashCode().toString() }}"
        val reqCode = tag.hashCode()
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_relay_mark)
            .setColor(accent)
            .setLargeIcon(picture ?: RelayPicture.of(context))
            .setContentTitle(title.ifBlank { "Relay" })
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(
                when (category) {
                    "security" -> NotificationCompat.CATEGORY_STATUS
                    "social" -> NotificationCompat.CATEGORY_SOCIAL
                    else -> NotificationCompat.CATEGORY_EVENT
                },
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, reqCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
        runCatching { manager.notify(tag, ALERT_ID, notification) }
    }

    /** [request]: they want to be friends (Confirm / Delete buttons + opens Requests); otherwise they accepted. */
    @SuppressLint("MissingPermission")
    fun friend(senderId: String, name: String, request: Boolean, picture: Bitmap?, accountId: String? = null) {
        val intent = internalLaunchIntent()
            .putExtra(LaunchExtras.FRIENDS, true)
            .putExtra(LaunchExtras.FRIENDS_REQUESTS, request)
        val notification = NotificationCompat.Builder(context, NotificationChannels.SOCIAL)
            .setSmallIcon(R.drawable.ic_relay_mark)
            .setColor(0xFF0A84FF.toInt())
            .setContentTitle(name.ifBlank { "Relay" })
            .setContentText(if (request) "Sent you a friend request" else "Accepted your friend request. Say hi!")
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(PendingIntent.getActivity(context, ("friend:$senderId:$request").hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .apply {
                picture?.let(::setLargeIcon)
                if (request && senderId.isNotBlank()) {
                    addAction(
                        NotificationCompat.Action.Builder(
                            R.drawable.ic_message,
                            "Confirm",
                            friendAction(MessageActionReceiver.FRIEND_CONFIRM, senderId, accountId),
                        ).setShowsUserInterface(false).build(),
                    )
                    addAction(
                        NotificationCompat.Action.Builder(
                            R.drawable.ic_message,
                            "Delete",
                            friendAction(MessageActionReceiver.FRIEND_DELETE, senderId, accountId),
                        ).setShowsUserInterface(false).build(),
                    )
                }
            }
            .setAutoCancel(true)
            .build()
        manager.notify("friend:$senderId", FRIEND_ID, notification)
    }

    private fun friendAction(actionName: String, senderId: String, accountId: String?): PendingIntent {
        val intent = Intent(context, MessageActionReceiver::class.java).setAction(actionName)
            .putExtra(MessageActionReceiver.SENDER, senderId)
            .apply { if (accountId != null) putExtra(MessageActionReceiver.ACCOUNT, accountId) }
        return PendingIntent.getBroadcast(
            context,
            ("$actionName:$senderId").hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun styleOf(conversationId: String): NotificationCompat.MessagingStyle? =
        system.activeNotifications.firstOrNull { it.tag == conversationId && it.id == ID }
            ?.let { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(it.notification) }

    private fun metaOf(conversationId: String): ChatMeta? {
        val tag = conversationId.ifBlank { "story_react" }
        return metadata[tag] ?: system.activeNotifications
            .firstOrNull { it.tag == tag && it.id == ID }
            ?.notification?.extras
            ?.let { extras ->
                ChatMeta(
                    hidden = extras.getBoolean(EXTRA_HIDDEN, false),
                    request = extras.getBoolean(EXTRA_REQUEST, false),
                    accountId = extras.getString(EXTRA_ACCOUNT),
                )
            }
    }

    private fun copyOf(old: NotificationCompat.MessagingStyle?, limit: Int = MAX_LINES - 1) = NotificationCompat.MessagingStyle(me()).also { style ->
        old?.messages?.takeLast(limit)?.forEach(style::addMessage)
        // A group keeps its name.
        old?.conversationTitle?.let { style.setConversationTitle(it).setGroupConversation(true) }
    }

    private fun me() = Person.Builder().setName("You").setKey("me").build()

    @SuppressLint("MissingPermission") // Without it nothing is shown, which is what was chosen.
    private fun show(
        conversationId: String, style: NotificationCompat.MessagingStyle, lastMessage: String, quiet: Boolean,
        picture: Bitmap? = null, request: Boolean = false, hidden: Boolean = false, accountId: String? = null,
    ) {
        val tag = conversationId.ifBlank { "story_react" }
        val actionable = !request && !hidden && conversationId.isNotBlank()
        val reply = NotificationCompat.Action.Builder(
            R.drawable.ic_message, "Reply", action(MessageActionReceiver.REPLY, conversationId, lastMessage, mutable = true, accountId = accountId),
        )
            .addRemoteInput(RemoteInput.Builder(MessageActionReceiver.TEXT).setLabel("Reply").build())
            .setAllowGeneratedReplies(true)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .build()
        // Tapping React shows the quick reactions as buttons; the one picked goes to the newest message.
        val react = NotificationCompat.Action.Builder(
            R.drawable.ic_message, "React", action(MessageActionReceiver.REACT, conversationId, lastMessage, mutable = true, accountId = accountId),
        )
            .addRemoteInput(
                RemoteInput.Builder(MessageActionReceiver.EMOJI).setLabel("React")
                    .setChoices(MessageActionReceiver.REACTIONS.toTypedArray())
                    .setAllowFreeFormInput(false)
                    .build(),
            )
            .setAllowGeneratedReplies(false)
            .setShowsUserInterface(false)
            .build()
        val read = NotificationCompat.Action.Builder(
            R.drawable.ic_message, "Mark as read", action(MessageActionReceiver.READ, conversationId, lastMessage, mutable = false, accountId = accountId),
        )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()
        val channel = channel(conversationId.ifBlank { null })
        val publicVersion = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_relay_mark).setContentTitle("Relay").setContentText("New message").build()
        val notification: Notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_relay_mark)
            .setColor(0xFF0A84FF.toInt())
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            // On a locked phone set to hide private content, the words stay hidden.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(open(conversationId))
            .setAutoCancel(true)
            .setSilent(quiet)
            .addExtras(
                Bundle().apply {
                    putBoolean(EXTRA_REQUEST, request)
                    putBoolean(EXTRA_HIDDEN, hidden)
                    if (accountId != null) putString(EXTRA_ACCOUNT, accountId)
                },
            )
            .apply {
                picture?.let(::setLargeIcon)
                if (actionable) {
                    setShortcutId(conversationId)
                    setLocusId(LocusIdCompat(conversationId))
                    addAction(reply)
                    addAction(react)
                    addAction(read)
                }
            }
            .build()
        manager.notify(tag, ID, notification)
    }

    /** Android shows a chat with its picture, and groups it with other conversations, only if it knows it as one. */
    private fun remember(conversationId: String, person: Person) {
        val shortcut = ShortcutInfoCompat.Builder(context, conversationId)
            .setShortLabel(person.name ?: "Relay")
            .setLongLived(true)
            .setPerson(person)
            .setLocusId(LocusIdCompat(conversationId))
            .setIntent(shortcutIntent(conversationId))
            .apply { person.icon?.let(::setIcon) }
            .build()
        runCatching { ShortcutManagerCompat.pushDynamicShortcut(context, shortcut) }
    }

    /** Android's notification system plays a picked sound through Relay's file provider, with read access granted. */
    private fun customUri(id: String): android.net.Uri? = runCatching {
        val file = AppSounds.customFile(context, id) ?: return null
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        context.grantUriPermission("com.android.systemui", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        uri
    }.getOrNull()

    private fun internalLaunchIntent(): Intent = Intent(Intent.ACTION_MAIN)
        .setComponent(ComponentName(context.packageName, INTERNAL_LAUNCHER))
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun openIntent(conversationId: String): Intent = internalLaunchIntent()
        .apply { if (conversationId.isNotBlank()) putExtra(LaunchExtras.CONVERSATION_ID, conversationId) }

    private fun shortcutIntent(conversationId: String): Intent = Intent(Intent.ACTION_VIEW)
        .setComponent(ComponentName(context.packageName, MAIN_ACTIVITY))
        .apply { if (conversationId.isNotBlank()) putExtra(LaunchExtras.CONVERSATION_ID, conversationId) }
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun open(conversationId: String): PendingIntent {
        val intent = openIntent(conversationId)
        return PendingIntent.getActivity(context, conversationId.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun action(name: String, conversationId: String, message: String, mutable: Boolean, accountId: String? = null): PendingIntent {
        val intent = Intent(context, MessageActionReceiver::class.java).setAction(name)
            .putExtra(MessageActionReceiver.CONVERSATION, conversationId)
            .putExtra(MessageActionReceiver.MESSAGE, message)
            .apply { if (accountId != null) putExtra(MessageActionReceiver.ACCOUNT, accountId) }
        // The typed answer is put into the intent by the system, so this one must be changeable.
        val kind = if (mutable && android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE
        else if (mutable) 0 else PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, conversationId.hashCode(), intent, kind or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    companion object {
        const val ID = 1
        const val FRIEND_ID = 3
        private const val ALERT_ID = 5
        private const val UPDATE_TAG = "app_update"
        private const val UPDATE_ID = 4242
        private const val MESSAGE = "messageId"
        private const val MAX_LINES = 8
        private const val INTERNAL_LAUNCHER = "com.talkora.app.InternalLauncher"
        private const val MAIN_ACTIVITY = "com.talkora.app.MainActivity"
        private const val EXTRA_REQUEST = "talkora.meta.request"
        private const val EXTRA_HIDDEN = "talkora.meta.hidden"
        private const val EXTRA_ACCOUNT = "talkora.meta.account"

        /** What to say about a message. An empty [type] means previews are switched off. */
        fun describe(type: String?, preview: String): String {
            com.talkora.core.contracts.GiftText.readable(preview)?.let { return it }
            if (type == "story_react") return preview.ifBlank { "Reacted to your story" }
            if (preview.startsWith("[relay-story-reply:mention-")) return "📸 Mentioned you in their story"
            if (preview.startsWith("[relay-story-reply:")) {
                val body = preview.substringAfter(']', "").trim()
                val what = if (preview.startsWith("[relay-story-reply:note:")) "note" else "story"
                return if (body.isNotEmpty()) "Replied to your $what: $body" else "Replied to your $what"
            }
            val label = when (type) {
                "image" -> "\uD83D\uDCF7 Photo"
                "video" -> "\uD83C\uDFA5 Video"
                "sticker" -> "\uD83D\uDE0A Sticker"
                "once" -> "\u2460 View once"
                "voice" -> "\uD83C\uDFA4 Voice message"
                "location" -> "\uD83D\uDCCD Location"
                "gif" -> "\uD83C\uDFAC GIF"
                "meme" -> "\uD83D\uDE02 Meme"
                "file" -> "\uD83D\uDCC4 Document"
                else -> null
            }
            return when {
                label == null -> preview.ifBlank { "New message" }
                preview.isBlank() -> label
                else -> label.substringBefore(' ') + " " + preview
            }
        }
    }
}
