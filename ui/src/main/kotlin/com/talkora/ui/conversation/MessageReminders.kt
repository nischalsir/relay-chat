package com.talkora.ui.conversation

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.talkora.core.contracts.LaunchExtras
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.ui.R
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.wallet.RelayGiftMessage
import com.talkora.ui.wallet.RelayStarSticker
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * "Remind me" on a message: a notification at the chosen time that opens the chat. Free for everyone, kept on
 * this phone only, and set again after the phone restarts.
 */
object MessageReminders {
    private const val PREFS = "message_reminders"
    private const val META_PREFS = "message_reminders_meta"
    private const val KEY_ACTIVE_USER = "active_user"
    private const val KEY = "list"
    private const val CHANNEL = "reminders"
    internal const val ACTION = "com.talkora.REMINDER"
    internal const val EXTRA_ID = "reminder"
    internal const val EXTRA_USER = "user"

    internal data class Reminder(
        val id: String,
        val conversation: String,
        val title: String,
        val preview: String,
        val at: Long,
        val userId: String,
    )

    private fun metaPrefs(context: Context) = context.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE)

    private fun activeUser(context: Context): String? =
        metaPrefs(context).getString(KEY_ACTIVE_USER, null)?.takeIf { it.isNotBlank() }

    private fun userPrefs(context: Context, userId: String) =
        context.getSharedPreferences("${PREFS}_$userId", Context.MODE_PRIVATE)

    /** Records which account is signed in so alarms only fire for the active user. */
    fun setActiveUser(context: Context, userId: String?) {
        val clean = userId?.takeIf { it.isNotBlank() }
        val prev = activeUser(context)
        if (prev != null && prev != clean) {
            cancelAlarms(context, prev)
        }
        val ed = metaPrefs(context).edit()
        if (clean == null) ed.remove(KEY_ACTIVE_USER) else ed.putString(KEY_ACTIVE_USER, clean)
        ed.apply()
        // Drop any legacy unscoped reminders so they can never fire cross-account.
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    /** Cancels pending alarms for the active user on sign-out and clears active user tracking. */
    fun onSignedOut(context: Context) {
        activeUser(context)?.let { uid ->
            cancelAlarms(context, uid)
            userPrefs(context, uid).edit().remove(KEY).apply()
        }
        setActiveUser(context, null)
    }

    fun schedule(
        context: Context,
        conversation: String,
        message: String,
        title: String,
        preview: String,
        at: Long,
        userId: String? = null,
    ) {
        val owner = userId?.takeIf { it.isNotBlank() } ?: activeUser(context) ?: return
        if (activeUser(context) != owner) {
            metaPrefs(context).edit().putString(KEY_ACTIVE_USER, owner).apply()
        }
        val reminder = Reminder("$conversation:$message", conversation, title.take(80), preview.take(200), at, owner)
        save(context, owner, load(context, owner).filterNot { it.id == reminder.id } + reminder)
        arm(context, reminder)
    }

    /** After a restart or an app update, alarms are gone; reminders that came due meanwhile fire now. */
    fun restore(context: Context, userId: String? = null) {
        val owner = userId?.takeIf { it.isNotBlank() } ?: activeUser(context) ?: return
        if (userId != null && userId.isNotBlank() && activeUser(context) != owner) {
            setActiveUser(context, owner)
        }
        val now = System.currentTimeMillis()
        load(context, owner).forEach { r -> if (r.at <= now) fire(context, r.id, owner) else arm(context, r) }
    }

    internal fun fire(context: Context, id: String, userId: String? = null) {
        val active = activeUser(context) ?: return
        if (userId != null && userId != active) return
        val reminders = load(context, active)
        val r = reminders.firstOrNull { it.id == id } ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            // Keep the reminder saved rather than silently dropping it when notification permission is denied.
            return
        }
        save(context, active, reminders - r)
        val locked = isChatLocked(context, r.conversation)
        val notifTitle = if (locked) "Message reminder" else "Reminder: ${r.title}"
        val notifText = if (locked) "You have a reminder in a locked chat." else r.preview
        val manager = NotificationManagerCompat.from(context)
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH).setName("Message reminders").build(),
        )
        val open = (context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent(Intent.ACTION_MAIN).setPackage(context.packageName))
            .putExtra(LaunchExtras.CONVERSATION_ID, r.conversation)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_talkora_mark)
            .setContentTitle(notifTitle)
            .setContentText(notifText)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    "${r.userId}:${r.id}".hashCode(),
                    open,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        if (!locked) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(notifText))
        }
        runCatching { manager.notify("reminder:${r.userId}:${r.id}", 7, builder.build()) }
    }

    private fun isChatLocked(context: Context, conversationId: String): Boolean {
        val slot = context.getSharedPreferences("account_vault", Context.MODE_PRIVATE)
            .getString("active_slot", "default").orEmpty()
        val prefsName = if (slot.isBlank() || slot == "default") "locks" else "locks_$slot"
        val locked = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            .getStringSet("chats", emptySet()).orEmpty()
        return conversationId in locked
    }

    private fun arm(context: Context, r: Reminder) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, ReminderReceiver::class.java)
            .setAction(ACTION)
            .putExtra(EXTRA_ID, r.id)
            .putExtra(EXTRA_USER, r.userId)
        val pending = PendingIntent.getBroadcast(
            context,
            "${r.userId}:${r.id}".hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // Inexact is fine for a reminder and needs no special permission; Android may deliver it a few minutes late.
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pending)
    }

    private fun cancelAlarms(context: Context, userId: String) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        load(context, userId).forEach { r ->
            val intent = Intent(context, ReminderReceiver::class.java)
                .setAction(ACTION)
                .putExtra(EXTRA_ID, r.id)
                .putExtra(EXTRA_USER, r.userId)
            val pending = PendingIntent.getBroadcast(
                context,
                "${r.userId}:${r.id}".hashCode(),
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
            )
            if (pending != null) {
                alarms.cancel(pending)
                pending.cancel()
            }
        }
    }

    private fun load(context: Context, userId: String): List<Reminder> = runCatching {
        val raw = userPrefs(context, userId).getString(KEY, null) ?: return emptyList()
        val array = JSONArray(raw)
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            Reminder(
                id = o.getString("id"),
                conversation = o.getString("c"),
                title = o.optString("t"),
                preview = o.optString("p"),
                at = o.getLong("at"),
                userId = o.optString("u").ifBlank { userId },
            )
        }
    }.getOrDefault(emptyList())

    private fun save(context: Context, userId: String, list: List<Reminder>) {
        val array = JSONArray()
        list.forEach { r ->
            array.put(
                JSONObject()
                    .put("id", r.id)
                    .put("c", r.conversation)
                    .put("t", r.title)
                    .put("p", r.preview)
                    .put("at", r.at)
                    .put("u", r.userId),
            )
        }
        userPrefs(context, userId).edit().putString(KEY, array.toString()).apply()
    }
}

/** The alarm going off, or the phone restarting. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            MessageReminders.ACTION -> {
                val id = intent.getStringExtra(MessageReminders.EXTRA_ID) ?: return
                val userId = intent.getStringExtra(MessageReminders.EXTRA_USER)
                MessageReminders.fire(context, id, userId)
            }
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> MessageReminders.restore(context)
        }
    }
}

/** What a reminder notification says about [message]. */
internal fun reminderPreview(message: Message): String = when (val c = message.content) {
    is MessageContent.Text -> {
        val clean = MessageEffect.strip(c.text)
        RelayGiftMessage.previewSummary(clean)
            ?: RelayStarSticker.previewSummary(clean)
            ?: RelayPoll.summaryOf(clean)
            ?: StoryReplyCodec.previewSummary(clean)
            ?: clean
    }
    is MessageContent.Image -> StoryReplyCodec.previewSummary(c.caption)
        ?: StoryReplyCodec.displayBody(c.caption).ifBlank { "Photo" }
    is MessageContent.Video -> c.caption.ifBlank { "Video" }
    is MessageContent.Voice -> "Voice message"
    is MessageContent.File -> c.media.fileName.ifBlank { "File" }
    is MessageContent.Location -> "Location"
    is MessageContent.Gif -> "GIF"
    else -> "Message"
}

/** Pick when: soon, later today, or tomorrow morning. */
@Composable
internal fun RemindMeDialog(onPick: (Long, String) -> Unit, onDismiss: () -> Unit) {
    val colors = TalkoraTheme.colors
    val choices = remember {
        val zone = ZoneId.systemDefault()
        val now = ZonedDateTime.now(zone)
        val evening = ZonedDateTime.of(LocalDate.now(zone), LocalTime.of(20, 0), zone)
        val tomorrow = ZonedDateTime.of(LocalDate.now(zone).plusDays(1), LocalTime.of(9, 0), zone)
        buildList {
            add("In 20 minutes" to now.plusMinutes(20))
            add("In 1 hour" to now.plusHours(1))
            add("In 3 hours" to now.plusHours(3))
            if (evening.isAfter(now.plusMinutes(30))) add("This evening, 8 PM" to evening)
            add("Tomorrow, 9 AM" to tomorrow)
        }.map { (label, at) -> label to at.toInstant().toEpochMilli() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        title = { Text("Remind me", color = colors.textPrimary) },
        text = {
            Column {
                choices.forEach { (label, at) ->
                    Surface(
                        onClick = { onPick(at, label) },
                        shape = RoundedCornerShape(12.dp),
                        color = colors.surfaceElevated,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(label, color = colors.textPrimary, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = colors.textSecondary) } },
    )
}
