package com.talkora.core.calling

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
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
    private val stateLock = Any()

    /** The current call's picture, once loaded. */
    @Volatile private var picture: Pair<CallId, Bitmap>? = null

    @Volatile private var showing: CallId? = null
    @Volatile private var ongoing = false
    private var latestCall: CallState? = null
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

    /** Loads the peer's picture asynchronously and re-posts using the latest state if the call is still active. */
    private fun loadPicture(id: CallId, path: String?) {
        scope.launch {
            val loaded = avatars.round(path) ?: return@launch
            synchronized(stateLock) {
                if (showing != id) return@launch
                picture = id to loaded
                val current = latestCall?.takeIf { it.id == id } ?: return@launch
                if (ongoing) postOngoingLocked(current) else postIncomingLocked(current)
            }
        }
    }

    private fun postOngoingLocked(call: CallState) {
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
        // Sharing the screen in a voice call doesn't use the camera; asking for the camera type then could make
        // Android refuse the whole service, screen capture included.
        val usesCamera = call.video && (call.cameraOn || !call.screenSharing)
        CallService.show(context, notification, usesCamera, ringing = false, withScreenShare = call.screenSharing)
    }

    private fun postIncomingLocked(call: CallState) {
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

    override fun show(call: CallState) {
        val needPicture = synchronized(stateLock) {
            ongoing = true
            showing = call.id
            latestCall = call
            postOngoingLocked(call)
            picture?.first != call.id
        }
        if (needPicture) loadPicture(call.id, call.peer.photo?.path)
    }

    override fun showIncoming(call: CallState) {
        val needPicture = synchronized(stateLock) {
            ongoing = false
            showing = call.id
            latestCall = call
            postIncomingLocked(call)
            picture?.first != call.id
        }
        if (needPicture) loadPicture(call.id, call.peer.photo?.path)
    }

    override suspend fun awaitScreenShareReady(): Boolean = CallService.awaitScreenShareReady()

    override fun showMissed(call: CallState) {
        val pic = synchronized(stateLock) {
            showing = null
            latestCall = null
            ongoing = false
            picture?.takeIf { it.first == call.id }?.second
        }
        val openApp = PendingIntent.getActivity(context, ("missed:" + call.id.value).hashCode(), launchIntent(), FLAGS)
        val publicVersion = NotificationCompat.Builder(context, NotificationChannels.CALLS_MISSED)
            .setSmallIcon(R.drawable.ic_call)
            .setContentTitle("Relay")
            .setContentText("Missed call")
            .build()
        val notification = NotificationCompat.Builder(context, NotificationChannels.CALLS_MISSED)
            .setSmallIcon(R.drawable.ic_call)
            .setContentTitle(call.peer.displayName)
            .setContentText(if (call.video) "Missed video call" else "Missed call")
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .apply { pic?.let(::setLargeIcon) }
            .build()
        notifications.cancel(INCOMING)
        post(call.id.value.hashCode(), notification)
    }

    override fun clear() {
        synchronized(stateLock) {
            showing = null
            latestCall = null
            ongoing = false
            notifications.cancel(INCOMING)
            CallService.hide(context)
        }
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

    private fun launchIntent(): Intent = Intent(Intent.ACTION_MAIN)
        .setComponent(ComponentName(context.packageName, INTERNAL_LAUNCHER))
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun open(id: CallId, answer: Boolean): PendingIntent {
        val intent = launchIntent()
            .putExtra(LaunchExtras.CALL_ID, id.value)
            .putExtra(LaunchExtras.ANSWER, answer)
        return PendingIntent.getActivity(context, if (answer) 1 else 0, intent, FLAGS)
    }

    private fun action(id: CallId, name: String): PendingIntent = PendingIntent.getBroadcast(
        context, 2, Intent(context, CallActionReceiver::class.java).setAction(name).putExtra(LaunchExtras.CALL_ID, id.value), FLAGS,
    )

    private companion object {
        const val INCOMING = 4101
        const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        const val INTERNAL_LAUNCHER = "com.talkora.app.InternalLauncher"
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
            val minimal = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL else 0
            var types = minimal
            if (next != null && !ringing) {
                if (Build.VERSION.SDK_INT >= 30) {
                    val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (mic) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    val camera = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                    if (video && camera) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                    if (screenSharing) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                } else if (Build.VERSION.SDK_INT >= 29) {
                    if (screenSharing) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                }
            }
            // Try the full set first. If Android refuses one type (often the camera or microphone from the background),
            // still try to keep the screen-capture type, then fall back to the bare call type so the service never
            // misses its startForeground deadline.
            val share = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
            val ladder = buildList {
                add(types)
                if (screenSharing && share != 0) {
                    val mic = types and (if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
                    add(minimal or mic or share)
                    add(minimal or share)
                }
                add(minimal)
                add(0)
            }.distinct()
            var used: Int? = null
            for (attempt in ladder) {
                val ok = try {
                    ServiceCompat.startForeground(this, ID, shown, attempt)
                    true
                } catch (e: RuntimeException) {
                    android.util.Log.w(TAG, "startForeground refused types=$attempt", e)
                    false
                }
                if (ok) {
                    used = attempt
                    break
                }
            }
            val foregroundOk = used != null
            val fullTypesOk = used != null && share != 0 && (used and share) == share
            started = foregroundOk
            if (!foregroundOk) stopSelf()
            if (screenSharing) {
                if (!fullTypesOk) android.util.Log.w(TAG, "screen share: service could not take the capture type")
                screenShareReady.complete(fullTypesOk)
            }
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
            if (screenSharing) android.util.Log.w(TAG, "call service stopped while sharing")
            started = false
        }
    }

    companion object {
        private const val ID = 4102
        private const val TAG = "RelayShare"
        private val lock = Any()
        private var notification: Notification? = null
        private var video = false
        private var ringing = false
        private var screenSharing = false
        private var started = false
        @Volatile private var screenShareReady = kotlinx.coroutines.CompletableDeferred(false)

        suspend fun awaitScreenShareReady(timeoutMs: Long = 4_000L): Boolean =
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
            if (screenSharing) android.util.Log.w(TAG, "call service asked to stop while sharing", Throwable("stop asked from"))
            notification = null
            // If it has not shown itself yet, it ends itself as soon as it has.
            if (started) context.stopService(Intent(context, CallService::class.java))
        }
    }
}
