package com.cadence.music.data.downloads

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.cadence.music.CadenceApp
import com.cadence.music.data.prefs.Prefs
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Owns the single download drain loop. Adding a row is enough to make it run;
 * this class only decides when the loop may start and how pause/cancel stop it.
 */
object DownloadScheduler {
    const val WORK_NAME = "download_queue"
    internal const val RETRY_WORK_NAME = "download_queue_retry"
    const val TAG = "download"

    private val startGeneration = AtomicLong(0L)

    internal fun generation(): Long = startGeneration.get()

    fun start(context: Context, prefs: Prefs, replace: Boolean = false) {
        if (prefs.downloadsPaused) return
        DownloadWorker.clearPause()
        val wm = WorkManager.getInstance(context)
        startGeneration.incrementAndGet()
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setConstraints(constraints(prefs))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag(TAG)
            .build()
        wm.enqueueUniqueWork(
            WORK_NAME,
            workPolicyForStart(replace, DownloadWorker.isDraining),
            request,
        )
        wm.cancelUniqueWork(RETRY_WORK_NAME)
    }

    /** Schedules a single delayed wake-up aligned with per-row `nextAttemptAt` backoff. */
    internal fun scheduleRetry(context: Context, prefs: Prefs, delayMs: Long) {
        if (prefs.downloadsPaused) return
        val request = OneTimeWorkRequestBuilder<RetryTriggerWorker>()
            .setInitialDelay(delayMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
            .setConstraints(constraints(prefs))
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            RETRY_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    internal fun cancelRetry(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(RETRY_WORK_NAME)
    }

    /** Pause keeps partial files; the queue stays visible and resumable. */
    fun pause(context: Context, prefs: Prefs) {
        prefs.downloadsPaused = true
        // A paused queue invalidates the one-shot network overrides (spec D2).
        prefs.allowMeteredOnce = false
        prefs.waitWifiOnce = false
        DownloadWorker.requestPause()
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(WORK_NAME)
        wm.cancelUniqueWork(RETRY_WORK_NAME)
        wm.cancelAllWorkByTag(TAG)
    }

    fun resume(context: Context, prefs: Prefs) {
        prefs.downloadsPaused = false
        DownloadWorker.clearPause()
        DownloadNotifications.cancelPaused(context)
        start(context, prefs, replace = true)
    }

    private fun constraints(prefs: Prefs): Constraints {
        // Wi-Fi-only bends both ways for one-shot overrides (spec D2): "Download
        // anyway" on the waiting banner lets the next start use any connection;
        // a not-remembered "Wait for Wi-Fi" answer makes just that batch wait.
        // All one-shot flags are cleared by the worker when the queue drains and
        // by pause() above.
        val wifiOnly = (prefs.downloadWifiOnly || prefs.waitWifiOnce) && !prefs.allowMeteredOnce
        return Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
    }
}

/** Wakes the download drain after a per-item retry delay without occupying [DownloadScheduler.WORK_NAME]. */
class RetryTriggerWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val prefs = (applicationContext as? CadenceApp)?.container?.prefs ?: return Result.success()
        DownloadScheduler.start(applicationContext, prefs)
        return Result.success()
    }
}
