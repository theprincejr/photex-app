package com.example.photx.core.data

import com.example.photx.core.common.AppError
import com.example.photx.core.common.DispatcherProvider
import com.example.photx.core.common.Outcome
import com.example.photx.core.database.CloudOnlyUpsertResult
import com.example.photx.core.database.FolderBackupDao
import com.example.photx.core.database.FolderBackupPreferenceEntity
import com.example.photx.core.database.LocalReconciliationDao
import com.example.photx.core.database.LocalTrackedSnapshot
import com.example.photx.core.database.MediaDao
import com.example.photx.core.database.MediaItemEntity
import com.example.photx.core.database.MediaStateMutationResult
import com.example.photx.core.database.PendingRestoreDao
import com.example.photx.core.database.PendingRestoreEntity
import com.example.photx.core.database.SyncStateDao
import com.example.photx.core.database.di.PhotxMediaDaos
import com.example.photx.core.domain.backup.BackupScheduler
import com.example.photx.core.domain.backup.CloudDownloadProgress
import com.example.photx.core.domain.backup.TelegramBackupGateway
import com.example.photx.core.domain.backup.TelegramConfirmedBackup
import com.example.photx.core.domain.backup.TelegramOriginalDownloadRequest
import com.example.photx.core.domain.backup.TelegramOriginalDownloadResult
import com.example.photx.core.domain.backup.TelegramReconciliationResult
import com.example.photx.core.domain.gallery.ActiveUploadRegistry
import com.example.photx.core.domain.gallery.ActiveUploadSnapshot
import com.example.photx.core.domain.gallery.BackupStatusCounts
import com.example.photx.core.domain.gallery.CloudDiscoverySummary
import com.example.photx.core.domain.gallery.CloudOriginalResolution
import com.example.photx.core.domain.gallery.CompleteFreeUpResult
import com.example.photx.core.domain.gallery.DeviceFolderSummary
import com.example.photx.core.domain.gallery.FolderToggleResult
import com.example.photx.core.domain.gallery.FreeUpSpaceSummary
import com.example.photx.core.domain.gallery.GalleryMediaItem
import com.example.photx.core.domain.gallery.GalleryReconcileSummary
import com.example.photx.core.domain.gallery.GalleryRepository
import com.example.photx.core.domain.gallery.MediaPermissionState
import com.example.photx.core.domain.gallery.MediaScanScope
import com.example.photx.core.domain.gallery.RestoreToDeviceResult
import com.example.photx.core.domain.recovery.RecoveryRepository
import com.example.photx.core.media.MediaStoreRestorer
import com.example.photx.core.media.MediaUriStatus
import com.example.photx.core.media.ScannedMediaItem
import com.example.photx.core.media.UploadFileStager
import com.example.photx.core.media.di.PhotxMediaServices
import com.example.photx.core.model.MediaType
import com.example.photx.core.model.RecoveryStatus
import com.example.photx.core.model.SyncState
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Offline-first [GalleryRepository] reconciling device `MediaStore` scans into Room without
 * mutating protected backup columns (`sync_state`, `sha256`, `telegram_*`).
 */
@Suppress("TooManyFunctions", "LargeClass")
internal class DefaultGalleryRepository(
    daos: PhotxMediaDaos,
    private val mediaServices: PhotxMediaServices,
    private val activeUploadRegistry: ActiveUploadRegistry,
    private val dispatcherProvider: DispatcherProvider,
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val telegramBackupGateway: TelegramBackupGateway? = null,
    private val thumbnailCacheDir: File? = null,
    private val restoreCacheDir: File? = null,
    private val mediaStoreRestorer: MediaStoreRestorer? = null,
    private val folderBackupDao: FolderBackupDao? = null,
    private val backupScheduler: BackupScheduler? = null,
    private val uploadFileStager: UploadFileStager? = null,
    private val pendingRestoreDao: PendingRestoreDao? = null,
    private val recoveryRepository: RecoveryRepository? = null
) : GalleryRepository {
    private val mediaDao: MediaDao = daos.mediaDao
    private val syncStateDao: SyncStateDao = daos.syncStateDao
    private val reconciliationDao: LocalReconciliationDao = daos.localReconciliationDao
    private val reconcileMutex = Mutex()
    private val restoreLocks = ConcurrentHashMap<String, Mutex>()

    override fun observeTotalCount(): Flow<Int> = mediaDao.observeTotalCount()

    override fun observeBackupStatusCounts(): Flow<BackupStatusCounts> =
        mediaDao.observeBackupStatusCounts().map { counts ->
            BackupStatusCounts(
                totalCount = counts.totalCount,
                localOnlyCount = counts.localOnlyCount,
                queuedCount = counts.queuedCount,
                uploadingCount = counts.uploadingCount,
                syncedCount = counts.syncedCount,
                cloudOnlyCount = counts.cloudOnlyCount,
                failedCount = counts.failedCount,
                waitingForReconciliationCount = counts.waitingForReconciliationCount
            )
        }

    override fun observeFreeUpSpaceSummary(): Flow<FreeUpSpaceSummary> =
        mediaDao.observeFreeUpSpaceSummary().map { tuple ->
            FreeUpSpaceSummary(itemCount = tuple.itemCount, totalBytes = tuple.totalBytes)
        }

    override fun observeRecentMedia(limit: Int): Flow<List<GalleryMediaItem>> =
        reconciliationDao.observeRecentItems(limit).map { rows -> rows.map { it.toGalleryItem() } }

    override fun observeFolderMedia(folderId: String): Flow<List<GalleryMediaItem>> =
        mediaDao.observeByFolder(folderId).map { rows -> rows.map { it.toGalleryItem() } }

    override fun observeDeviceFolders(): Flow<List<DeviceFolderSummary>> =
        folderBackupDao?.observeFolderSummaries()?.map { rows ->
            rows.map { row ->
                DeviceFolderSummary(
                    folderId = row.folderId,
                    displayName = row.displayName,
                    relativePath = row.relativePath,
                    volumeName = row.volumeName,
                    autoBackupEnabled = row.autoBackupEnabled,
                    totalCount = row.totalCount,
                    backedUpCount = row.backedUpCount,
                    queuedOrUploadingCount = row.queuedOrUploadingCount,
                    eligibleLocalCount = row.eligibleLocalCount,
                    coverThumbPath = row.coverThumbPath,
                    coverLocalUri = row.coverLocalUri
                )
            }
        } ?: super.observeDeviceFolders()

    override suspend fun setFolderAutoBackupEnabled(
        folderId: String,
        enabled: Boolean
    ): Outcome<FolderToggleResult, AppError> = withContext(dispatcherProvider.io) {
        val dao = folderBackupDao
            ?: return@withContext Outcome.Failure(AppError.Io("Folder backup storage unavailable."))
        val updated = dao.setAutoBackupEnabled(folderId = folderId, enabled = enabled, updatedAt = clockMillis())
        if (updated == 0) {
            return@withContext Outcome.Failure(AppError.Validation("Folder '$folderId' not found."))
        }
        if (enabled) {
            val queuedCount = syncStateDao.queueEligibleFolderItems(folderId)
            if (queuedCount > 0) {
                backupScheduler?.scheduleSequentialDrain(replaceIfTail = false)
            }
            Outcome.Success(FolderToggleResult(folderId = folderId, enabled = true, queuedCount = queuedCount))
        } else {
            val cancelledCount = syncStateDao.cancelUnstartedFolderAutoItems(folderId)
            Outcome.Success(FolderToggleResult(folderId = folderId, enabled = false, cancelledCount = cancelledCount))
        }
    }

    override suspend fun getMediaById(id: String): GalleryMediaItem? = withContext(dispatcherProvider.io) {
        mediaDao.getById(id)?.toGalleryItem()
    }

    private fun MediaItemEntity.toGalleryItem(): GalleryMediaItem = if (localUri == null) {
        toDomain().copy(localPreviewPath = mediaServices.thumbnailGenerator.previewFileFor(id)?.absolutePath)
    } else {
        toDomain()
    }

    override fun evaluatePermissionState(): MediaPermissionState =
        mediaServices.permissionChecker.checkPermissionState()

    override suspend fun refreshLocalMedia(scope: MediaScanScope): Outcome<GalleryReconcileSummary, AppError> =
        reconcileMutex.withLock {
            withContext(dispatcherProvider.io) {
                val permission = mediaServices.permissionChecker.checkPermissionState()
                if (!permission.canScanDeviceMedia) {
                    return@withContext Outcome.Failure(
                        AppError.Unauthorized("Media access permission is required to index device media.")
                    )
                }

                when (val scanOutcome = mediaServices.mediaStoreScanner.scan(scope)) {
                    is Outcome.Failure -> scanOutcome

                    is Outcome.Success -> Outcome.Success(
                        applyScanToDatabase(permission = permission, scannedItems = scanOutcome.value)
                    )
                }
            }
        }

    override suspend fun ensureLocalThumbnail(id: String): Outcome<String, AppError> =
        withContext(dispatcherProvider.io) {
            val existing = mediaDao.getById(id)
                ?: return@withContext Outcome.Failure(AppError.Validation("Media record '$id' not found."))

            val cachedPath = existing.localThumbPath
            if (mediaServices.thumbnailGenerator.isThumbnailUsable(cachedPath)) {
                return@withContext Outcome.Success(requireNotNull(cachedPath))
            }

            val sourceUri = existing.localUri
                ?: return@withContext Outcome.Failure(
                    AppError.Io("Local original URI is unavailable for item '$id' (${existing.syncState}).")
                )

            when (
                val generated = mediaServices.thumbnailGenerator.generateThumbnail(
                    id,
                    sourceUri,
                    existing.mediaType
                )
            ) {
                is Outcome.Failure -> generated

                is Outcome.Success -> {
                    mediaDao.updateLocalThumbPath(id, generated.value)
                    generated
                }
            }
        }

    override suspend fun recoverInterruptedUploads(requeue: Boolean): Outcome<Int, AppError> =
        withContext(dispatcherProvider.io) {
            when (val activeResult = resolveFreshActiveUploadIds()) {
                is Outcome.Failure -> activeResult

                is Outcome.Success -> Outcome.Success(
                    syncStateDao.recoverInterruptedUploads(
                        activeUploadIds = activeResult.value,
                        requeue = requeue
                    )
                )
            }
        }

    private suspend fun resolveFreshActiveUploadIds(): Outcome<Set<String>, AppError> =
        when (val snapshot = activeUploadRegistry.queryActiveUploads()) {
            is ActiveUploadSnapshot.Unavailable -> Outcome.Failure(
                AppError.Io("Authoritative upload worker state unavailable: ${snapshot.reason}")
            )

            is ActiveUploadSnapshot.Authoritative -> {
                val ageMs = clockMillis() - snapshot.capturedAtMs
                if (ageMs < 0L || ageMs > MAX_ACTIVE_UPLOAD_SNAPSHOT_AGE_MS) {
                    Outcome.Failure(
                        AppError.Io("Active upload worker snapshot is stale (ageMs=$ageMs); skipping recovery.")
                    )
                } else {
                    Outcome.Success(snapshot.activeMediaIds)
                }
            }
        }

    private suspend fun applyScanToDatabase(
        permission: MediaPermissionState,
        scannedItems: List<ScannedMediaItem>
    ): GalleryReconcileSummary {
        val trackedBefore = reconciliationDao.getLocalTrackedSnapshots()
        val trackedByUri = trackedBefore.associateBy { it.localUri }
        val scannedUris = scannedItems.mapTo(HashSet()) { it.localUri }

        val probeStatuses = probeMissingIfAllowed(
            permission = permission,
            missingCandidates = trackedBefore.filter { it.localUri !in scannedUris }
        )
        val reboundMatches = resolveUriMoveRebinds(
            confirmedMissing = trackedBefore.filter { probeStatuses[it.id] == MediaUriStatus.CONFIRMED_MISSING },
            unseenScanned = scannedItems.filter { it.localUri !in trackedByUri }
        )
        val appliedRebinds = applyRebinds(reboundMatches)
        upsertDiscoveredFolders(scannedItems)

        val discoveryResult = reconcileScannedItems(
            scannedItems = scannedItems,
            trackedByUri = trackedByUri,
            reboundByNewUri = appliedRebinds.reboundSnapshotsByNewUri
        )
        autoQueueEnabledFolders()
        resumeUnfinishedBackup()
        val thumbsCreated = generateMissingOrStaleThumbnails(discoveryResult.thumbnailRequests)
        val disappearanceResult = reconcileRemainingMissingRecords(
            missingCandidates = trackedBefore.filter {
                probeStatuses[it.id] == MediaUriStatus.CONFIRMED_MISSING && it.id !in appliedRebinds.reboundIds
            }
        )
        val prunedOrphanThumbs = pruneOrphanThumbnailsSafely()

        return GalleryReconcileSummary(
            discoveredCount = scannedItems.size,
            insertedCount = discoveryResult.insertedCount,
            updatedMetadataCount = discoveryResult.updatedCount,
            skippedUnchangedCount = discoveryResult.skippedCount,
            thumbnailsGeneratedCount = thumbsCreated,
            transitionedCloudOnlyCount = disappearanceResult.transitionedCloudOnlyCount,
            prunedUnbackedDeletedCount = disappearanceResult.prunedUnbackedCount,
            reboundMovedCount = appliedRebinds.reboundIds.size,
            prunedOrphanThumbnailsCount = prunedOrphanThumbs
        )
    }

    private suspend fun probeMissingIfAllowed(
        permission: MediaPermissionState,
        missingCandidates: List<LocalTrackedSnapshot>
    ): Map<String, MediaUriStatus> {
        if (!permission.allowsExternalDeletionReconciliation) return emptyMap()
        return missingCandidates.associate { candidate ->
            candidate.id to mediaServices.uriExistenceProbe.checkExists(candidate.localUri)
        }
    }

    private suspend fun applyRebinds(matches: List<RebindPair>): AppliedRebinds {
        if (matches.isEmpty()) return AppliedRebinds(emptySet(), emptyMap())
        val reboundIds = mutableSetOf<String>()
        val reboundByNewUri = mutableMapOf<String, LocalTrackedSnapshot>()
        matches.forEach { (oldSnapshot, newScanned) ->
            val updated = reconciliationDao.rebindLocalUri(
                id = oldSnapshot.id,
                expectedOldUri = oldSnapshot.localUri,
                discovery = newScanned.toLocalDiscovery(existingId = oldSnapshot.id)
            )
            if (updated == 1) {
                reboundIds += oldSnapshot.id
                reboundByNewUri[newScanned.localUri] = oldSnapshot.copy(
                    localUri = newScanned.localUri,
                    fileName = newScanned.fileName,
                    mimeType = newScanned.mimeType,
                    sizeBytes = newScanned.sizeBytes,
                    width = newScanned.width,
                    height = newScanned.height,
                    durationMs = newScanned.durationMs,
                    takenAt = newScanned.takenAt
                )
            }
        }
        return AppliedRebinds(reboundIds = reboundIds, reboundSnapshotsByNewUri = reboundByNewUri)
    }

    private suspend fun reconcileScannedItems(
        scannedItems: List<ScannedMediaItem>,
        trackedByUri: Map<String, LocalTrackedSnapshot>,
        reboundByNewUri: Map<String, LocalTrackedSnapshot>
    ): ScanReconciliationAccum {
        var inserted = 0
        var updated = 0
        var skipped = 0
        val thumbRequests = mutableListOf<ThumbnailWorkItem>()

        scannedItems.forEach { scanned ->
            val reboundSnapshot = reboundByNewUri[scanned.localUri]
            val existing = trackedByUri[scanned.localUri]
            if (!checkBackedUpContent(existing, scanned)) {
                // Leave the stored fingerprint alone so the next scan checks this file again.
                skipped += 1
                return@forEach
            }
            val unchangedMetadata = existing != null && existing.matchesScannedFile(scanned)
            val resolvedId: String
            val activeSnapshot = reboundSnapshot ?: existing

            if (reboundSnapshot != null) {
                updated += 1
                resolvedId = reboundSnapshot.id
            } else if (unchangedMetadata) {
                skipped += 1
                resolvedId = existing.id
            } else {
                if (existing == null) inserted += 1 else updated += 1
                resolvedId = saveScannedItem(scanned, existing?.id)
            }

            if (needsThumbnailGeneration(
                    activeSnapshot,
                    metadataChanged = reboundSnapshot == null && existing?.needsNewThumbnail(scanned) == true
                )
            ) {
                thumbRequests += ThumbnailWorkItem(
                    itemId = resolvedId,
                    sourceUri = scanned.localUri,
                    mediaType = scanned.mediaType
                )
            }
        }

        return ScanReconciliationAccum(inserted, updated, skipped, thumbRequests)
    }

    /**
     * Re-hashes a backed-up file whose size or modified time changed, detaching it from its backup if
     * it was edited. Returns `false` only when the file could not be read.
     */
    private suspend fun checkBackedUpContent(existing: LocalTrackedSnapshot?, scanned: ScannedMediaItem): Boolean {
        val needsCheck = uploadFileStager != null &&
            existing?.syncState == SyncState.SYNCED &&
            existing.contentMayDiffer(scanned)
        val item = if (needsCheck) mediaDao.getById(existing.id) else null
        return item == null || compareLocalCopyWithBackup(item) != LocalCopyCheck.UNREADABLE
    }

    private suspend fun compareLocalCopyWithBackup(item: MediaItemEntity): LocalCopyCheck {
        val localUri = item.localUri
        val backedUpSha = item.sha256
        val localSha = localUri?.let { (uploadFileStager?.computeSha256(it) as? Outcome.Success)?.value }
        return when {
            localUri == null || backedUpSha.isNullOrBlank() || localSha.isNullOrBlank() -> LocalCopyCheck.UNREADABLE

            localSha.equals(backedUpSha, ignoreCase = true) -> LocalCopyCheck.MATCHES_BACKUP

            else -> {
                val chatId = item.telegramChatId?.takeIf { it != 0L }
                val messageId = item.telegramMessageId?.takeIf { it > 0L }
                mediaDao.detachEditedLocalCopy(
                    id = item.id,
                    expectedLocalUri = localUri,
                    expectedSha256 = backedUpSha,
                    cloudItemId = if (chatId != null && messageId != null) {
                        unusedCloudMediaId(chatId, messageId)
                    } else {
                        null
                    }
                )
                LocalCopyCheck.EDITED
            }
        }
    }

    /** A photo restored from the cloud already owns the stable cloud ID, so its original needs another one. */
    private suspend fun unusedCloudMediaId(chatId: Long, messageId: Long): String {
        val stableId = stableCloudMediaId(chatId, messageId)
        return if (mediaDao.getById(stableId) == null) stableId else UUID.randomUUID().toString()
    }

    /** Returns the ID of the row that now holds [scanned]. */
    private suspend fun saveScannedItem(scanned: ScannedMediaItem, existingId: String?): String {
        val stableId = existingId ?: stableMediaIdForUri(scanned.localUri)
        val savedId = existingId ?: unusedLocalMediaId(stableId)
        mediaDao.upsertLocalMedia(scanned.toLocalDiscovery(savedId))
        val hasRejoined = savedId != stableId && rejoinCloudBackup(savedId, stableId, scanned.localUri)
        return if (hasRejoined) stableId else savedId
    }

    /**
     * A photo taken back out of the Trash returns under its old URI, whose stable ID still belongs to
     * the cloud-only item, so it needs another one until [rejoinCloudBackup] has compared the two.
     */
    private suspend fun unusedLocalMediaId(stableId: String): String =
        if (mediaDao.getById(stableId) == null) stableId else UUID.randomUUID().toString()

    private suspend fun rejoinCloudBackup(copyId: String, cloudId: String, localUri: String): Boolean {
        val sha256 = (uploadFileStager?.computeSha256(localUri) as? Outcome.Success)?.value ?: return false
        syncStateDao.recordLocalSha256(copyId, sha256)
        return syncStateDao.mergeCopyIntoCloudOnly(copyId = copyId, cloudId = cloudId)
    }

    private suspend fun upsertDiscoveredFolders(scannedItems: List<ScannedMediaItem>) {
        val dao = folderBackupDao ?: return
        if (scannedItems.isEmpty()) return
        val now = clockMillis()
        val folders = scannedItems
            .groupBy { it.resolvedFolderId() }
            .map { (folderId, items) ->
                val sample = items.first()
                FolderBackupPreferenceEntity(
                    folderId = folderId,
                    displayName = sample.resolvedFolderDisplayName(),
                    relativePath = sample.relativePath,
                    volumeName = sample.volumeName,
                    autoBackupEnabled = false,
                    discoveredAt = now,
                    updatedAt = now
                )
            }
        dao.insertFoldersIfAbsent(folders)
        folders.forEach { folder ->
            dao.updateFolderMetadataIfChanged(
                folderId = folder.folderId,
                displayName = folder.displayName,
                relativePath = folder.relativePath,
                updatedAt = now
            )
        }
    }

    private suspend fun autoQueueEnabledFolders() {
        val dao = folderBackupDao ?: return
        val enabledFolderIds = dao.getEnabledFolderIds()
        if (enabledFolderIds.isEmpty()) return
        enabledFolderIds.forEach { folderId ->
            syncStateDao.queueEligibleFolderItems(folderId)
        }
    }

    /** Also restarts a backup that was cut short, not only one with new photos. */
    private suspend fun resumeUnfinishedBackup() {
        if (syncStateDao.countQueued() > 0 || syncStateDao.findUncertainUploads().isNotEmpty()) {
            backupScheduler?.scheduleSequentialDrain(replaceIfTail = false)
        }
    }

    private fun needsThumbnailGeneration(existing: LocalTrackedSnapshot?, metadataChanged: Boolean): Boolean = when {
        existing == null -> true
        metadataChanged -> true
        else -> !mediaServices.thumbnailGenerator.isThumbnailUsable(existing.localThumbPath)
    }

    private suspend fun generateMissingOrStaleThumbnails(requests: List<ThumbnailWorkItem>): Int {
        var generatedCount = 0
        requests.forEach { request ->
            val result = mediaServices.thumbnailGenerator.generateThumbnail(
                itemId = request.itemId,
                sourceUri = request.sourceUri,
                mediaType = request.mediaType
            )
            if (result is Outcome.Success) {
                mediaDao.updateLocalThumbPath(request.itemId, result.value)
                generatedCount += 1
            }
        }
        return generatedCount
    }

    private suspend fun reconcileRemainingMissingRecords(
        missingCandidates: List<LocalTrackedSnapshot>
    ): DisappearanceAccum {
        val authoritativeActiveIds = if (missingCandidates.any { it.syncState == SyncState.UPLOADING }) {
            resolveFreshActiveUploadIds()
        } else {
            null
        }
        var transitionedCloudOnly = 0
        var prunedUnbacked = 0

        missingCandidates.forEach { missing ->
            when (missing.syncState) {
                SyncState.SYNCED -> {
                    if (syncStateDao.markCloudOnlyIfVerified(missing.id) is MediaStateMutationResult.Applied) {
                        transitionedCloudOnly += 1
                    }
                }

                SyncState.LOCAL_ONLY,
                SyncState.FAILED -> {
                    prunedUnbacked += reconciliationDao.deleteUnbackedLocalRecord(missing.id)
                }

                SyncState.QUEUED -> {
                    syncStateDao.transitionSyncState(
                        id = missing.id,
                        targetState = SyncState.FAILED,
                        expectedFrom = SyncState.QUEUED
                    )
                }

                SyncState.UPLOADING -> {
                    val activeSet = (authoritativeActiveIds as? Outcome.Success)?.value
                    if (activeSet != null && missing.id !in activeSet) {
                        syncStateDao.transitionSyncState(
                            id = missing.id,
                            targetState = SyncState.FAILED,
                            expectedFrom = SyncState.UPLOADING
                        )
                    }
                }

                SyncState.CLOUD_ONLY -> Unit
            }
        }

        return DisappearanceAccum(
            transitionedCloudOnlyCount = transitionedCloudOnly,
            prunedUnbackedCount = prunedUnbacked
        )
    }

    private suspend fun pruneOrphanThumbnailsSafely(): Int = mediaServices.thumbnailGenerator.pruneOrphanThumbnails(
        referencedPaths = reconciliationDao.getAllReferencedThumbnailPaths().toSet(),
        activeMediaIds = reconciliationDao.getAllMediaIds().toSet()
    )

    override suspend fun discoverCloudOnlyMedia(): Outcome<CloudDiscoverySummary, AppError> = reconcileMutex.withLock {
        withContext(dispatcherProvider.io) {
            val engine = recoveryRepository
                ?: return@withContext Outcome.Failure(
                    AppError.Unexpected("Cloud recovery engine is unavailable.")
                )
            backfillMissingLocalSha256()
            var session = when (val batch = engine.runCloudRecoveryBatch()) {
                is Outcome.Failure -> return@withContext batch
                is Outcome.Success -> batch.value
            }
            while (session.status == RecoveryStatus.RUNNING) {
                session = when (val nextBatch = engine.runCloudRecoveryBatch()) {
                    is Outcome.Failure -> return@withContext nextBatch
                    is Outcome.Success -> nextBatch.value
                }
            }
            ensureMissingCloudThumbnails()
            Outcome.Success(
                CloudDiscoverySummary(
                    discoveredCount = session.discoveredCount,
                    matchedExistingCount = session.matchedExistingCount,
                    matchedLocalPromotedCount = session.matchedLocalPromotedCount,
                    duplicateCloudSkippedCount = session.duplicateSkippedCount,
                    insertedCloudOnlyCount = session.insertedCloudOnlyCount,
                    ignoredNonPhotxCount = session.ignoredNonPhotxCount
                )
            )
        }
    }

    private suspend fun ensureMissingCloudThumbnails() {
        mediaDao.findCloudOnlyItems().forEach { cloudItem ->
            if (!mediaServices.thumbnailGenerator.isThumbnailUsable(cloudItem.localThumbPath)) {
                ensureCloudThumbnail(cloudItem.id)
            }
        }
    }

    private suspend fun backfillMissingLocalSha256() {
        val stager = uploadFileStager ?: return
        mediaDao.findLocalItemsMissingSha256().forEach { item ->
            val localUri = item.localUri ?: return@forEach
            val shaOutcome = stager.computeSha256(localUri)
            if (shaOutcome is Outcome.Success && shaOutcome.value.isNotBlank()) {
                mediaDao.updateLocalSha256IfMissing(item.id, shaOutcome.value)
            }
        }
    }

    override suspend fun ensureCloudThumbnail(id: String): Outcome<String, AppError> =
        withContext(dispatcherProvider.io) {
            val item = mediaDao.getById(id)
                ?: return@withContext Outcome.Failure(AppError.Validation("Unknown media item id=$id."))
            val existingThumb = item.localThumbPath
            if (mediaServices.thumbnailGenerator.isThumbnailUsable(existingThumb) && existingThumb != null) {
                return@withContext Outcome.Success(existingThumb)
            }
            if (existingThumb != null) {
                mediaDao.updateLocalThumbPath(id, null)
            }
            item.localUri?.let { sourceUri ->
                val localGenerated = mediaServices.thumbnailGenerator.generateThumbnail(id, sourceUri, item.mediaType)
                if (localGenerated is Outcome.Success) {
                    mediaDao.updateLocalThumbPath(id, localGenerated.value)
                    return@withContext localGenerated
                }
            }
            resolveTelegramThumbnail(item)
        }

    private suspend fun resolveTelegramThumbnail(item: MediaItemEntity): Outcome<String, AppError> {
        val gateway = telegramBackupGateway
        val cacheDir = thumbnailCacheDir
        val chatId = item.telegramChatId?.takeIf { it != 0L }
        val messageId = item.telegramMessageId?.takeIf { it > 0L }
        return when {
            gateway == null -> Outcome.Failure(AppError.Unexpected("Telegram backup gateway is unavailable."))

            cacheDir == null -> Outcome.Failure(AppError.Io("Thumbnail cache directory is not configured."))

            chatId == null || messageId == null ->
                Outcome.Failure(AppError.Io("No remote Telegram reference available for ${item.id}."))

            else -> fetchLiveOrMiniThumbnail(gateway, cacheDir, item, chatId, messageId)
        }
    }

    private suspend fun fetchLiveOrMiniThumbnail(
        gateway: TelegramBackupGateway,
        cacheDir: File,
        item: MediaItemEntity,
        chatId: Long,
        messageId: Long
    ): Outcome<String, AppError> {
        val sourceOutcome = gateway.resolveThumbnailSource(
            chatId = chatId,
            messageId = messageId,
            correlationToken = item.uploadCorrelationToken,
            expectedSha256 = item.sha256
        )
        return when (sourceOutcome) {
            is Outcome.Failure -> Outcome.Failure(sourceOutcome.error)

            is Outcome.Success -> {
                val source = sourceOutcome.value
                downloadLiveTelegramThumb(gateway, cacheDir, item, source?.thumbnailFileId)
                    ?: cacheMinithumbnail(cacheDir, item.id, source?.minithumbnailBytes)
                    ?: Outcome.Failure(AppError.Io("No usable remote Telegram thumbnail available for ${item.id}."))
            }
        }
    }

    private suspend fun downloadLiveTelegramThumb(
        gateway: TelegramBackupGateway,
        cacheDir: File,
        item: MediaItemEntity,
        rawThumbId: Int?
    ): Outcome<String, AppError>? {
        val liveThumbId = rawThumbId?.takeIf { it > 0 } ?: return null
        if (liveThumbId != item.telegramThumbFileId) {
            mediaDao.updateTelegramThumbFileId(item.id, liveThumbId)
        }
        val destPath = File(cacheDir, "${item.id}.cloud.jpg").absolutePath
        val downloaded = gateway.downloadThumbnail(liveThumbId, destPath)
        return if (downloaded is Outcome.Success &&
            mediaServices.thumbnailGenerator.isThumbnailUsable(downloaded.value)
        ) {
            mediaDao.updateLocalThumbPath(item.id, downloaded.value)
            downloaded
        } else {
            null
        }
    }

    private suspend fun cacheMinithumbnail(
        cacheDir: File,
        itemId: String,
        rawBytes: ByteArray?
    ): Outcome<String, AppError>? {
        val miniBytes = rawBytes?.takeIf { it.isNotEmpty() } ?: return null
        val miniFile = File(cacheDir, "$itemId.mini.jpg")
        miniFile.parentFile?.mkdirs()
        miniFile.writeBytes(miniBytes)
        return if (mediaServices.thumbnailGenerator.isThumbnailUsable(miniFile.absolutePath)) {
            mediaDao.updateLocalThumbPath(itemId, miniFile.absolutePath)
            Outcome.Success(miniFile.absolutePath)
        } else {
            miniFile.delete()
            null
        }
    }

    override suspend fun prepareCloudOriginalForViewer(
        id: String,
        onProgress: (CloudDownloadProgress) -> Unit
    ): Outcome<CloudOriginalResolution, AppError> = withContext(dispatcherProvider.io) {
        val item = mediaDao.getById(id)
            ?: return@withContext Outcome.Failure(AppError.Validation("Unknown media item id=$id."))
        if (item.mediaType != MediaType.IMAGE) {
            return@withContext Outcome.Failure(
                AppError.Validation("On-demand cloud viewing currently supports images only.")
            )
        }
        val cacheDir = restoreCacheDir
            ?: return@withContext Outcome.Failure(AppError.Io("Viewer restore cache directory is not configured."))
        val cachedFile = File(cacheDir, "$id.orig")
        val request = buildOriginalDownloadRequest(item, cachedFile)
            ?: return@withContext Outcome.Failure(
                AppError.Validation("Cloud item is missing Telegram reference or SHA-256 metadata.")
            )
        if (isValidCachedOriginal(cachedFile, request.expectedSha256, item.sizeBytes)) {
            return@withContext Outcome.Success(
                CloudOriginalResolution(
                    itemId = id,
                    cachedFilePath = cachedFile.absolutePath,
                    sha256 = request.expectedSha256,
                    byteCount = cachedFile.length(),
                    fromCache = true
                )
            )
        }
        if (cachedFile.exists()) cachedFile.delete()
        val gateway = telegramBackupGateway
            ?: return@withContext Outcome.Failure(AppError.Unexpected("Telegram backup gateway is unavailable."))
        when (val result = gateway.downloadVerifiedOriginalDocument(request, onProgress)) {
            is TelegramOriginalDownloadResult.Verified -> Outcome.Success(
                CloudOriginalResolution(
                    itemId = id,
                    cachedFilePath = result.filePath,
                    sha256 = result.sha256,
                    byteCount = result.byteCount,
                    fromCache = false
                )
            )

            is TelegramOriginalDownloadResult.IntegrityFailed -> Outcome.Failure(AppError.Validation(result.reason))

            is TelegramOriginalDownloadResult.Failed -> Outcome.Failure(result.error)
        }
    }

    private fun buildOriginalDownloadRequest(
        item: MediaItemEntity,
        cachedFile: File
    ): TelegramOriginalDownloadRequest? {
        val sha = item.sha256?.takeIf { it.isNotBlank() }
        val chatId = item.telegramChatId?.takeIf { it != 0L }
        val messageId = item.telegramMessageId?.takeIf { it > 0L }
        val token = item.uploadCorrelationToken?.takeIf { it.isNotBlank() }
        val hasIdentity = sha != null && token != null
        val hasTelegramRef = chatId != null && messageId != null
        return if (hasIdentity && hasTelegramRef) {
            TelegramOriginalDownloadRequest(
                chatId = chatId!!,
                messageId = messageId!!,
                correlationToken = token!!,
                expectedSha256 = sha!!,
                expectedFileName = item.fileName,
                expectedByteCount = item.sizeBytes.takeIf { it > 0L },
                destinationPath = cachedFile.absolutePath
            )
        } else {
            null
        }
    }

    override suspend fun restoreCloudItemToDevice(
        id: String,
        onProgress: (CloudDownloadProgress) -> Unit
    ): Outcome<RestoreToDeviceResult, AppError> = withContext(dispatcherProvider.io) {
        val lock = restoreLocks.getOrPut(id) { Mutex() }
        lock.withLock {
            restoreCloudItemLocked(id, onProgress)
        }
    }

    @Suppress("ReturnCount")
    private suspend fun restoreCloudItemLocked(
        id: String,
        onProgress: (CloudDownloadProgress) -> Unit
    ): Outcome<RestoreToDeviceResult, AppError> {
        val item = mediaDao.getById(id)
            ?: return Outcome.Failure(AppError.Validation("Unknown media item id=$id."))
        if (item.mediaType != MediaType.IMAGE) {
            return Outcome.Failure(
                AppError.Validation("Device restoration currently supports images only.")
            )
        }
        val restorer = mediaStoreRestorer
            ?: return Outcome.Failure(AppError.Unexpected("MediaStore restorer is unavailable."))
        return tryReuseExistingOrPendingRestore(item, restorer)
            ?: downloadVerifyAndInsertRestore(item, restorer, onProgress)
    }

    @Suppress("ReturnCount")
    private suspend fun tryReuseExistingOrPendingRestore(
        item: MediaItemEntity,
        restorer: MediaStoreRestorer
    ): Outcome<RestoreToDeviceResult, AppError>? {
        val existingUri = item.localUri
        if (item.syncState == SyncState.SYNCED &&
            !existingUri.isNullOrBlank() &&
            mediaServices.uriExistenceProbe.checkExists(existingUri) == MediaUriStatus.EXISTS
        ) {
            pendingRestoreDao?.deleteByMediaId(item.id)
            return Outcome.Success(
                RestoreToDeviceResult(
                    itemId = item.id,
                    restoredUri = existingUri,
                    fileName = item.fileName
                )
            )
        }
        val existingPending = pendingRestoreDao?.getByMediaId(item.id) ?: return null
        val adoptedUri = resolveExistingPendingRestoreUri(existingPending, restorer)
            ?: return Outcome.Failure(
                AppError.Validation("Unresolved pending MediaStore restore for id=${item.id}.")
            )
        return if (adoptedUri.isNotEmpty()) {
            commitRestoredStateWithCompensation(
                item = item,
                restoredUri = adoptedUri,
                restorer = restorer
            )
        } else {
            null
        }
    }

    @Suppress("ReturnCount")
    private suspend fun downloadVerifyAndInsertRestore(
        item: MediaItemEntity,
        restorer: MediaStoreRestorer,
        onProgress: (CloudDownloadProgress) -> Unit
    ): Outcome<RestoreToDeviceResult, AppError> {
        val resolution = when (val prepared = prepareCloudOriginalForViewer(item.id, onProgress)) {
            is Outcome.Failure -> return prepared
            is Outcome.Success -> prepared.value
        }
        val cachedFile = File(resolution.cachedFilePath)
        val expectedSha = item.sha256.orEmpty()
        if (expectedSha.isNotBlank()) {
            val actualSha = (restorer.computeFileSha256(cachedFile) as? Outcome.Success)?.value
            if (actualSha == null || !actualSha.equals(expectedSha, ignoreCase = true)) {
                return Outcome.Failure(
                    AppError.Validation("Restore source SHA-256 verification failed for id=${item.id}.")
                )
            }
        }
        val opId = UUID.randomUUID().toString()
        val now = clockMillis()
        val markerName = buildRecoveryMarkerName(opId, item.fileName)
        pendingRestoreDao?.upsert(
            PendingRestoreEntity(
                restoreOperationId = opId,
                mediaId = item.id,
                expectedSha256 = expectedSha,
                expectedByteCount = item.sizeBytes,
                recoveryMarkerName = markerName,
                pendingUri = null,
                createdAtEpochMs = now,
                updatedAtEpochMs = now
            )
        )
        val restoredUri = when (
            val insertResult = restorer.restoreImageToMediaStore(
                sourceFile = cachedFile,
                displayName = markerName,
                mimeType = item.mimeType
            )
        ) {
            is Outcome.Failure -> {
                cleanupPendingRestoreIfAbsent(item, markerName, expectedSha, restorer)
                return insertResult
            }

            is Outcome.Success -> insertResult.value
        }
        pendingRestoreDao?.updatePendingUri(
            restoreOperationId = opId,
            pendingUri = restoredUri,
            updatedAtEpochMs = clockMillis()
        )
        return commitRestoredStateWithCompensation(
            item = item,
            restoredUri = restoredUri,
            restorer = restorer
        )
    }

    private suspend fun cleanupPendingRestoreIfAbsent(
        item: MediaItemEntity,
        markerName: String,
        expectedSha: String,
        restorer: MediaStoreRestorer
    ) {
        val markerCheck = restorer.findRestoredMediaByMarker(
            recoveryMarkerName = markerName,
            expectedSha256 = expectedSha,
            expectedByteCount = item.sizeBytes
        )
        if (markerCheck is Outcome.Success && markerCheck.value == null) {
            pendingRestoreDao?.deleteByMediaId(item.id)
        }
    }

    private suspend fun resolveExistingPendingRestoreUri(
        pending: PendingRestoreEntity,
        restorer: MediaStoreRestorer
    ): String? {
        val pendingUri = pending.pendingUri
        if (!pendingUri.isNullOrBlank() &&
            mediaServices.uriExistenceProbe.checkExists(pendingUri) == MediaUriStatus.EXISTS
        ) {
            return pendingUri
        }
        return when (
            val markerLookup = restorer.findRestoredMediaByMarker(
                recoveryMarkerName = pending.recoveryMarkerName,
                expectedSha256 = pending.expectedSha256,
                expectedByteCount = pending.expectedByteCount
            )
        ) {
            is Outcome.Failure -> null
            is Outcome.Success -> markerLookup.value ?: ""
        }
    }

    private suspend fun commitRestoredStateWithCompensation(
        item: MediaItemEntity,
        restoredUri: String,
        restorer: MediaStoreRestorer
    ): Outcome<RestoreToDeviceResult, AppError> {
        val expectedSha = item.sha256.orEmpty()
        if (expectedSha.isNotBlank()) {
            val destSha = (restorer.computeUriSha256(restoredUri) as? Outcome.Success)?.value
            if (destSha == null || !destSha.equals(expectedSha, ignoreCase = true)) {
                compensateFailedRestore(item.id, restoredUri, restorer)
                return Outcome.Failure(
                    AppError.Validation("Restore destination SHA-256 verification failed for id=${item.id}.")
                )
            }
        }
        val outcome: Outcome<RestoreToDeviceResult, AppError> = try {
            when (val mutation = mediaDao.markRestoredToDevice(id = item.id, localUri = restoredUri)) {
                is MediaStateMutationResult.Applied -> {
                    pendingRestoreDao?.deleteByMediaId(item.id)
                    val chatId = item.telegramChatId ?: 0L
                    val messageId = item.telegramMessageId ?: 0L
                    if (chatId != 0L && messageId > 0L) {
                        telegramBackupGateway?.evictCachedTelegramFileIfSafe(chatId, messageId)
                    }
                    Outcome.Success(
                        RestoreToDeviceResult(
                            itemId = item.id,
                            restoredUri = restoredUri,
                            fileName = item.fileName
                        )
                    )
                }

                else -> {
                    compensateFailedRestore(item.id, restoredUri, restorer)
                    Outcome.Failure(
                        AppError.Validation("Restore state transition rejected for ${item.id}: $mutation")
                    )
                }
            }
        } catch (error: android.database.sqlite.SQLiteException) {
            compensateFailedRestore(item.id, restoredUri, restorer)
            Outcome.Failure(AppError.Io("Failed to persist restored state for ${item.id}.", cause = error))
        } catch (error: IllegalStateException) {
            compensateFailedRestore(item.id, restoredUri, restorer)
            Outcome.Failure(AppError.Io("Failed to persist restored state for ${item.id}.", cause = error))
        }
        return outcome
    }

    private suspend fun compensateFailedRestore(mediaId: String, restoredUri: String, restorer: MediaStoreRestorer) {
        val cleaned = restorer.deleteRestoredMedia(restoredUri)
        if (cleaned is Outcome.Success) pendingRestoreDao?.deleteByMediaId(mediaId)
    }

    private fun buildRecoveryMarkerName(opId: String, originalName: String): String {
        val safeName = originalName.ifBlank { "restored.jpg" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return "photx_r_${opId.take(RESTORE_MARKER_PREFIX_LEN)}_$safeName"
    }

    private suspend fun isValidCachedOriginal(
        cachedFile: File,
        expectedSha256: String,
        expectedByteCount: Long
    ): Boolean {
        val sizeValid = expectedByteCount <= 0L || cachedFile.length() == expectedByteCount
        val fileReady = cachedFile.isFile && cachedFile.canRead() && cachedFile.length() > 0L && sizeValid
        val actualSha = if (fileReady) {
            (mediaStoreRestorer?.computeFileSha256(cachedFile) as? Outcome.Success)?.value
        } else {
            null
        }
        return actualSha != null && actualSha.equals(expectedSha256, ignoreCase = true)
    }

    override suspend fun verifyRemoteBackupForDeletion(id: String): Outcome<TelegramConfirmedBackup, AppError> =
        withContext(dispatcherProvider.io) {
            val item = mediaDao.getById(id)
                ?: return@withContext Outcome.Failure(AppError.Validation("Unknown media item id=$id."))
            val readyTuple = item.extractVerifiedRoomBackup()
                ?: return@withContext Outcome.Failure(
                    AppError.Validation("Media item is not verified as SYNCED with remote correlation metadata.")
                )
            when (compareLocalCopyWithBackup(item)) {
                LocalCopyCheck.MATCHES_BACKUP -> Unit

                LocalCopyCheck.EDITED -> return@withContext Outcome.Failure(
                    AppError.Validation(
                        "This item is not the same as its backup, so it was kept. Back it up again before removing it."
                    )
                )

                LocalCopyCheck.UNREADABLE -> return@withContext Outcome.Failure(
                    AppError.Io("Unable to compare the file on this device with its backup, so it was kept.")
                )
            }
            val gateway = telegramBackupGateway
                ?: return@withContext Outcome.Failure(AppError.Unexpected("Telegram backup gateway is unavailable."))
            when (
                val recon = gateway.verifyBackedUpMessage(
                    chatId = readyTuple.chatId,
                    messageId = readyTuple.messageId,
                    correlationToken = readyTuple.correlationToken,
                    expectedSha256 = readyTuple.sha256,
                    expectedFileName = item.fileName,
                    expectedByteCount = item.sizeBytes
                )
            ) {
                is TelegramReconciliationResult.Matched -> {
                    if (recon.backup.chatId == readyTuple.chatId &&
                        recon.backup.messageId == readyTuple.messageId
                    ) {
                        // Best effort: without it the photo still opens, only from its small thumbnail.
                        mediaServices.thumbnailGenerator.generatePreview(id, item.localUri.orEmpty(), item.mediaType)
                        Outcome.Success(recon.backup)
                    } else {
                        Outcome.Failure(AppError.Validation("Remote Telegram message ID mismatch."))
                    }
                }

                is TelegramReconciliationResult.NotFound,
                is TelegramReconciliationResult.StillSending ->
                    Outcome.Failure(AppError.Io("Remote Telegram backup document could not be found."))

                is TelegramReconciliationResult.Ambiguous ->
                    Outcome.Failure(AppError.Validation(recon.reason))

                is TelegramReconciliationResult.SearchIncomplete ->
                    Outcome.Failure(
                        AppError.Network("Remote backup verification search incomplete.", isRetryable = true)
                    )

                is TelegramReconciliationResult.Failed -> Outcome.Failure(recon.error)
            }
        }

    @Suppress("ReturnCount")
    override suspend fun completeFreeUpAfterLocalDeletion(id: String, expectedLocalUri: String): CompleteFreeUpResult =
        withContext(dispatcherProvider.io) {
            val item = mediaDao.getById(id) ?: return@withContext CompleteFreeUpResult.NOT_FOUND
            val chatId = item.telegramChatId
            val messageId = item.telegramMessageId
            val validSource = item.syncState == SyncState.SYNCED &&
                item.localUri == expectedLocalUri &&
                chatId != null && chatId != 0L &&
                messageId != null && messageId > 0L &&
                !item.sha256.isNullOrBlank()
            if (!validSource) return@withContext CompleteFreeUpResult.STALE_ITEM

            when (mediaServices.uriExistenceProbe.checkExists(expectedLocalUri)) {
                MediaUriStatus.EXISTS -> return@withContext CompleteFreeUpResult.STILL_EXISTS
                MediaUriStatus.ACCESS_RESTRICTED -> return@withContext CompleteFreeUpResult.ACCESS_RESTRICTED
                MediaUriStatus.CONFIRMED_MISSING -> Unit
            }
            val mutation = syncStateDao.markCloudOnlyIfMatches(
                id = id,
                expectedLocalUri = expectedLocalUri,
                expectedChatId = chatId!!,
                expectedMessageId = messageId!!,
                expectedAccountUserId = item.telegramAccountUserId
            )
            if (mutation is MediaStateMutationResult.Applied) {
                telegramBackupGateway?.evictCachedTelegramFileIfSafe(chatId, messageId)
                CompleteFreeUpResult.TRANSITIONED
            } else {
                CompleteFreeUpResult.STALE_ITEM
            }
        }

    override suspend fun completeFreeUpForUris(localUris: List<String>): Int = withContext(dispatcherProvider.io) {
        localUris.count { uri ->
            val item = mediaDao.findByLocalUri(uri)
            item != null && completeFreeUpAfterLocalDeletion(item.id, uri) == CompleteFreeUpResult.TRANSITIONED
        }
    }

    override suspend fun prepareFreeUpSpace(
        onProgress: (checkedCount: Int, totalCount: Int) -> Unit
    ): Outcome<List<String>, AppError> = withContext(dispatcherProvider.io) {
        val eligibleItems = mediaDao.findFreeUpEligibleItems()
        if (eligibleItems.isEmpty()) {
            return@withContext Outcome.Failure(AppError.Validation("No backed-up local items to free up."))
        }
        val verifiedUris = mutableListOf<String>()
        var firstFailure: AppError? = null
        for ((index, item) in eligibleItems.withIndex()) {
            val uri = item.localUri
            if (uri != null) {
                when (val verified = verifyRemoteBackupForDeletion(item.id)) {
                    is Outcome.Success -> verifiedUris.add(uri)
                    is Outcome.Failure -> if (firstFailure == null) firstFailure = verified.error
                }
            }
            onProgress(index + 1, eligibleItems.size)
            if (verifiedUris.size >= GalleryRepository.FREE_UP_BATCH_LIMIT) break
        }
        if (verifiedUris.isEmpty()) {
            Outcome.Failure(
                firstFailure ?: AppError.Validation("Backed-up items could not be verified in Telegram Saved Messages.")
            )
        } else {
            Outcome.Success(verifiedUris)
        }
    }

    private fun MediaItemEntity.extractVerifiedRoomBackup(): VerifiedRoomBackup? {
        val chatId = telegramChatId?.takeIf { it != 0L }
        val messageId = telegramMessageId?.takeIf { it > 0L }
        val digest = sha256?.takeIf { it.isNotBlank() }
        val token = uploadCorrelationToken?.takeIf { it.isNotBlank() }
        val isSynced = syncState == SyncState.SYNCED && !uploadAttemptUncertain
        val hasAllFields = listOfNotNull(chatId, messageId, digest, token).size == VERIFIED_FIELD_COUNT
        return if (isSynced && hasAllFields) {
            VerifiedRoomBackup(chatId!!, messageId!!, digest!!, token!!)
        } else {
            null
        }
    }

    private data class VerifiedRoomBackup(
        val chatId: Long,
        val messageId: Long,
        val sha256: String,
        val correlationToken: String
    )

    private enum class LocalCopyCheck { MATCHES_BACKUP, EDITED, UNREADABLE }

    private data class ThumbnailWorkItem(val itemId: String, val sourceUri: String, val mediaType: MediaType)

    private data class RebindPair(val oldSnapshot: LocalTrackedSnapshot, val newScanned: ScannedMediaItem)

    private data class AppliedRebinds(
        val reboundIds: Set<String>,
        val reboundSnapshotsByNewUri: Map<String, LocalTrackedSnapshot>
    )

    private data class ScanReconciliationAccum(
        val insertedCount: Int,
        val updatedCount: Int,
        val skippedCount: Int,
        val thumbnailRequests: List<ThumbnailWorkItem>
    )

    private data class DisappearanceAccum(val transitionedCloudOnlyCount: Int, val prunedUnbackedCount: Int)

    private data class ContentSignature(
        val mediaType: MediaType,
        val mimeType: String,
        val sizeBytes: Long,
        val takenAt: Long,
        val width: Int,
        val height: Int,
        val durationMs: Long
    ) {
        fun isIdentifiable(): Boolean = sizeBytes > 0L && takenAt > 0L
    }

    private fun resolveUriMoveRebinds(
        confirmedMissing: List<LocalTrackedSnapshot>,
        unseenScanned: List<ScannedMediaItem>
    ): List<RebindPair> {
        if (confirmedMissing.isEmpty() || unseenScanned.isEmpty()) return emptyList()

        val matchedOldIds = mutableSetOf<String>()
        val matchedNewUris = mutableSetOf<String>()
        val pairs = mutableListOf<RebindPair>()

        // Tier 1: exact name + content signature 1-to-1 match (folder move / MediaStore re-index).
        val oldByNameSig = confirmedMissing.filter { it.signature().isIdentifiable() }
            .groupBy { it.fileName to it.signature() }
        val newByNameSig = unseenScanned.filter { it.signature().isIdentifiable() }
            .groupBy { it.fileName to it.signature() }
        oldByNameSig.forEach { (key, olds) ->
            val news = newByNameSig[key]
            if (olds.size == 1 && news != null && news.size == 1) {
                pairs += RebindPair(olds.single(), news.single())
                matchedOldIds += olds.single().id
                matchedNewUris += news.single().localUri
            }
        }

        // Tier 2: unique content signature 1-to-1 match allowing rename across MediaStore URIs.
        val remainingOldBySig = confirmedMissing
            .filter { it.id !in matchedOldIds && it.signature().isIdentifiable() }
            .groupBy { it.signature() }
        val remainingNewBySig = unseenScanned
            .filter { it.localUri !in matchedNewUris && it.signature().isIdentifiable() }
            .groupBy { it.signature() }
        remainingOldBySig.forEach { (sig, olds) ->
            val news = remainingNewBySig[sig]
            if (olds.size == 1 && news != null && news.size == 1) {
                pairs += RebindPair(olds.single(), news.single())
            }
        }

        return pairs
    }

    private fun LocalTrackedSnapshot.signature(): ContentSignature = ContentSignature(
        mediaType = mediaType,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        takenAt = takenAt,
        width = width,
        height = height,
        durationMs = durationMs
    )

    private fun ScannedMediaItem.signature(): ContentSignature = ContentSignature(
        mediaType = mediaType,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        takenAt = takenAt,
        width = width,
        height = height,
        durationMs = durationMs
    )

    internal companion object {
        const val MAX_ACTIVE_UPLOAD_SNAPSHOT_AGE_MS: Long = 10_000L
        const val CLOUD_DISCOVERY_PAGE_SIZE = 50
        const val CLOUD_DISCOVERY_MAX_PAGES = 10
        const val RESTORE_MARKER_PREFIX_LEN = 8
        const val VERIFIED_FIELD_COUNT = 4
    }
}
