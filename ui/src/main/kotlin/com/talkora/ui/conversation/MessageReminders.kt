package com.talkora.ui.conversation

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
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
import com.talkora.core.contracts.LaunchExtras
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.ui.R
import com.talkora.ui.theme.TalkoraTheme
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
    private const val KEY = "list"
    private const val CHANNEL = "reminders"
    internal const val ACTION = "com.talkora.REMINDER"
    internal const val EXTRA_ID = "reminder"

    internal data class Reminder(val id: String, val conversation: String, val title: String, val preview: String, val at: Long)

    fun schedule(context: Context, conversation: String, message: String, title: String, preview: String, at: Long) {
        val reminder = Reminder("$conversation:$message", conversation, title.take(80), preview.take(200), at)
        save(context, load(context).filterNot { it.id == reminder.id } + reminder)
        arm(context, reminder)
    }

    /** After a restart or an app update, alarms are gone; reminders that came due meanwhile fire now. */
    fun restore(context: Context) {
        val now = System.currentTimeMillis()
        load(context).forEach { r -> if (r.at <= now) fire(context, r.id) else arm(context, r) }
    }

    internal fun fire(context: Context, id: String) {
        val reminders = load(context)
        val r = reminders.firstOrNull { it.id == id } ?: return
        save(context, reminders - r)
        val manager = NotificationManagerCompat.from(context)
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH).setName("Message reminders").build(),
        )
        val open = (context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent(Intent.ACTION_MAIN).setPackage(context.packageName))
            .putExtra(LaunchExtras.CONVERSATION_ID, r.conversation)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_talkora_mark)
            .setContentTitle("Reminder: ${r.title}")
            .setContentText(r.preview)
            .setStyle(NotificationCompat.BigTextStyle().bigText(r.preview))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, r.id.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
        runCatching { manager.notify("reminder:${r.id}", 7, notification) }
    }

    private fun arm(context: Context, r: Reminder) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, ReminderReceiver::class.java).setAction(ACTION).putExtra(EXTRA_ID, r.id)
        val pending = PendingIntent.getBroadcast(context, r.id.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // Inexact is fine for a reminder and needs no special permission; Android may deliver it a few minutes late.
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pending)
    }

    private fun load(context: Context): List<Reminder> = runCatching {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        val array = JSONArray(raw)
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            Reminder(o.getString("id"), o.getString("c"), o.optString("t"), o.optString("p"), o.getLong("at"))
        }
    }.getOrDefault(emptyList())

    private fun save(context: Context, list: List<Reminder>) {
        val array = JSONArray()
        list.forEach { r -> array.put(JSONObject().put("id", r.id).put("c", r.conversation).put("t", r.title).put("p", r.preview).put("at", r.at)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
    }
}

/** The alarm going off, or the phone restarting. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            MessageReminders.ACTION -> intent.getStringExtra(MessageReminders.EXTRA_ID)?.let { MessageReminders.fire(context, it) }
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> MessageReminders.restore(context)
        }
    }
}

/** What a reminder notification says about [message]. */
internal fun reminderPreview(message: Message): String = when (val c = message.content) {
    is MessageContent.Text -> c.text
    is MessageContent.Image -> c.caption.ifBlank { "Photo" }
    is MessageContent.Video -> c.caption.ifBlank { "Video" }
    is MessageContent.Voice -> "Voice message"
    is MessageContent.File -> c.media.fileName.ifBlank { "File" }
    is MessageContent.Location -> "Location"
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
