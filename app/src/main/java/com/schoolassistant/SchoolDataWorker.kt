package com.schoolassistant

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class SchoolDataWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        var retryNeeded = false
        try {
            BusScheduleRepository.refresh(applicationContext)
        } catch (_: Exception) {
            // Keep the previous bus cache, but retry this work instead of
            // treating a partial update as a full success.
            retryNeeded = true
        }
        if (TokenVault.hasTokens(applicationContext)) {
            try {
                MeshRepository.syncHomework(applicationContext)
            } catch (_: Exception) {
                // Keep the previous homework cache and retry the MESH sync.
                retryNeeded = true
            }
        }
        WidgetUpdater.update(applicationContext)
        return if (retryNeeded) Result.retry() else Result.success()
    }

    companion object {
        private const val UNIQUE_WORK = "school_assistant_data_sync"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<SchoolDataWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
