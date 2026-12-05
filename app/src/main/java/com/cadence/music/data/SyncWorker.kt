package com.cadence.music.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.cadence.music.CadenceApp
import kotlinx.coroutines.CancellationException

/** Refreshes local + server library state in the background. */
class SyncWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as? CadenceApp)?.container ?: return Result.failure()
        // Nothing to do without either a readable media store or an active server.
        if (!hasAudioPermission(applicationContext) && container.prefs.servers.none { it.active }) {
            return Result.success()
        }
        return try {
            val outcome = container.library.syncAll()
            container.flushPendingScrobbles()
            syncWorkResult(outcome, runAttemptCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Transient network failures are worth another attempt later;
            // permanent ones (auth, parse) must not retry forever.
            if (isTransientSyncError(e) && runAttemptCount < MAX_SYNC_RETRY_ATTEMPTS) Result.retry()
            else Result.failure()
        }
    }
}

internal const val MAX_SYNC_RETRY_ATTEMPTS = 5

internal fun syncWorkResult(outcome: SyncOutcome, runAttemptCount: Int): ListenableWorker.Result =
    when (outcome) {
        SyncOutcome.SUCCESS -> ListenableWorker.Result.success()
        SyncOutcome.TRANSIENT_ERROR ->
            if (runAttemptCount < MAX_SYNC_RETRY_ATTEMPTS) ListenableWorker.Result.retry()
            else ListenableWorker.Result.failure()
        SyncOutcome.PERMANENT_ERROR -> ListenableWorker.Result.failure()
    }
