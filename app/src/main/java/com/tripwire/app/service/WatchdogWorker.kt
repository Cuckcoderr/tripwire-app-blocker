package com.tripwire.app.service

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.tripwire.app.system.Permissions
import java.util.concurrent.TimeUnit

/** Every 15 minutes, restarts the watcher if the system killed it. */
class WatchdogWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        if (Permissions.hasRequired(applicationContext) && !WatchService.running.value) {
            WatchService.start(applicationContext)
        }
        return Result.success()
    }

    companion object {
        private const val NAME = "watchdog"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<WatchdogWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
