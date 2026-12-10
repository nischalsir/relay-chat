package com.talkora.core.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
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
 * With the app closed, this phone tells the server it is still here about every 15 minutes (Android's shortest
 * background period), but only while it has internet. Friends see it online for [ONLINE_WINDOW_MS] after that, so it
 * only goes offline once the internet does.
 */
class PresenceHeartbeatWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        EntryPointAccessors.fromApplication(applicationContext, HeartbeatEntry::class.java).sync().heartbeat()
        return Result.success()
    }

    companion object {
        private const val NAME = "presence-heartbeat"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<PresenceHeartbeatWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

/** A last seen this recent counts as online: a little over one heartbeat. */
internal const val ONLINE_WINDOW_MS = 20 * 60_000L
