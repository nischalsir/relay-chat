package com.talkora.core.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.talkora.core.contracts.NotificationChannels
import com.talkora.core.contracts.Place
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Follows the phone while a live location is shared, with a notification that says so and can stop it. */
internal class LiveLocationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private var manager: LocationManager? = null
    private var last: Location? = null
    private var lastSent = 0L

    private val listener = LocationListener { location -> send(location) }

    private val tick = object : Runnable {
        override fun run() {
            val hub = hub
            if (hub == null) {
                stop()
                return
            }
            scope.launch {
                hub.expire()
                // Standing still sends no moves: say it again now and then, so they know it is still on.
                val here = last
                if (here != null && System.currentTimeMillis() - lastSent > STILL_MS) send(here)
            }
            main.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // Stop GPS updates immediately, then finish remote live_stop + persistence before stopping the service.
            wanted = false
            main.removeCallbacks(tick)
            manager?.let { m -> runCatching { m.removeUpdates(listener) } }
            manager = null
            scope.launch {
                try {
                    hub?.stopAll()
                } finally {
                    main.post { stop() }
                }
            }
            return START_NOT_STICKY
        }
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(NotificationChannels.LIVE_LOCATION, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName("Live location").build(),
        )
        try {
            ServiceCompat.startForeground(
                this, ID, notification(), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
        } catch (_: RuntimeException) {
            // No location permission, or Android would not let it start from where it was asked.
            running = false
            stopSelf(startId)
            return START_NOT_STICKY
        }
        running = true
        if (!wanted || hub == null) {
            stop()
            return START_NOT_STICKY
        }
        follow()
        main.removeCallbacks(tick)
        main.postDelayed(tick, TICK_MS)
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun follow() {
        if (manager != null) return
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return
        val m = getSystemService(LocationManager::class.java) ?: return
        manager = m
        val providers = if (Build.VERSION.SDK_INT >= 31 && runCatching { m.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false)) {
            listOf(LocationManager.FUSED_PROVIDER)
        } else {
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .filter { runCatching { m.isProviderEnabled(it) }.getOrDefault(false) }
        }
        providers.forEach { runCatching { m.requestLocationUpdates(it, MOVE_MS, MOVE_METERS, listener, Looper.getMainLooper()) } }
    }

    private fun send(location: Location) {
        val previous = last
        // The network fix is rougher than GPS: keep the better one when both come in together.
        if (previous != null && location.time - previous.time < 5_000 && location.accuracy > previous.accuracy) return
        last = location
        lastSent = System.currentTimeMillis()
        val hub = hub ?: return
        val place = Place(location.latitude, location.longitude, location.accuracy.toInt().takeIf { location.hasAccuracy() })
        scope.launch { hub.moved(place) }
    }

    private fun notification() = NotificationCompat.Builder(this, NotificationChannels.LIVE_LOCATION)
        .setSmallIcon(android.R.drawable.ic_menu_mylocation)
        .setContentTitle("Sharing your live location")
        .setContentText(hub?.endsAt?.let { "Until " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it)) } ?: "In Relay")
        .setOngoing(true)
        .setSilent(true)
        .setContentIntent(
            packageManager.getLaunchIntentForPackage(packageName)?.let {
                PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            },
        )
        .addAction(
            0, "Stop sharing",
            PendingIntent.getService(
                this, 1, Intent(this, LiveLocationService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        .build()

    private fun stop() {
        wanted = false
        running = false
        main.removeCallbacks(tick)
        manager?.let { m -> runCatching { m.removeUpdates(listener) } }
        manager = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTimeout(startId: Int, type: Int) = stop()

    override fun onDestroy() {
        wanted = false
        running = false
        main.removeCallbacks(tick)
        manager?.let { m -> runCatching { m.removeUpdates(listener) } }
        manager = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ID = 4107
        private const val ACTION_STOP = "com.talkora.live.STOP"
        private const val MOVE_MS = 15_000L
        private const val MOVE_METERS = 10f
        private const val TICK_MS = 30_000L
        private const val STILL_MS = 2 * 60_000L

        /** Set at startup; held weakly to avoid static context leak warnings while DataModule retains the singleton. */
        private var hubRef: java.lang.ref.WeakReference<LiveLocationHub>? = null
        var hub: LiveLocationHub?
            get() = hubRef?.get()
            set(value) { hubRef = value?.let { java.lang.ref.WeakReference(it) } }
        @Volatile private var wanted = false
        @Volatile private var running = false

        fun start(context: Context) {
            if (wanted && running) return
            wanted = true
            runCatching { ContextCompat.startForegroundService(context, Intent(context, LiveLocationService::class.java)) }
                .onFailure { wanted = false }
        }

        fun stop(context: Context) {
            if (!wanted) return
            wanted = false
            if (running) context.stopService(Intent(context, LiveLocationService::class.java))
        }
    }
}
