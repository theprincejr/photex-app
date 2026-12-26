package com.example.photx.core.data.backup

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.photx.core.common.DispatcherProvider
import com.example.photx.core.database.BackupLeaseDao
import com.example.photx.core.database.SyncStateDao
import com.example.photx.core.domain.backup.BackupPreferences
import com.example.photx.core.domain.backup.BackupPreferencesRepository
import com.example.photx.core.domain.backup.BackupScheduler
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.withContext

/**
 * WorkManager-backed [BackupScheduler] enforcing unique sequential work and lost-wakeup-free
 * tail chaining around lease release.
 */
internal class WorkManagerBackupScheduler(
    private val workManager: WorkManager,
    private val syncStateDao: SyncStateDao,
    private val backupLeaseDao: BackupLeaseDao,
    private val dispatcherProvider: DispatcherProvider,
    private val backupPreferencesRepository: BackupPreferencesRepository? = null
) : BackupScheduler {
    override suspend fun enqueueBackup(mediaIds: List<String>) {
        withContext(dispatcherProvider.io) {
            mediaIds.forEach { id ->
                syncStateDao.enqueueManualBackup(id = id)
            }
            val isPaused = backupPreferencesRepository?.getPreferences()?.isPaused == true
            if (!isPaused && (syncStateDao.countQueued() > 0 || syncStateDao.findUncertainUploads().isNotEmpty())) {
                scheduleInternal(replaceIfTail = false)
            }
        }
    }

    override suspend fun scheduleSequentialDrain(replaceIfTail: Boolean) {
        withContext(dispatcherProvider.io) {
            val isPaused = backupPreferencesRepository?.getPreferences()?.isPaused == true
            if (!isPaused) {
                scheduleInternal(replaceIfTail = replaceIfTail)
            }
        }
    }

    override suspend fun pauseBackup() {
        withContext(dispatcherProvider.io) {
            backupPreferencesRepository?.setPaused(true)
            workManager.cancelUniqueWork(UNIQUE_BACKUP_WORK_NAME)
        }
    }

    override suspend fun resumeBackup() {
        withContext(dispatcherProvider.io) {
            backupPreferencesRepository?.setPaused(false)
            if (syncStateDao.countQueued() > 0 || syncStateDao.findUncertainUploads().isNotEmpty()) {
                scheduleInternal(replaceIfTail = false)
            }
        }
    }

    override suspend fun retryFailedBackups(): Int = withContext(dispatcherProvider.io) {
        val requeuedCount = syncStateDao.retryAllFailedBackups()
        val isPaused = backupPreferencesRepository?.getPreferences()?.isPaused == true
        val hasWork = syncStateDao.countQueued() > 0 || syncStateDao.findUncertainUploads().isNotEmpty()
        if (hasWork && !isPaused) {
            scheduleInternal(replaceIfTail = false)
        }
        requeuedCount
    }

    override suspend fun refreshConstraints() {
        withContext(dispatcherProvider.io) {
            val isPaused = backupPreferencesRepository?.getPreferences()?.isPaused == true
            if (isPaused) return@withContext
            val existingInfos = runCatching {
                workManager.getWorkInfosForUniqueWork(UNIQUE_BACKUP_WORK_NAME).get()
            }.getOrDefault(emptyList())
            val isRunning = existingInfos.any { it.state == WorkInfo.State.RUNNING }
            val hasPendingWork = existingInfos.any {
                it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED
            } || syncStateDao.countQueued() > 0 || syncStateDao.findUncertainUploads().isNotEmpty()
            if (!isRunning && hasPendingWork) {
                scheduleInternal(replaceIfTail = false, replacePending = true)
            }
        }
    }

    override fun startFolderScans() {
        val request = PeriodicWorkRequestBuilder<FolderScanWorker>(FOLDER_SCAN_INTERVAL_HOURS, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
        workManager.enqueueUniquePeriodicWork(FOLDER_SCAN_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    private suspend fun scheduleInternal(replaceIfTail: Boolean, replacePending: Boolean = false) {
        val prefs = backupPreferencesRepository?.getPreferences() ?: BackupPreferences()
        val currentLease = backupLeaseDao.getCurrentLease()
        val existingInfos = runCatching {
            workManager.getWorkInfosForUniqueWork(UNIQUE_BACKUP_WORK_NAME).get()
        }.getOrDefault(emptyList())
        val isWorkerRunningWithoutLease = currentLease?.ownerWorkerId == null &&
            existingInfos.any { it.state == WorkInfo.State.RUNNING }

        // Work waiting out a failed attempt can be hours away; asking for a backup should start it now.
        val isBackingOff = existingInfos.none { it.state == WorkInfo.State.RUNNING } &&
            existingInfos.any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount > 0 }

        val policy = when {
            replaceIfTail || isWorkerRunningWithoutLease -> ExistingWorkPolicy.APPEND_OR_REPLACE
            replacePending || isBackingOff -> ExistingWorkPolicy.REPLACE
            else -> ExistingWorkPolicy.KEEP
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (prefs.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresCharging(prefs.chargingOnly)
            .build()
        val request = OneTimeWorkRequestBuilder<SequentialBackupWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                BACKOFF_DELAY_SECONDS,
                TimeUnit.SECONDS
            )
            .addTag(BACKUP_WORK_TAG)
            .build()
        workManager.enqueueUniqueWork(UNIQUE_BACKUP_WORK_NAME, policy, request)
    }

    internal companion object {
        const val UNIQUE_BACKUP_WORK_NAME: String = "photx_sequential_backup"
        const val BACKUP_WORK_TAG: String = "photx_backup_worker"
        const val BACKOFF_DELAY_SECONDS: Long = 30L
        const val FOLDER_SCAN_WORK_NAME: String = "photx_folder_scan"
        const val FOLDER_SCAN_INTERVAL_HOURS: Long = 1L
    }
}
