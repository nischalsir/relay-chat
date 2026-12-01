package com.talkora.core.notifications

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.talkora.core.contracts.LaunchExtras
import com.talkora.core.contracts.NotificationChannels

/** One notification per chat, holding its unread messages. */
internal class MessageNotifications(private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)
    private val system = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannelsCompat(
            listOf(
                NotificationChannelCompat.Builder(NotificationChannels.MESSAGES, NotificationManagerCompat.IMPORTANCE_HIGH)
                    .setName("Messages").setVibrationEnabled(true).build(),
                NotificationChannelCompat.Builder(NotificationChannels.CALLS_MISSED, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                    .setName("Missed calls").build(),
            ),
        )
    }

    data class Incoming(
        val conversationId: String, val messageId: String, val senderId: String, val senderName: String,
        val text: String, val sentAt: Long, val picture: Bitmap? = null,
        /** Someone new: there is nothing to reply to before accepting. */
        val request: Boolean = false,
    )

    @Synchronized
    fun add(message: Incoming) {
        val old = styleOf(message.conversationId)
        // Pushes may be repeated.
        if (old?.messages?.any { it.extras.getString(MESSAGE) == message.messageId } == true) return
        val icon = message.picture?.let(IconCompat::createWithBitmap)
        val sender = Person.Builder().setKey(message.senderId).setName(message.senderName.ifBlank { "Talkora" }).setIcon(icon).build()
        if (!message.request) remember(message.conversationId, sender)
        val style = copyOf(old)
        style.addMessage(
            NotificationCompat.MessagingStyle.Message(message.text, message.sentAt, sender)
                .apply { extras.putString(MESSAGE, message.messageId) },
        )
        show(message.conversationId, style, message.messageId, quiet = false, message.picture, message.request)
    }

    /** An answer typed in the notification. */
    @Synchronized
    fun addReply(conversationId: String, text: String, lastMessage: String) {
        val style = copyOf(styleOf(conversationId))
        style.addMessage(NotificationCompat.MessagingStyle.Message(text, System.currentTimeMillis(), null as Person?))
        show(conversationId, style, lastMessage, quiet = true)
    }

    @Synchronized
    fun remove(conversationId: String, messageId: String) {
        val old = styleOf(conversationId) ?: return
        val kept = old.messages.filter { it.extras.getString(MESSAGE) != messageId }
        if (kept.size == old.messages.size) return
        val last = kept.lastOrNull { it.extras.containsKey(MESSAGE) }?.extras?.getString(MESSAGE)
        if (last == null) return clear(conversationId)
        val style = NotificationCompat.MessagingStyle(me())
        kept.forEach(style::addMessage)
        show(conversationId, style, last, quiet = true)
    }

    fun clear(conversationId: String) = manager.cancel(conversationId, ID)

    /** Part of signing out. */
    fun clearAll() {
        manager.cancelAll()
        runCatching {
            ShortcutManagerCompat.removeLongLivedShortcuts(context, ShortcutManagerCompat.getDynamicShortcuts(context).map { it.id })
            ShortcutManagerCompat.removeAllDynamicShortcuts(context)
        }
    }

    @SuppressLint("MissingPermission")
    fun missedCall(callId: String, conversationId: String, name: String, video: Boolean, picture: Bitmap?) {
        val notification = NotificationCompat.Builder(context, NotificationChannels.CALLS_MISSED)
            .setSmallIcon(R.drawable.ic_message)
            .setContentTitle(name.ifBlank { "Talkora" })
            .setContentText(if (video) "Missed video call" else "Missed call")
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setContentIntent(open(conversationId))
            .setOnlyAlertOnce(true)
            .apply { picture?.let(::setLargeIcon) }
            .setAutoCancel(true)
            .build()
        manager.notify(callId.hashCode(), notification)
    }

    private fun styleOf(conversationId: String): NotificationCompat.MessagingStyle? =
        system.activeNotifications.firstOrNull { it.tag == conversationId && it.id == ID }
            ?.let { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(it.notification) }

    private fun copyOf(old: NotificationCompat.MessagingStyle?) = NotificationCompat.MessagingStyle(me()).also { style ->
        old?.messages?.takeLast(MAX_LINES - 1)?.forEach(style::addMessage)
    }

    private fun me() = Person.Builder().setName("You").setKey("me").build()

    @SuppressLint("MissingPermission") // Without it nothing is shown, which is what was chosen.
    private fun show(
        conversationId: String, style: NotificationCompat.MessagingStyle, lastMessage: String, quiet: Boolean,
        picture: Bitmap? = null, request: Boolean = false,
    ) {
        val reply = NotificationCompat.Action.Builder(
            R.drawable.ic_message, "Reply", action(MessageActionReceiver.REPLY, conversationId, lastMessage, mutable = true),
        )
            .addRemoteInput(RemoteInput.Builder(MessageActionReceiver.TEXT).setLabel("Reply").build())
            .setAllowGeneratedReplies(true)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .build()
        val read = NotificationCompat.Action.Builder(
            R.drawable.ic_message, "Mark as read", action(MessageActionReceiver.READ, conversationId, lastMessage, mutable = false),
        )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()
        val hidden = NotificationCompat.Builder(context, NotificationChannels.MESSAGES)
            .setSmallIcon(R.drawable.ic_message).setContentTitle("Talkora").setContentText("New message").build()
        val notification: Notification = NotificationCompat.Builder(context, NotificationChannels.MESSAGES)
            .setSmallIcon(R.drawable.ic_message)
            .setColor(0xFF0A84FF.toInt())
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            // On a locked phone set to hide private content, the words stay hidden.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden)
            .setContentIntent(open(conversationId))
            .setAutoCancel(true)
            .setSilent(quiet)
            .apply {
                picture?.let(::setLargeIcon)
                if (!request) {
                    setShortcutId(conversationId)
                    setLocusId(LocusIdCompat(conversationId))
                    addAction(reply)
                    addAction(read)
                }
            }
            .build()
        manager.notify(conversationId, ID, notification)
    }

    /** Android shows a chat with its picture, and groups it with other conversations, only if it knows it as one. */
    private fun remember(conversationId: String, person: Person) {
        val shortcut = ShortcutInfoCompat.Builder(context, conversationId)
            .setShortLabel(person.name ?: "Talkora")
            .setLongLived(true)
            .setPerson(person)
            .setLocusId(LocusIdCompat(conversationId))
            .setIntent(openIntent(conversationId).setAction(Intent.ACTION_VIEW))
            .apply { person.icon?.let(::setIcon) }
            .build()
        runCatching { ShortcutManagerCompat.pushDynamicShortcut(context, shortcut) }
    }

    private fun openIntent(conversationId: String): Intent =
        checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
            .putExtra(LaunchExtras.CONVERSATION_ID, conversationId)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun open(conversationId: String): PendingIntent {
        val intent = openIntent(conversationId)
        return PendingIntent.getActivity(context, conversationId.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun action(name: String, conversationId: String, message: String, mutable: Boolean): PendingIntent {
        val intent = Intent(context, MessageActionReceiver::class.java).setAction(name)
            .putExtra(MessageActionReceiver.CONVERSATION, conversationId)
            .putExtra(MessageActionReceiver.MESSAGE, message)
        // The typed answer is put into the intent by the system, so this one must be changeable.
        val kind = if (mutable && android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE
        else if (mutable) 0 else PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, conversationId.hashCode(), intent, kind or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    companion object {
        const val ID = 1
        private const val MESSAGE = "messageId"
        private const val MAX_LINES = 8

        /** What to say about a message. An empty [type] means previews are switched off. */
        fun describe(type: String?, preview: String): String {
            val label = when (type) {
                "image" -> "\uD83D\uDCF7 Photo"
                "video" -> "\uD83C\uDFA5 Video"
                "sticker" -> "\uD83D\uDE0A Sticker"
                "once" -> "\u2460 View once"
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
