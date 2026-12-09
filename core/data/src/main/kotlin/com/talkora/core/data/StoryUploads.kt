package com.talkora.core.data

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.talkora.core.contracts.NotificationChannels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A story goes up in the background; the phone's notification shows how far it has got, then that it is up.
 * Nothing is shown on the page itself.
 */
internal class StoryUploads(
    private val context: Context,
    private val dao: ChatDao,
    private val outbox: MediaOutbox,
    private val scope: CoroutineScope,
) {
    fun track(messageIds: List<String>, closeFriends: Boolean) {
        if (messageIds.isEmpty()) return
        val notifications = NotificationManagerCompat.from(context)
        notifications.createNotificationChannel(
            NotificationChannelCompat.Builder(NotificationChannels.UPLOADS, NotificationManagerCompat.IMPORTANCE_LOW).setName("Sending").build(),
        )
        scope.launch {
            val ids = messageIds.toSet()
            // Watch the progress until every part of the story has been stored, has failed, or was taken back.
            val states = combine(
                dao.observeMessages(ids.toList()).map { rows -> ids.associateWith { id -> rows.firstOrNull { it.id == id }?.state } },
                outbox.progress.map { all -> ids.mapNotNull { all[it] } },
            ) { state, progress -> state to progress }
            var lastPercent = -1
            val end = withTimeoutOrNull(6 * 60 * 60_000L) {
                states.map { (state, progress) ->
                    val pending = state.values.count { it == MessageRow.SENDING || it == MessageRow.PREPARING }
                    if (pending > 0) {
                        // Parts already sent count as whole.
                        val done = state.values.count { it == MessageRow.STORED } + progress.sum()
                        val percent = ((done / ids.size) * 100).toInt().coerceIn(0, 99)
                        if (percent != lastPercent) {
                            lastPercent = percent
                            current = percent
                            show(progressNotification(context, percent))
                        }
                        null
                    } else state.values
                }.distinctUntilChanged().first { it != null }
            }
            current = null
            notifications.cancel(PROGRESS_ID)
            when {
                end == null -> Unit
                end.all { it == null } -> Unit // Taken back before it went up.
                end.any { it == MessageRow.FAILED } -> show(finished("Your story didn't upload", "Open Relay to try again."), DONE_ID)
                else -> show(
                    finished("Story uploaded", if (closeFriends) "Close Friends can see it for 24 hours." else "Friends can see it for 24 hours."),
                    DONE_ID,
                )
            }
        }
    }

    private fun finished(title: String, text: String) = NotificationCompat.Builder(context, NotificationChannels.UPLOADS)
        .setSmallIcon(android.R.drawable.stat_sys_upload_done)
        .setContentTitle(title)
        .setContentText(text)
        .setAutoCancel(true)
        .setTimeoutAfter(15_000)
        .setContentIntent(opener(context))
        .build()

    @SuppressLint("MissingPermission")
    private fun show(notification: android.app.Notification, id: Int = PROGRESS_ID) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        runCatching { manager.notify(id, notification) }
    }

    companion object {
        /** The upload service's own notification: while a story is going up, it shows the story's progress. */
        const val PROGRESS_ID = 4103
        private const val DONE_ID = 4104

        /** How far the story going up has got, or null when none is. */
        @Volatile var current: Int? = null
            private set

        private fun opener(context: Context) = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            android.app.PendingIntent.getActivity(
                context, 0, it, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        fun progressNotification(context: Context, percent: Int): android.app.Notification =
            NotificationCompat.Builder(context, NotificationChannels.UPLOADS)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentTitle("Uploading story")
                .setContentText("$percent%")
                .setProgress(100, percent, false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setContentIntent(opener(context))
                .build()
    }
}
