package com.talkora.core.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit

@EntryPoint
@InstallIn(SingletonComponent::class)
interface HeartbeatEntry {
    fun sync(): PushSync
}

/**
 * With the app closed, this phone tells the server it is still here every [PULSE_MINUTES] minutes, but only while it
 * has internet: each run queues the next one. The server keeps it online for a little longer than that, so friends see
 * it go offline within minutes of its internet going off. A 15-minute periodic job restarts the chain if Android
 * ever drops it.
 */
class PresenceHeartbeatWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val signedIn = EntryPointAccessors.fromApplication(applicationContext, HeartbeatEntry::class.java)
            .sync().heartbeatIfSignedIn()
        if (signedIn) {
            pulse(applicationContext, ExistingWorkPolicy.REPLACE)
        } else {
            cancel(applicationContext)
        }
        return Result.success()
    }

    companion object {
        private const val NAME = "presence-heartbeat"
        private const val PULSE = "presence-pulse"
        private const val PULSE_MINUTES = 1L
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<PresenceHeartbeatWorker>(15, TimeUnit.MINUTES)
                .setConstraints(online)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
            pulse(context, ExistingWorkPolicy.KEEP)
        }

        fun cancel(context: Context) {
            val manager = WorkManager.getInstance(context)
            manager.cancelUniqueWork(PULSE)
            manager.cancelUniqueWork(NAME)
        }

        private fun pulse(context: Context, policy: ExistingWorkPolicy) {
            val next = OneTimeWorkRequestBuilder<PresenceHeartbeatWorker>()
                .setInitialDelay(PULSE_MINUTES, TimeUnit.MINUTES)
                .setConstraints(online)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(PULSE, policy, next)
        }
    }
}

/** A last seen this recent counts as online: a little over one heartbeat (the server decides it the same way). */
internal const val ONLINE_WINDOW_MS = 2 * 60_000L
