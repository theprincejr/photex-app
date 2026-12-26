package com.example.photx.core.data.backup

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.photx.core.domain.backup.BackupScheduler
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * WorkManager [CoroutineWorker] driving PhotX's sequential single-upload backup engine.
 */
@HiltWorker
internal class SequentialBackupWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val engine: SequentialBackupEngine,
    private val backupScheduler: BackupScheduler
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun getForegroundInfo(): ForegroundInfo = createBackupForegroundInfo(applicationContext)

    override suspend fun doWork(): Result {
        runInForegroundIfAllowed()
        var lastItemFailure: String? = null
        val outcome = engine.runSequentialDrain(
            workerId = id.toString(),
            onItemFailed = { lastItemFailure = it },
            tailReschedule = { backupScheduler.scheduleSequentialDrain(replaceIfTail = true) }
        )
        return outcome.toWorkResult(lastItemFailure)
    }

    /** Android stops ordinary background work after ten minutes, which is too short for a big library. */
    private suspend fun runInForegroundIfAllowed() {
        try {
            setForeground(getForegroundInfo())
        } catch (error: IllegalStateException) {
            // Not allowed when Android starts the backup itself; it then runs as ordinary work.
            Log.i(TAG, "Backup is running without a foreground service.", error)
        }
    }

    internal companion object {
        const val KEY_FAILURE_REASON: String = "failure_reason"
        private const val TAG = "PhotxBackup"

        fun BackupDrainOutcome.toWorkResult(lastItemFailure: String?): Result = when (this) {
            is BackupDrainOutcome.Drained ->
                Result.success(workDataOf(KEY_FAILURE_REASON to lastItemFailure))

            // Usually a worker that Android killed: its lease runs out within minutes.
            is BackupDrainOutcome.SkippedBusy,
            is BackupDrainOutcome.RetryLater -> Result.retry()

            is BackupDrainOutcome.ReconciliationPending ->
                if (terminalFailure) Result.failure() else Result.retry()

            is BackupDrainOutcome.SignInRequired -> Result.failure(workDataOf(KEY_FAILURE_REASON to reason))
        }
    }
}
