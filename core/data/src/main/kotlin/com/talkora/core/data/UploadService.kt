package com.talkora.core.data

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.talkora.core.contracts.NotificationChannels

/** Keeps the app alive while photos and videos are still on their way. Ends by itself when they are sent. */
internal class UploadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(NotificationChannels.UPLOADS, NotificationManagerCompat.IMPORTANCE_LOW).setName("Sending").build(),
        )
        // A story going up shows its own progress here.
        val shown = StoryUploads.current?.let { StoryUploads.progressNotification(this, it) } ?: NotificationCompat.Builder(this, NotificationChannels.UPLOADS)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Sending photos and videos")
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setSilent(true)
            .build()
        try {
            ServiceCompat.startForeground(
                this, ID, shown, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        } catch (_: RuntimeException) {
            running = false
            stopSelf(startId)
            return START_NOT_STICKY
        }
        running = true
        // Sending may have finished before Android got here: only now, with the notification up, may it stop.
        if (!wanted) stop(startId)
        return START_NOT_STICKY
    }

    private fun stop(startId: Int? = null) {
        wanted = false
        running = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (startId != null) stopSelf(startId) else stopSelf()
    }

    override fun onTimeout(startId: Int, type: Int) = stop()

    override fun onDestroy() {
        wanted = false
        running = false
        super.onDestroy()
    }

    companion object {
        private const val ID = 4103
        @Volatile private var wanted = false
        /** Its notification is up. Before that, stopping it makes Android close the whole app. */
        @Volatile private var running = false

        fun start(context: Context) {
            if (wanted) return
            wanted = true
            runCatching { ContextCompat.startForegroundService(context, Intent(context, UploadService::class.java)) }
                .onFailure { wanted = false }
        }

        fun stop(context: Context) {
            if (!wanted) return
            wanted = false
            // Not yet running: it stops itself as soon as it starts (see onStartCommand).
            if (running) context.stopService(Intent(context, UploadService::class.java))
        }
    }
}
