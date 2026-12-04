package com.talkora.core.calling

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.talkora.core.contracts.CallId
import com.talkora.core.contracts.CallManager
import com.talkora.core.contracts.CallPhase
import com.talkora.core.contracts.CallState
import com.talkora.core.contracts.LaunchExtras
import com.talkora.core.contracts.NotificationChannels
import com.talkora.core.data.Avatars
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

internal class AndroidCallPlatform(
    private val context: Context,
    private val avatars: Avatars,
    private val scope: CoroutineScope,
) : CallPlatform {
    /** The current call's picture, once loaded. */
    private var picture: Pair<CallId, Bitmap>? = null

    @Volatile private var showing: CallId? = null
    @Volatile private var ongoing = false
    private val notifications = NotificationManagerCompat.from(context)

    override val visible: Flow<Boolean> = ProcessLifecycleOwner.get().lifecycle.currentStateFlow
        .map { it.isAtLeast(Lifecycle.State.STARTED) }

    init {
        fun channel(id: String, importance: Int, name: String, quiet: Boolean) =
            NotificationChannelCompat.Builder(id, importance).setName(name).apply {
                // The call rings by itself; a second sound would overlap it.
                if (quiet) setSound(null, null)
            }.build()
        notifications.createNotificationChannelsCompat(
            listOf(
                channel(NotificationChannels.CALLS_INCOMING, NotificationManagerCompat.IMPORTANCE_MAX, "Incoming calls", true),
                channel(NotificationChannels.CALLS_ONGOING, NotificationManagerCompat.IMPORTANCE_LOW, "Current call", true),
                channel(NotificationChannels.CALLS_MISSED, NotificationManagerCompat.IMPORTANCE_DEFAULT, "Missed calls", false),
            ),
        )
    }

    override fun missingPermission(video: Boolean): String? =
        listOfNotNull(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA.takeIf { video })
            .firstOrNull { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    /** Shows at once, then again with the picture. */
    private fun withPicture(call: CallState, again: (CallState) -> Unit) {
        showing = call.id
        if (picture?.first == call.id) return
        scope.launch {
            val loaded = avatars.round(call.peer.photo?.path) ?: return@launch
            picture = call.id to loaded
            if (showing == call.id) again(call)
        }
    }

    override fun show(call: CallState) {
        ongoing = true
        withPicture(call) { if (ongoing) show(it) }
        val notification = base(call, NotificationChannels.CALLS_ONGOING)
            .setContentText(if (call.connectedAt == null) "Calling" else if (call.video) "Video call" else "Audio call")
            .setStyle(NotificationCompat.CallStyle.forOngoingCall(person(call), action(call.id, CallActionReceiver.END)))
            .setOngoing(true)
            .apply {
                call.connectedAt?.let {
                    setUsesChronometer(true)
                    setShowWhen(true)
                    setWhen(it.toEpochMilli())
                }
            }
            .build()
        notifications.cancel(INCOMING)
        CallService.show(context, notification, call.video, ringing = false, withScreenShare = call.screenSharing)
    }

    override fun showIncoming(call: CallState) {
        ongoing = false
        withPicture(call) { if (!ongoing) showIncoming(it) }
        val open = open(call.id, answer = false)
        val notification = base(call, NotificationChannels.CALLS_INCOMING)
            .setContentText(if (call.video) "Incoming video call" else "Incoming audio call")
            .setStyle(
                NotificationCompat.CallStyle.forIncomingCall(
                    person(call), action(call.id, CallActionReceiver.DECLINE), open(call.id, answer = true),
                ).setIsVideo(call.video),
            )
            // Locked: the call fills the screen. In use: it comes down from the top.
            .setFullScreenIntent(open, true)
            .setOngoing(true)
            .build()
        // As a service the phone may not pause the ringing. A call push allows starting one.
        if (!CallService.show(context, notification, call.video, ringing = true)) post(INCOMING, notification)
    }

    override suspend fun awaitScreenShareReady() {
        CallService.awaitScreenShareReady()
    }

    override fun showMissed(call: CallState) {
        showing = null
        val launch = (context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent(Intent.ACTION_MAIN).setPackage(context.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val openApp = PendingIntent.getActivity(context, ("missed:" + call.id.value).hashCode(), launch, FLAGS)
        val notification = NotificationCompat.Builder(context, NotificationChannels.CALLS_MISSED)
            .setSmallIcon(R.drawable.ic_call)
            .setContentTitle(call.peer.displayName)
            .setContentText(if (call.video) "Missed video call" else "Missed call")
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .apply { picture?.takeIf { it.first == call.id }?.second?.let(::setLargeIcon) }
            .build()
        notifications.cancel(INCOMING)
        post(call.id.value.hashCode(), notification)
    }

    override fun clear() {
        showing = null
        notifications.cancel(INCOMING)
        CallService.hide(context)
    }

    @SuppressLint("MissingPermission") // Without it nothing is shown, which is what was chosen.
    private fun post(id: Int, notification: Notification) = notifications.notify(id, notification)

    private fun base(call: CallState, channel: String) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_call)
        .setContentTitle(call.peer.displayName)
        .setCategory(NotificationCompat.CATEGORY_CALL)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setPriority(NotificationCompat.PRIORITY_MAX)
        .setContentIntent(open(call.id, answer = false))

    private fun person(call: CallState) = Person.Builder().setName(call.peer.displayName.ifBlank { "Relay" }).setImportant(true)
        .setIcon(picture?.takeIf { it.first == call.id }?.second?.let(IconCompat::createWithBitmap)).build()

    private fun open(id: CallId, answer: Boolean): PendingIntent {
        val intent = (context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent(Intent.ACTION_MAIN).setPackage(context.packageName))
            .putExtra(LaunchExtras.CALL_ID, id.value)
            .putExtra(LaunchExtras.ANSWER, answer)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, if (answer) 1 else 0, intent, FLAGS)
    }

    private fun action(id: CallId, name: String): PendingIntent = PendingIntent.getBroadcast(
        context, 2, Intent(context, CallActionReceiver::class.java).setAction(name).putExtra(LaunchExtras.CALL_ID, id.value), FLAGS,
    )

    private companion object {
        const val INCOMING = 4101
        const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }
}

/** Decline and hang up, from the notification. */
@AndroidEntryPoint
internal class CallActionReceiver : BroadcastReceiver() {
    @Inject lateinit var calls: CallManager

    override fun onReceive(context: Context, intent: Intent) {
        val id = CallId(intent.getStringExtra(LaunchExtras.CALL_ID) ?: return)
        val waiting = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                if (calls.current.value?.phase == CallPhase.INCOMING_RINGING) calls.decline(id) else calls.end(id)
            } finally {
                waiting.finish()
            }
        }
    }

    companion object {
        const val DECLINE = "com.talkora.call.DECLINE"
        const val END = "com.talkora.call.END"
    }
}

/** Keeps a call alive, with its microphone and camera, while the app is not on screen. */
internal class CallService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        synchronized(lock) {
            val next = notification
            // Android insists on seeing the notification even if the call ended meanwhile.
            val shown = next ?: NotificationCompat.Builder(this, NotificationChannels.CALLS_ONGOING)
                .setSmallIcon(R.drawable.ic_call).build()
            var types = 0
            if (Build.VERSION.SDK_INT >= 29 && ringing) {
                types = ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
            } else if (Build.VERSION.SDK_INT >= 30) {
                types = ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
                val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                if (mic) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                val camera = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                if (video && camera) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                if (screenSharing) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else if (Build.VERSION.SDK_INT >= 29) {
                types = ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
                if (screenSharing) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            var foregroundOk = false
            try {
                ServiceCompat.startForeground(this, ID, shown, types)
                started = true
                foregroundOk = true
            } catch (_: RuntimeException) {
                started = false
                stopSelf() // Started while not on screen. The call goes on for as long as Android lets it.
            }
            if (screenSharing) screenShareReady.complete(foregroundOk)
            if (next == null && foregroundOk) end()
        }
        return START_NOT_STICKY
    }

    private fun end() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        synchronized(lock) {
            started = false
        }
    }

    companion object {
        private const val ID = 4102
        private val lock = Any()
        private var notification: Notification? = null
        private var video = false
        private var ringing = false
        private var screenSharing = false
        private var started = false
        @Volatile private var screenShareReady = kotlinx.coroutines.CompletableDeferred(false)

        suspend fun awaitScreenShareReady(timeoutMs: Long = 1_500L): Boolean =
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { screenShareReady.await() } ?: false

        /** False if Android does not allow it now. */
        fun show(
            context: Context,
            next: Notification,
            withVideo: Boolean,
            ringing: Boolean,
            withScreenShare: Boolean = false,
        ): Boolean = synchronized(lock) {
            notification = next
            video = withVideo
            this.ringing = ringing
            val wantShare = withScreenShare && !ringing
            if (wantShare && !screenSharing) {
                screenShareReady = kotlinx.coroutines.CompletableDeferred()
            }
            screenSharing = wantShare
            try {
                ContextCompat.startForegroundService(context, Intent(context, CallService::class.java))
                true
            } catch (_: RuntimeException) {
                if (wantShare) screenShareReady.complete(false)
                false
            }
        }

        fun hide(context: Context) = synchronized(lock) {
            notification = null
            // If it has not shown itself yet, it ends itself as soon as it has.
            if (started) context.stopService(Intent(context, CallService::class.java))
        }
    }
}
