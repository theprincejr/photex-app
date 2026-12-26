package com.example.photx.core.data.backup

import com.example.photx.core.common.AppError
import com.example.photx.core.common.Outcome
import com.example.photx.core.database.BackupLeaseDao
import com.example.photx.core.database.FolderBackupDao
import com.example.photx.core.database.LeaseAcquisitionResult
import com.example.photx.core.database.MediaItemEntity
import com.example.photx.core.database.MediaStateMutationResult
import com.example.photx.core.database.SyncStateDao
import com.example.photx.core.database.TelegramBackupRef
import com.example.photx.core.database.UploadReconciliationDao
import com.example.photx.core.domain.backup.BackupPreferencesRepository
import com.example.photx.core.domain.backup.PhotxBackupMetadata
import com.example.photx.core.domain.backup.PhotxMediaDetails
import com.example.photx.core.domain.backup.TelegramBackupGateway
import com.example.photx.core.domain.backup.TelegramBackupUploadRequest
import com.example.photx.core.domain.backup.TelegramConfirmedBackup
import com.example.photx.core.domain.backup.TelegramUploadResult
import com.example.photx.core.media.UploadFileStager
import com.example.photx.core.model.QueueOrigin
import com.example.photx.core.model.SyncState
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal sealed interface BackupDrainOutcome {
    data object Drained : BackupDrainOutcome

    data object SkippedBusy : BackupDrainOutcome

    data class ReconciliationPending(val uncertainMediaIds: List<String>, val terminalFailure: Boolean = false) :
        BackupDrainOutcome

    data class RetryLater(val reason: String) : BackupDrainOutcome

    /** Nothing can upload until the user signs in to Telegram; queued items are left untouched. */
    data class SignInRequired(val reason: String) : BackupDrainOutcome
}

/**
 * Pure sequential backup state-machine runner invoked by [SequentialBackupWorker] and testable
 * directly with fakes or in-memory Room.
 */
@Suppress("TooManyFunctions")
internal class SequentialBackupEngine(
    private val syncStateDao: SyncStateDao,
    private val backupLeaseDao: BackupLeaseDao,
    private val uploadFileStager: UploadFileStager,
    private val telegramBackupGateway: TelegramBackupGateway,
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
    private val tokenGenerator: () -> String = { UUID.randomUUID().toString() },
    private val folderBackupDao: FolderBackupDao? = null,
    private val backupPreferencesRepository: BackupPreferencesRepository? = null,
    private val uploadReconciliationDao: UploadReconciliationDao? = null
) {
    @Inject
    constructor(
        syncStateDao: SyncStateDao,
        backupLeaseDao: BackupLeaseDao,
        uploadFileStager: UploadFileStager,
        telegramBackupGateway: TelegramBackupGateway,
        folderBackupDao: FolderBackupDao,
        backupPreferencesRepository: BackupPreferencesRepository,
        uploadReconciliationDao: UploadReconciliationDao
    ) : this(
        syncStateDao = syncStateDao,
        backupLeaseDao = backupLeaseDao,
        uploadFileStager = uploadFileStager,
        telegramBackupGateway = telegramBackupGateway,
        nowMsProvider = { System.currentTimeMillis() },
        tokenGenerator = { UUID.randomUUID().toString() },
        folderBackupDao = folderBackupDao,
        backupPreferencesRepository = backupPreferencesRepository,
        uploadReconciliationDao = uploadReconciliationDao
    )

    private val reconciler = UncertainUploadReconciler(
        syncStateDao = syncStateDao,
        uploadFileStager = uploadFileStager,
        telegramBackupGateway = telegramBackupGateway,
        uploadReconciliationDao = uploadReconciliationDao,
        nowMsProvider = nowMsProvider
    )

    /**
     * Uploads queued items one at a time until none are left or a problem affects all of them.
     *
     * @param onItemFailed receives the reason each time a single item cannot be backed up.
     */
    suspend fun runSequentialDrain(
        workerId: String,
        onItemFailed: (String) -> Unit = {},
        tailReschedule: suspend () -> Unit = {}
    ): BackupDrainOutcome {
        val lease = backupLeaseDao.tryAcquireLeaseWithFencing(
            workerId = workerId,
            activeMediaId = null,
            nowMs = nowMsProvider(),
            leaseDurationMs = LEASE_DURATION_MS
        )
        return when (lease) {
            is LeaseAcquisitionResult.HeldByActiveWorker -> BackupDrainOutcome.SkippedBusy

            is LeaseAcquisitionResult.Acquired ->
                drainWithHeldLease(DrainRun(workerId, lease.fencingToken, onItemFailed), tailReschedule)
        }
    }

    private suspend fun drainWithHeldLease(run: DrainRun, tailReschedule: suspend () -> Unit): BackupDrainOutcome {
        var outcome: BackupDrainOutcome? = null
        try {
            outcome = drain(run)
        } finally {
            // A stopped worker must still give the lease back, or the next one finds it taken and gives up.
            val remaining = withContext(NonCancellable) {
                backupLeaseDao.releaseLeaseAndCountQueued(run.workerId, run.fencingToken)
            }
            val hasLateItems = remaining != null && remaining > 0
            if (outcome is BackupDrainOutcome.Drained && hasLateItems && !isBackupPaused()) {
                tailReschedule()
            }
        }
        return outcome
    }

    private suspend fun drain(run: DrainRun): BackupDrainOutcome {
        val interrupted = syncStateDao.findUncertainUploads().mapTo(HashSet()) { it.id }
        // The lease is held, so nothing else is uploading: these were cut off before reaching Telegram.
        syncStateDao.recoverInterruptedUploads(activeUploadIds = interrupted, requeue = true)
        if (isBackupPaused() || (interrupted.isEmpty() && syncStateDao.countQueued() == 0)) {
            return BackupDrainOutcome.Drained
        }
        return when (val connection = telegramBackupGateway.awaitReady()) {
            is Outcome.Failure -> connection.error.toStoppedOutcome()
            is Outcome.Success -> reconcileThenUpload(run)
        }
    }

    private suspend fun reconcileThenUpload(run: DrainRun): BackupDrainOutcome {
        val uncertain = reconciler.reconcileAll()
        uploadFileStager.sweepOrphanedStagingFiles(
            activeMediaIds = uncertain.pendingIds.toSet(),
            nowMs = nowMsProvider()
        )
        val drained = drainQueue(run)
        return if (drained is BackupDrainOutcome.Drained && uncertain.pendingIds.isNotEmpty()) {
            BackupDrainOutcome.ReconciliationPending(uncertain.pendingIds, uncertain.hasTerminalFailure)
        } else {
            drained
        }
    }

    private suspend fun drainQueue(run: DrainRun): BackupDrainOutcome {
        var outcome: BackupDrainOutcome = BackupDrainOutcome.Drained
        var nextItem = syncStateDao.findNextQueued(run.deferredIds)
        while (nextItem != null && outcome is BackupDrainOutcome.Drained && !isBackupPaused()) {
            outcome = processSingleQueuedItem(run, nextItem)
            nextItem = syncStateDao.findNextQueued(run.deferredIds)
        }
        return if (outcome is BackupDrainOutcome.Drained && run.deferredIds.isNotEmpty()) {
            BackupDrainOutcome.RetryLater("${run.deferredIds.size} item(s) will be tried again.")
        } else {
            outcome
        }
    }

    private suspend fun isBackupPaused(): Boolean = backupPreferencesRepository?.getPreferences()?.isPaused == true

    private suspend fun processSingleQueuedItem(run: DrainRun, item: MediaItemEntity): BackupDrainOutcome {
        val renewed = backupLeaseDao.renewLease(
            workerId = run.workerId,
            fencingToken = run.fencingToken,
            activeMediaId = item.id,
            newExpiresAtMs = nowMsProvider() + LEASE_DURATION_MS
        )
        val sourceUri = item.localUri
        return when {
            !renewed -> BackupDrainOutcome.RetryLater("Lost lease fencing before processing ${item.id}.")

            shouldSkipDisabledFolderAutoItem(item) -> {
                syncStateDao.revertDisabledFolderAutoItem(item.id)
                BackupDrainOutcome.Drained
            }

            syncStateDao.transitionSyncState(
                id = item.id,
                targetState = SyncState.UPLOADING,
                expectedFrom = SyncState.QUEUED
            ) !is MediaStateMutationResult.Applied -> BackupDrainOutcome.Drained

            sourceUri.isNullOrBlank() -> failItem(run, item, "${item.fileName} is no longer on this device.")

            else -> stageAndProcessItem(run, item, sourceUri)
        }
    }

    private suspend fun shouldSkipDisabledFolderAutoItem(item: MediaItemEntity): Boolean {
        val dao = folderBackupDao
        val folderId = item.folderId
        return when {
            item.queueOrigin != QueueOrigin.FOLDER_AUTO || dao == null -> false
            folderId == null -> true
            else -> dao.isFolderAutoBackupEnabled(folderId) != true
        }
    }

    private suspend fun stageAndProcessItem(
        run: DrainRun,
        item: MediaItemEntity,
        sourceUri: String
    ): BackupDrainOutcome =
        when (val stagedOutcome = uploadFileStager.stageAndHash(item.id, sourceUri, item.sizeBytes)) {
            is Outcome.Failure -> {
                uploadFileStager.deleteStagedFile(item.id)
                failItem(run, item, "${item.fileName}: ${stagedOutcome.error.message}")
            }

            is Outcome.Success -> {
                val staged = stagedOutcome.value
                syncStateDao.recordLocalSha256(item.id, staged.sha256)
                val existingCanonical = syncStateDao.findBackedUpBySha256(staged.sha256)
                if (existingCanonical != null && existingCanonical.id != item.id) {
                    uploadFileStager.deleteStagedFile(item.id)
                    settleDuplicate(run, item, staged.sha256, existingCanonical)
                } else {
                    uploadStagedItem(
                        run = run,
                        item = item,
                        sourceUri = sourceUri,
                        stagedFilePath = staged.stagedFile.absolutePath,
                        sha256 = staged.sha256,
                        byteCount = staged.byteCount
                    )
                }
            }
        }

    /** Records that [item] has the same bytes as [canonical], which is already in Telegram. */
    private suspend fun settleDuplicate(
        run: DrainRun,
        item: MediaItemEntity,
        sha256: String,
        canonical: MediaItemEntity?
    ): BackupDrainOutcome {
        syncStateDao.transitionSyncState(item.id, SyncState.FAILED, SyncState.UPLOADING)
        val isSettled = if (canonical?.syncState == SyncState.CLOUD_ONLY) {
            syncStateDao.mergeCopyIntoCloudOnly(copyId = item.id, cloudId = canonical.id)
        } else {
            syncStateDao.linkDuplicateToCanonicalBackup(item.id, sha256) is MediaStateMutationResult.Applied
        }
        if (!isSettled) run.onItemFailed("${item.fileName} could not be matched to its existing backup.")
        return BackupDrainOutcome.Drained
    }

    private suspend fun uploadStagedItem(
        run: DrainRun,
        item: MediaItemEntity,
        sourceUri: String,
        stagedFilePath: String,
        sha256: String,
        byteCount: Long
    ): BackupDrainOutcome {
        val correlationToken = item.uploadCorrelationToken?.takeIf { it.isNotBlank() } ?: tokenGenerator()
        val uncertainMarked = syncStateDao.beginUncertainUpload(item.id, correlationToken)
        val stillOwnsLease = if (uncertainMarked is MediaStateMutationResult.Applied) {
            backupLeaseDao.renewLease(
                workerId = run.workerId,
                fencingToken = run.fencingToken,
                activeMediaId = item.id,
                newExpiresAtMs = nowMsProvider() + LEASE_DURATION_MS
            )
        } else {
            false
        }
        return when {
            uncertainMarked !is MediaStateMutationResult.Applied -> {
                uploadFileStager.deleteStagedFile(item.id)
                BackupDrainOutcome.Drained
            }

            !stillOwnsLease -> {
                uploadFileStager.deleteStagedFile(item.id)
                BackupDrainOutcome.RetryLater("Lost lease fencing before Telegram upload.")
            }

            else -> executeGatewaySend(run, item, sourceUri, stagedFilePath, sha256, byteCount, correlationToken)
        }
    }

    private suspend fun executeGatewaySend(
        run: DrainRun,
        item: MediaItemEntity,
        sourceUri: String,
        stagedFilePath: String,
        sha256: String,
        byteCount: Long,
        correlationToken: String
    ): BackupDrainOutcome {
        val uploadThumbPath = uploadFileStager.prepareUploadThumbnail(item.id, item.localThumbPath)
        val request = TelegramBackupUploadRequest(
            stagedFilePath = uploadFileStager.nameStagedFileForUpload(item.id, stagedFilePath, item.fileName),
            fileName = item.fileName,
            mimeType = item.mimeType,
            expectedByteCount = byteCount,
            metadata = PhotxBackupMetadata(
                sha256 = sha256,
                correlationToken = correlationToken,
                details = PhotxMediaDetails(
                    fileName = item.fileName,
                    mimeType = item.mimeType,
                    takenAtEpochMs = item.takenAt,
                    width = item.width,
                    height = item.height,
                    durationMs = item.durationMs
                )
            ),
            thumbnailFilePath = uploadThumbPath
        )
        val uploadResult = telegramBackupGateway.sendStagedDocument(request)
        if (uploadResult !is TelegramUploadResult.Uncertain) uploadFileStager.deleteStagedFile(item.id)

        return when (uploadResult) {
            is TelegramUploadResult.Confirmed -> recordConfirmed(run, item, sourceUri, sha256, uploadResult.backup)

            is TelegramUploadResult.DefiniteFailure -> handleDefiniteFailure(run, item, uploadResult.error)

            // Telegram may still be reading the staged file, so it stays until the upload is settled.
            is TelegramUploadResult.Uncertain -> BackupDrainOutcome.ReconciliationPending(listOf(item.id))
        }
    }

    private suspend fun recordConfirmed(
        run: DrainRun,
        item: MediaItemEntity,
        sourceUri: String,
        sha256: String,
        backup: TelegramConfirmedBackup
    ): BackupDrainOutcome {
        val synced = syncStateDao.markSyncedWithTelegramRef(
            id = item.id,
            sha256 = sha256,
            backupRef = TelegramBackupRef(
                backup.chatId,
                backup.messageId,
                backup.telegramFileId,
                backup.telegramThumbFileId
            ),
            expectedLocalUri = sourceUri,
            expectedSizeBytes = item.sizeBytes
        )
        return when (synced) {
            is MediaStateMutationResult.RejectedSourceModified -> {
                syncStateDao.clearUncertainUploadFlag(item.id)
                failItem(run, item, "${item.fileName} changed while it was being backed up.")
            }

            is MediaStateMutationResult.RejectedDuplicateBackup -> {
                syncStateDao.clearUncertainUploadFlag(item.id)
                settleDuplicate(run, item, sha256, syncStateDao.findBackedUpBySha256(sha256))
            }

            else -> BackupDrainOutcome.Drained
        }
    }

    private suspend fun handleDefiniteFailure(
        run: DrainRun,
        item: MediaItemEntity,
        error: AppError
    ): BackupDrainOutcome {
        val isItemsOwnFault = error !is AppError.Unauthorized && (error as? AppError.Network)?.isRetryable != true
        if (isItemsOwnFault) {
            syncStateDao.clearUncertainUploadFlag(item.id)
            return failItem(run, item, "${item.fileName}: ${error.message}")
        }
        syncStateDao.requeueUnsentUpload(item.id, forgetToken = false)
        run.deferredIds.add(item.id)
        val connection = telegramBackupGateway.awaitReady()
        return when {
            connection is Outcome.Failure -> connection.error.toStoppedOutcome()
            run.deferredIds.size >= MAX_DEFERRED_PER_RUN -> error.toStoppedOutcome()
            else -> BackupDrainOutcome.Drained
        }
    }

    private suspend fun failItem(run: DrainRun, item: MediaItemEntity, reason: String): BackupDrainOutcome {
        syncStateDao.transitionSyncState(item.id, SyncState.FAILED, SyncState.UPLOADING)
        run.onItemFailed(reason)
        return BackupDrainOutcome.Drained
    }

    private fun AppError.toStoppedOutcome(): BackupDrainOutcome = when (this) {
        is AppError.Unauthorized -> BackupDrainOutcome.SignInRequired(message)
        else -> BackupDrainOutcome.RetryLater(message)
    }

    private class DrainRun(val workerId: String, val fencingToken: Long, val onItemFailed: (String) -> Unit) {
        /** Items that hit a passing Telegram problem; the rest of the queue goes ahead without them. */
        val deferredIds: MutableSet<String> = mutableSetOf()
    }

    internal companion object {
        const val LEASE_DURATION_MS: Long = 300_000L
        const val MAX_DEFERRED_PER_RUN: Int = 3
    }
}
