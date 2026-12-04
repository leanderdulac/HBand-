package com.example.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.hband.HBandWatchdogReceiver
import com.example.data.hband.ReconnectWatchdogPolicy
import java.util.concurrent.TimeUnit

/**
 * Last-resort wake when AlarmManager refuses both exact and inexact alarms.
 * WorkManager delays are not as timely as an exact alarm (especially in Doze).
 */
class WatchdogFallbackWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        HBandWatchdogReceiver.handleTick(applicationContext)
        return Result.success()
    }

    companion object {
        private const val NAME = "hband_watchdog_fallback"

        fun enqueue(context: Context) {
            try {
                val request = OneTimeWorkRequestBuilder<WatchdogFallbackWorker>()
                    .setInitialDelay(ReconnectWatchdogPolicy.INTERVAL_MS, TimeUnit.MILLISECONDS)
                    .addTag("hband_watchdog_fallback")
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    NAME,
                    ExistingWorkPolicy.REPLACE,
                    request,
                )
            } catch (error: Exception) {
                android.util.Log.e("WatchdogFallback", "Unable to enqueue fallback work", error)
            }
        }

        fun cancel(context: Context) {
            try {
                WorkManager.getInstance(context).cancelUniqueWork(NAME)
            } catch (_: Exception) {
            }
        }
    }
}
