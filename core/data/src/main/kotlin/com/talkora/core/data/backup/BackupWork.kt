package com.talkora.core.data.backup

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AutoBackup
import com.talkora.core.contracts.BackupFrequency
import com.talkora.core.contracts.ChatBackups
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit

@EntryPoint
@InstallIn(SingletonComponent::class)
interface BackupEntry {
    fun backups(): ChatBackups
}

/** The daily backup. Tried again later when the network let it down. */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val backups = EntryPointAccessors.fromApplication(applicationContext, BackupEntry::class.java).backups()
        return when (val result = backups.backUpNow()) {
            is AppResult.Success -> Result.success()
            is AppResult.Failure -> if (result.error == AppError.Offline || result.error == AppError.Unknown || result.error == AppError.NotSignedIn) Result.retry() else Result.success()
        }
    }
}

internal class WorkBackupSchedule(
    private val context: Context,
    private val workName: String = NAME,
) : BackupSchedule {
    override fun start(auto: AutoBackup) {
        if (auto.frequency == BackupFrequency.OFF) return stop()
        val request = PeriodicWorkRequestBuilder<BackupWorker>(auto.frequency.days.toLong(), TimeUnit.DAYS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (auto.mobileData) NetworkType.CONNECTED else NetworkType.UNMETERED)
                    .setRequiresCharging(auto.onlyWhileCharging)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
            .build()
        // UPDATE keeps the timing of a backup already planned and only changes its rules.
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(workName, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    override fun stop() {
        WorkManager.getInstance(context).cancelUniqueWork(workName)
    }

    private companion object {
        const val NAME = "chat-backup"
    }
}
