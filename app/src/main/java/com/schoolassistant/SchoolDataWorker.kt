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
        var updated = false
        try {
            BusScheduleRepository.refresh(applicationContext)
            updated = true
        } catch (_: Exception) {
            // Keep the last cached timetable and retry on the next work window.
        }
        if (TokenVault.hasTokens(applicationContext)) {
            try {
                MeshRepository.syncHomework(applicationContext)
                updated = true
            } catch (_: Exception) {
                // A failed sync never clears the previously cached homework.
            }
        }
        WidgetUpdater.update(applicationContext)
        return if (updated) Result.success() else Result.retry()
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
