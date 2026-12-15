package com.example.photx.core.data.recovery

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.photx.core.common.Outcome
import com.example.photx.core.domain.backup.isRetryableTelegramError
import com.example.photx.core.model.RecoveryStatus
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@HiltWorker
internal class CloudRecoveryWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val recoveryEngine: CloudRecoveryEngine
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result =
        when (val outcome = recoveryEngine.runBatchWithWorkerId(workerId = id.toString())) {
            is Outcome.Success -> Result.success()
            is Outcome.Failure -> if (isRetryableTelegramError(outcome.error)) Result.retry() else Result.failure()
        }
}

internal class WorkManagerCloudRecoveryScheduler(private val workManager: WorkManager) :
    CloudRecoveryContinuationScheduler {
    override suspend fun enqueueContinuation() {
        val request = OneTimeWorkRequestBuilder<CloudRecoveryWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()
        workManager.enqueueUniqueWork(
            UNIQUE_RECOVERY_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    override suspend fun hasActiveOrEnqueuedWork(): Boolean = withContext(Dispatchers.IO) {
        val infos = workManager.getWorkInfosForUniqueWork(UNIQUE_RECOVERY_WORK_NAME).get()
        infos.any { info ->
            info.state == WorkInfo.State.ENQUEUED ||
                info.state == WorkInfo.State.RUNNING ||
                info.state == WorkInfo.State.BLOCKED
        }
    }

    companion object {
        const val UNIQUE_RECOVERY_WORK_NAME = "photx_cloud_recovery"
    }
}
