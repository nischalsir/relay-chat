package com.talkora.core.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.android.EntryPointAccessors
import java.util.concurrent.TimeUnit

/**
 * Messages still waiting when the app is closed go out once there is a network. This never sends anything itself:
 * it starts the app's own sending lanes (by waking the engine) and waits until they have nothing left, so there is
 * only ever one sender.
 */
class SendPendingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sync = EntryPointAccessors.fromApplication(applicationContext, HeartbeatEntry::class.java).sync()
        return if (sync.drainOutbox(DRAIN_MS)) Result.success() else Result.retry()
    }

    companion object {
        private const val NAME = "send-pending"
        /** Under WorkManager's 10-minute limit for one run. */
        private const val DRAIN_MS = 9 * 60_000L

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<SendPendingWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, request)
        }
    }
}
