package com.talkora.core.calling

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.talkora.core.contracts.CallId
import com.talkora.core.contracts.GroupCallManager
import com.talkora.core.contracts.GroupCallPhase
import com.talkora.core.contracts.GroupCallState
import com.talkora.core.contracts.LaunchExtras
import com.talkora.core.contracts.NotificationChannels
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The group call's notifications. The channels are made by [AndroidCallPlatform]. */
internal class AndroidGroupCallPlatform(private val context: Context) : GroupCallPlatform {
    private val notifications = NotificationManagerCompat.from(context)

    override val visible: Flow<Boolean> = ProcessLifecycleOwner.get().lifecycle.currentStateFlow
        .map { it.isAtLeast(Lifecycle.State.STARTED) }

    override fun missingPermission(): String? =
        Manifest.permission.RECORD_AUDIO.takeIf { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    override fun showRinging(call: GroupCallState) {
        val open = open(call.id, join = false)
        val notification = NotificationCompat.Builder(context, NotificationChannels.CALLS_INCOMING)
            .setSmallIcon(R.drawable.ic_call)
            .setContentTitle(call.title.ifBlank { "Group call" })
            .setContentText("Group call")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setContentIntent(open)
            .setStyle(
                NotificationCompat.CallStyle.forIncomingCall(
                    person(call), action(call.id, GroupCallActionReceiver.DECLINE), open(call.id, join = true),
                ),
            )
            .setFullScreenIntent(open, true)
            .setOngoing(true)
            .build()
        if (!CallService.show(context, notification, false, ringing = true)) post(RINGING, notification)
    }

    override fun showOngoing(call: GroupCallState) {
        val count = call.inCall.size
        val notification = NotificationCompat.Builder(context, NotificationChannels.CALLS_ONGOING)
            .setSmallIcon(R.drawable.ic_call)
            .setContentTitle(call.title.ifBlank { "Group call" })
            .setContentText(
                when {
                    call.phase == GroupCallPhase.JOINING -> "Joining"
                    count == 0 -> "Waiting for others"
                    count == 1 -> "You and 1 other"
                    else -> "You and $count others"
                },
            )
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open(call.id, join = false))
            .setStyle(NotificationCompat.CallStyle.forOngoingCall(person(call), action(call.id, GroupCallActionReceiver.LEAVE)))
            .setOngoing(true)
            .apply {
                call.connectedAt?.let {
                    setUsesChronometer(true)
                    setShowWhen(true)
                    setWhen(it.toEpochMilli())
                }
            }
            .build()
        notifications.cancel(RINGING)
        CallService.show(context, notification, withVideo = call.cameraOn, ringing = false)
    }

    override fun clear() {
        notifications.cancel(RINGING)
        CallService.hide(context)
    }

    @SuppressLint("MissingPermission") // Without it nothing is shown, which is what was chosen.
    private fun post(id: Int, notification: android.app.Notification) = notifications.notify(id, notification)

    private fun person(call: GroupCallState) = Person.Builder().setName(call.title.ifBlank { "Group call" }).setImportant(true).build()

    private fun open(id: CallId, join: Boolean): PendingIntent {
        val intent = Intent(Intent.ACTION_MAIN)
            .setComponent(ComponentName(context.packageName, INTERNAL_LAUNCHER))
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(LaunchExtras.GROUP_CALL_ID, id.value)
            .putExtra(LaunchExtras.ANSWER, join)
        return PendingIntent.getActivity(context, if (join) 11 else 10, intent, FLAGS)
    }

    private fun action(id: CallId, name: String): PendingIntent = PendingIntent.getBroadcast(
        context, 12, Intent(context, GroupCallActionReceiver::class.java).setAction(name).putExtra(LaunchExtras.GROUP_CALL_ID, id.value), FLAGS,
    )

    private companion object {
        // Distinct from UploadService.ID / StoryUploads.PROGRESS_ID (4103) and CallService.ID (4102).
        const val RINGING = 4105
        const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        const val INTERNAL_LAUNCHER = "com.talkora.app.InternalLauncher"
    }
}

/** Decline and leave, from the notification. */
@AndroidEntryPoint
internal class GroupCallActionReceiver : BroadcastReceiver() {
    @Inject lateinit var calls: GroupCallManager

    override fun onReceive(context: Context, intent: Intent) {
        val id = CallId(intent.getStringExtra(LaunchExtras.GROUP_CALL_ID) ?: return)
        val waiting = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                if (intent.action == DECLINE) calls.decline(id) else calls.leave()
            } finally {
                waiting.finish()
            }
        }
    }

    companion object {
        const val DECLINE = "com.talkora.calls.group.DECLINE"
        const val LEAVE = "com.talkora.calls.group.LEAVE"
    }
}
