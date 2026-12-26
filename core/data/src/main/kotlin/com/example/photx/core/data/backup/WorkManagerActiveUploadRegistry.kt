package com.example.photx.core.data.backup

import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.photx.core.common.DispatcherProvider
import com.example.photx.core.database.BackupLeaseDao
import com.example.photx.core.database.SyncStateDao
import com.example.photx.core.domain.backup.BackupPreferences
import com.example.photx.core.domain.backup.BackupPreferencesRepository
import com.example.photx.core.domain.gallery.ActiveUploadRegistry
import com.example.photx.core.domain.gallery.ActiveUploadSnapshot
import com.example.photx.core.domain.gallery.BackupExecutionState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext

/**
 * [ActiveUploadRegistry] backed directly by durable WorkManager [WorkInfo] state and Room lease /
 * uncertainty metadata rather than an independent in-memory event bus.
 */
internal class WorkManagerActiveUploadRegistry(
    private val workManager: WorkManager,
    private val backupLeaseDao: BackupLeaseDao,
    private val syncStateDao: SyncStateDao,
    private val dispatcherProvider: DispatcherProvider,
    private val clockMsProvider: () -> Long = { System.currentTimeMillis() },
    private val backupPreferencesRepository: BackupPreferencesRepository? = null
) : ActiveUploadRegistry {
    override suspend fun queryActiveUploads(): ActiveUploadSnapshot = withContext(dispatcherProvider.io) {
        runCatching {
            val workInfos = workManager
                .getWorkInfosForUniqueWork(WorkManagerBackupScheduler.UNIQUE_BACKUP_WORK_NAME)
                .get()
            val hasRunningWorker = workInfos.any { it.state == WorkInfo.State.RUNNING }
            val activeMediaId = if (hasRunningWorker) backupLeaseDao.getCurrentLease()?.activeMediaId else null
            val activeIds = if (hasRunningWorker && activeMediaId != null) setOf(activeMediaId) else emptySet()
            ActiveUploadSnapshot.Authoritative(
                activeMediaIds = activeIds,
                capturedAtMs = clockMsProvider()
            )
        }.getOrElse { error ->
            ActiveUploadSnapshot.Unavailable(
                reason = error.message ?: "Unable to query WorkManager active backup state."
            )
        }
    }

    override fun observeExecutionState(): Flow<BackupExecutionState> = combine(
        workManager.getWorkInfosForUniqueWorkFlow(WorkManagerBackupScheduler.UNIQUE_BACKUP_WORK_NAME),
        backupPreferencesRepository?.observePreferences() ?: flowOf(BackupPreferences())
    ) { infos, prefs ->
        val uncertainIds = syncStateDao.findUncertainUploads().map { it.id }
        val lease = backupLeaseDao.getCurrentLease()
        mapExecutionState(
            infos = infos,
            uncertainIds = uncertainIds,
            activeMediaId = lease?.activeMediaId,
            isPaused = prefs.isPaused
        )
    }

    internal companion object {
        fun mapExecutionState(
            infos: List<WorkInfo>,
            uncertainIds: List<String>,
            activeMediaId: String?,
            isPaused: Boolean = false
        ): BackupExecutionState = when {
            infos.any { it.state == WorkInfo.State.RUNNING } -> BackupExecutionState.Running(activeMediaId)

            isPaused -> BackupExecutionState.Paused

            infos.any { it.state == WorkInfo.State.FAILED } -> BackupExecutionState.Failed(infos.failureReason())

            uncertainIds.isNotEmpty() -> BackupExecutionState.WaitingForReconciliation(uncertainIds)

            infos.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED } ->
                BackupExecutionState.Queued

            infos.failureReason() != null -> BackupExecutionState.Failed(infos.failureReason())

            infos.any { it.state == WorkInfo.State.SUCCEEDED } -> BackupExecutionState.Completed

            else -> BackupExecutionState.Idle
        }

        private fun List<WorkInfo>.failureReason(): String? =
            firstNotNullOfOrNull { it.outputData.getString(SequentialBackupWorker.KEY_FAILURE_REASON) }
    }
}
