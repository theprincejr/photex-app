package com.example.photx.core.database

import androidx.paging.PagingSource
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.example.photx.core.model.MediaType
import com.example.photx.core.model.SyncState
import com.example.photx.core.model.SyncStateTransitionResult
import com.example.photx.core.model.SyncStateTransitionValidator
import kotlinx.coroutines.flow.Flow

/**
 * Validated local MediaStore metadata payload used for safe gallery reconciliation.
 *
 * Intentionally excludes `syncState`, `sha256`, and remote Telegram columns so MediaStore scans
 * can never overwrite persisted backup state.
 */
public data class LocalMediaDiscovery(
    val id: String,
    val localUri: String,
    val mediaType: MediaType,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val takenAt: Long,
    val folderId: String? = null,
    val dateModifiedEpochMs: Long = 0L,
    val generationModified: Long? = null
) {
    init {
        require(id.isNotBlank()) { "LocalMediaDiscovery id must not be blank." }
        require(localUri.isNotBlank()) { "LocalMediaDiscovery localUri must not be blank." }
        require(fileName.isNotBlank()) { "LocalMediaDiscovery fileName must not be blank." }
        require(mimeType.isNotBlank()) { "LocalMediaDiscovery mimeType must not be blank." }
        require(sizeBytes >= 0L) { "LocalMediaDiscovery sizeBytes must be non-negative." }
        require(width >= 0) { "LocalMediaDiscovery width must be non-negative." }
        require(height >= 0) { "LocalMediaDiscovery height must be non-negative." }
        require(durationMs >= 0L) { "LocalMediaDiscovery durationMs must be non-negative." }
    }

    internal fun toNewEntity(): MediaItemEntity = MediaItemEntity(
        id = id,
        localUri = localUri,
        mediaType = mediaType,
        fileName = fileName,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        width = width,
        height = height,
        durationMs = durationMs,
        takenAt = takenAt,
        syncState = SyncState.LOCAL_ONLY,
        folderId = folderId,
        dateModifiedEpochMs = dateModifiedEpochMs,
        generationModified = generationModified
    )

    internal fun toMetadataPatch(existingId: String): LocalMediaPatch = LocalMediaPatch(
        id = existingId,
        mediaType = mediaType,
        fileName = fileName,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        width = width,
        height = height,
        durationMs = durationMs,
        takenAt = takenAt,
        folderId = folderId,
        dateModifiedEpochMs = dateModifiedEpochMs,
        generationModified = generationModified
    )
}

/**
 * Partial Room update projection updating only non-key local file metadata columns on `media_items`.
 */
@ConsistentCopyVisibility
public data class LocalMediaPatch internal constructor(
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "media_type")
    val mediaType: MediaType,
    @ColumnInfo(name = "file_name")
    val fileName: String,
    @ColumnInfo(name = "mime_type")
    val mimeType: String,
    @ColumnInfo(name = "size_bytes")
    val sizeBytes: Long,
    @ColumnInfo(name = "width")
    val width: Int,
    @ColumnInfo(name = "height")
    val height: Int,
    @ColumnInfo(name = "duration_ms")
    val durationMs: Long,
    @ColumnInfo(name = "taken_at")
    val takenAt: Long,
    @ColumnInfo(name = "folder_id")
    val folderId: String? = null,
    @ColumnInfo(name = "date_modified_ms")
    val dateModifiedEpochMs: Long = 0L,
    @ColumnInfo(name = "generation_modified")
    val generationModified: Long? = null
)

/**
 * Validated evidence proving that [localMediaId]'s actual current local file bytes hash to
 * [verifiedLocalSha256] matching the remote `#photx v1` backup. Local promotion is impossible
 * without this evidence.
 */
public data class VerifiedLocalPromotionEvidence(val localMediaId: String, val verifiedLocalSha256: String) {
    init {
        require(localMediaId.isNotBlank()) { "localMediaId must not be blank." }
        require(verifiedLocalSha256.isNotBlank()) { "verifiedLocalSha256 must not be blank." }
    }
}

/**
 * Typed result describing whether [MediaDao.upsertLocalMedia] created a new `LOCAL_ONLY` row
 * or refreshed local metadata on an existing record while preserving backup columns.
 */
public sealed interface LocalMediaUpsertResult {
    public val itemId: String

    public data class Inserted(override val itemId: String) : LocalMediaUpsertResult

    public data class MetadataUpdated(override val itemId: String) : LocalMediaUpsertResult
}

/**
 * Outcome of reconciling a remote `#photx v1` backup into Room.
 */
public enum class CloudOnlyUpsertResult {
    MATCHED_EXISTING,
    MATCHED_LOCAL_PROMOTED,
    DUPLICATE_CLOUD_SKIPPED,
    INSERTED_CLOUD_ONLY
}

/**
 * Aggregate Row counts grouped by sync state and uncertain upload status.
 */
public data class MediaBackupCountsTuple(
    public val totalCount: Int,
    public val localOnlyCount: Int,
    public val queuedCount: Int,
    public val uploadingCount: Int,
    public val syncedCount: Int,
    public val cloudOnlyCount: Int,
    public val failedCount: Int,
    public val waitingForReconciliationCount: Int
)

/**
 * Aggregate count and reclaimable bytes of `SYNCED` local media eligible for Free Up Space.
 */
public data class FreeUpSpaceTuple(public val itemCount: Int, public val totalBytes: Long)

/**
 * Room DAO for indexed media timeline queries, local MediaStore reconciliation, and lookups.
 *
 * Raw full-row `@Upsert` is intentionally absent so local scans cannot reset `sync_state` or
 * overwrite `sha256` / Telegram references. All state transitions go through [SyncStateDao].
 */
@Dao
@Suppress("TooManyFunctions")
public abstract class MediaDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertLocalIgnore(item: MediaItemEntity): Long

    @Update(entity = MediaItemEntity::class)
    protected abstract suspend fun updateLocalMetadataPatch(patch: LocalMediaPatch): Int

    @Query(
        "UPDATE media_items SET sha256 = NULL " +
            "WHERE id = :id AND sync_state IN ('LOCAL_ONLY', 'QUEUED', 'UPLOADING', 'FAILED')"
    )
    protected abstract suspend fun clearSha256OnSourceChange(id: String): Int

    /**
     * Safely reconciles a discovered local MediaStore record into Room.
     *
     * Inserts new items strictly in [SyncState.LOCAL_ONLY]. Existing records matched by `local_uri`
     * refresh only local file metadata while preserving `id`, `sync_state`, and Telegram
     * references, and invalidate `sha256` on unsynced rows if `size_bytes` or `taken_at` changed.
     */
    @Transaction
    public open suspend fun upsertLocalMedia(discovery: LocalMediaDiscovery): LocalMediaUpsertResult {
        val existingByUri = findByLocalUri(discovery.localUri)
        val target = existingByUri ?: if (insertLocalIgnore(discovery.toNewEntity()) != -1L) {
            return LocalMediaUpsertResult.Inserted(discovery.id)
        } else {
            findByLocalUri(discovery.localUri) ?: error(
                "Local media insert failed due to primary-key collision for id=${discovery.id} " +
                    "without matching local_uri=${discovery.localUri}"
            )
        }
        updateLocalMetadataPatch(discovery.toMetadataPatch(existingId = target.id))
        val baseChanged = target.sizeBytes != discovery.sizeBytes || target.takenAt != discovery.takenAt
        val modChanged = target.dateModifiedEpochMs != discovery.dateModifiedEpochMs ||
            target.generationModified != discovery.generationModified
        if (baseChanged || modChanged) {
            clearSha256OnSourceChange(target.id)
        }
        return LocalMediaUpsertResult.MetadataUpdated(target.id)
    }

    @Query("SELECT * FROM media_items WHERE dedup_canonical_id IS NULL ORDER BY taken_at DESC, id DESC")
    public abstract fun observeTimelinePagingSource(): PagingSource<Int, MediaItemEntity>

    @Query("SELECT COUNT(*) FROM media_items WHERE dedup_canonical_id IS NULL")
    public abstract fun observeTotalCount(): Flow<Int>

    @Query("SELECT * FROM media_items WHERE id = :id LIMIT 1")
    public abstract suspend fun getById(id: String): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE local_uri = :localUri LIMIT 1")
    public abstract suspend fun findByLocalUri(localUri: String): MediaItemEntity?

    @Query(
        "SELECT * FROM media_items WHERE sha256 = :sha256 AND dedup_canonical_id IS NULL " +
            "ORDER BY CASE WHEN local_uri IS NOT NULL THEN 0 ELSE 1 END, taken_at DESC, id DESC"
    )
    public abstract suspend fun findBySha256(sha256: String): List<MediaItemEntity>

    @Query(
        "SELECT * FROM media_items WHERE upload_correlation_token = :token AND dedup_canonical_id IS NULL LIMIT 1"
    )
    public abstract suspend fun findByCorrelationToken(token: String): MediaItemEntity?

    @Query(
        "SELECT * FROM media_items WHERE local_uri IS NOT NULL AND (sha256 IS NULL OR sha256 = '') " +
            "AND dedup_canonical_id IS NULL"
    )
    public abstract suspend fun findLocalItemsMissingSha256(): List<MediaItemEntity>

    @Query("UPDATE media_items SET sha256 = :sha256 WHERE id = :id AND (sha256 IS NULL OR sha256 = '')")
    public abstract suspend fun updateLocalSha256IfMissing(id: String, sha256: String): Int

    @Query(
        "SELECT * FROM media_items WHERE telegram_chat_id = :chatId AND telegram_message_id = :messageId LIMIT 1"
    )
    public abstract suspend fun findByTelegramRef(chatId: Long, messageId: Long): MediaItemEntity?

    @Query(
        "UPDATE media_items SET telegram_thumb_file_id = :thumbFileId " +
            "WHERE id = :id AND (telegram_thumb_file_id IS NULL OR telegram_thumb_file_id != :thumbFileId)"
    )
    public abstract suspend fun updateTelegramThumbFileId(id: String, thumbFileId: Int): Int

    @Query(
        "UPDATE media_items SET " +
            "sha256 = COALESCE(NULLIF(sha256, ''), :sha256), " +
            "sync_state = 'SYNCED', " +
            "telegram_chat_id = :chatId, " +
            "telegram_message_id = :messageId, " +
            "telegram_file_id = COALESCE(:fileId, telegram_file_id), " +
            "telegram_thumb_file_id = COALESCE(:thumbFileId, telegram_thumb_file_id), " +
            "upload_correlation_token = COALESCE(NULLIF(upload_correlation_token, ''), :correlationToken), " +
            "upload_attempt_uncertain = 0 " +
            "WHERE id = :id AND local_uri IS NOT NULL AND sync_state = :expectedState"
    )
    @Suppress("LongParameterList")
    protected abstract suspend fun promoteLocalMatchToSynced(
        id: String,
        expectedState: SyncState,
        sha256: String,
        chatId: Long,
        messageId: Long,
        fileId: Int?,
        thumbFileId: Int?,
        correlationToken: String?
    ): Int

    @Query(
        "SELECT * FROM media_items WHERE sync_state = 'CLOUD_ONLY' AND dedup_canonical_id IS NULL " +
            "ORDER BY taken_at DESC, id DESC"
    )
    public abstract suspend fun findCloudOnlyItems(): List<MediaItemEntity>

    @Transaction
    public open suspend fun insertIndependentCloudOnlyIfAbsent(entity: MediaItemEntity): Boolean {
        val chatId = entity.telegramChatId
        val messageId = entity.telegramMessageId
        val alreadyExists = chatId != null && messageId != null && findByTelegramRef(chatId, messageId) != null
        return if (alreadyExists) {
            false
        } else {
            insertLocalIgnore(entity) != -1L
        }
    }

    @Transaction
    public open suspend fun upsertDiscoveredCloudOnly(
        discovered: MediaItemEntity,
        promotionEvidence: VerifiedLocalPromotionEvidence? = null
    ): CloudOnlyUpsertResult {
        val existing = resolveCanonicalExistingForDiscovery(discovered)
        val evidenceValid = promotionEvidence != null &&
            existing != null &&
            promotionEvidence.localMediaId == existing.id &&
            !discovered.sha256.isNullOrBlank() &&
            promotionEvidence.verifiedLocalSha256.equals(discovered.sha256, ignoreCase = true)
        return when {
            existing == null -> {
                insertLocalIgnore(discovered)
                CloudOnlyUpsertResult.INSERTED_CLOUD_ONLY
            }

            evidenceValid && canPromoteLocalMatch(existing, discovered) -> {
                val validation = SyncStateTransitionValidator.validateReconciliation(
                    from = existing.syncState,
                    to = SyncState.SYNCED,
                    hasVerifiedRemoteEvidence = true
                )
                if (validation !is SyncStateTransitionResult.Allowed) {
                    return CloudOnlyUpsertResult.MATCHED_EXISTING
                }
                val rows = promoteLocalMatchToSynced(
                    id = existing.id,
                    expectedState = existing.syncState,
                    sha256 = discovered.sha256.orEmpty(),
                    chatId = discovered.telegramChatId!!,
                    messageId = discovered.telegramMessageId!!,
                    fileId = discovered.telegramFileId,
                    thumbFileId = discovered.telegramThumbFileId,
                    correlationToken = discovered.uploadCorrelationToken
                )
                if (rows == 1) CloudOnlyUpsertResult.MATCHED_LOCAL_PROMOTED else CloudOnlyUpsertResult.MATCHED_EXISTING
            }

            isDuplicateRemoteRef(existing, discovered) -> CloudOnlyUpsertResult.DUPLICATE_CLOUD_SKIPPED

            else -> {
                val remoteThumbId = discovered.telegramThumbFileId
                if (remoteThumbId != null && existing.telegramThumbFileId != remoteThumbId) {
                    updateTelegramThumbFileId(existing.id, remoteThumbId)
                }
                CloudOnlyUpsertResult.MATCHED_EXISTING
            }
        }
    }

    public suspend fun findCanonicalMatchForRecovery(
        accountUserId: Long,
        correlationToken: String?,
        chatId: Long,
        messageId: Long,
        sha256: String
    ): MediaItemEntity? {
        val byToken = correlationToken?.takeIf { it.isNotBlank() }?.let { findByCorrelationToken(it) }
            ?.takeIf { it.matchesAccountScope(accountUserId) }
        val byRef = findByTelegramRef(chatId, messageId)
            ?.takeIf { it.matchesAccountScope(accountUserId) }
        val bySha = sha256.takeIf { it.isNotBlank() }?.let {
            findBySha256(it).firstOrNull { candidate -> candidate.matchesAccountScope(accountUserId) }
        }
        val matched = byToken ?: byRef ?: bySha ?: return null
        val canonicalId = matched.dedupCanonicalId
        return if (canonicalId != null) getById(canonicalId) ?: matched else matched
    }

    private fun MediaItemEntity.matchesAccountScope(accountUserId: Long): Boolean =
        syncState in setOf(SyncState.LOCAL_ONLY, SyncState.QUEUED, SyncState.FAILED) ||
            telegramAccountUserId == null ||
            telegramAccountUserId == accountUserId

    private suspend fun resolveCanonicalExistingForDiscovery(discovered: MediaItemEntity): MediaItemEntity? {
        val scopeId = discovered.telegramAccountUserId
        val byToken = discovered.uploadCorrelationToken?.takeIf { it.isNotBlank() }?.let {
            findByCorrelationToken(it)
        }?.takeIf { scopeId == null || it.matchesAccountScope(scopeId) }
        val byRef = if (discovered.telegramChatId != null && discovered.telegramMessageId != null) {
            findByTelegramRef(discovered.telegramChatId, discovered.telegramMessageId)
        } else {
            null
        }?.takeIf { scopeId == null || it.matchesAccountScope(scopeId) }
        val bySha = discovered.sha256?.takeIf { it.isNotBlank() }?.let {
            findBySha256(it).firstOrNull { candidate ->
                scopeId == null || candidate.matchesAccountScope(scopeId)
            }
        }
        val matched = byToken ?: byRef ?: bySha ?: return null
        val canonicalId = matched.dedupCanonicalId
        return if (canonicalId != null) getById(canonicalId) ?: matched else matched
    }

    private fun canPromoteLocalMatch(existing: MediaItemEntity, discovered: MediaItemEntity): Boolean =
        existing.localUri != null &&
            existing.syncState in PROMOTABLE_LOCAL_STATES &&
            !discovered.sha256.isNullOrBlank() &&
            discovered.telegramChatId != null &&
            discovered.telegramChatId != 0L &&
            discovered.telegramMessageId != null &&
            discovered.telegramMessageId > 0L

    private fun isDuplicateRemoteRef(existing: MediaItemEntity, discovered: MediaItemEntity): Boolean {
        val existingChat = existing.telegramChatId
        val existingMsg = existing.telegramMessageId
        val newChat = discovered.telegramChatId
        val newMsg = discovered.telegramMessageId
        return existingChat != null && existingChat != 0L &&
            existingMsg != null && existingMsg > 0L &&
            newChat != null && newMsg != null &&
            (existingChat != newChat || existingMsg != newMsg)
    }

    private companion object {
        val PROMOTABLE_LOCAL_STATES = setOf(SyncState.LOCAL_ONLY, SyncState.QUEUED, SyncState.FAILED)
    }

    @Query(
        "UPDATE media_items SET sync_state = 'LOCAL_ONLY', sha256 = NULL, telegram_chat_id = NULL, " +
            "telegram_message_id = NULL, telegram_file_id = NULL, telegram_thumb_file_id = NULL, " +
            "telegram_account_user_id = NULL, upload_correlation_token = NULL, " +
            "upload_attempt_uncertain = 0, dedup_canonical_id = NULL, queue_origin = 'MANUAL' " +
            "WHERE id = :id AND sync_state = 'SYNCED' AND local_uri = :expectedLocalUri AND sha256 = :expectedSha256"
    )
    protected abstract suspend fun resetEditedToLocalOnly(
        id: String,
        expectedLocalUri: String,
        expectedSha256: String
    ): Int

    @Query("UPDATE media_items SET dedup_canonical_id = :newCanonicalId WHERE dedup_canonical_id = :oldCanonicalId")
    protected abstract suspend fun repointDuplicates(oldCanonicalId: String, newCanonicalId: String): Int

    /**
     * Separates a `SYNCED` item from its backup after its local bytes were found to differ from
     * [expectedSha256]. The edited file becomes `LOCAL_ONLY` so it can be backed up, and the backed-up
     * original is kept as its own `CLOUD_ONLY` item. Returns `false` if the row changed concurrently.
     */
    @Transaction
    public open suspend fun detachEditedLocalCopy(
        id: String,
        expectedLocalUri: String,
        expectedSha256: String,
        cloudItemId: String?
    ): Boolean {
        val original = getById(id)
        val detached = original != null && resetEditedToLocalOnly(id, expectedLocalUri, expectedSha256) == 1
        if (detached && cloudItemId != null) {
            // Size is unknown (0): the row may already describe the edited file. SHA-256 still verifies restores.
            val cloudItem = original.copy(
                id = cloudItemId,
                localUri = null,
                localThumbPath = null,
                sizeBytes = 0L,
                syncState = SyncState.CLOUD_ONLY,
                folderId = null,
                dateModifiedEpochMs = 0L,
                generationModified = null
            )
            check(insertLocalIgnore(cloudItem) != -1L) { "Unable to preserve original cloud backup for id=$id." }
            repointDuplicates(oldCanonicalId = id, newCanonicalId = cloudItemId)
        }
        return detached
    }

    @Query("SELECT * FROM media_items WHERE sync_state = :syncState ORDER BY taken_at ASC, id ASC LIMIT 1")
    public abstract suspend fun findNextBySyncState(syncState: SyncState): MediaItemEntity?

    @Query("UPDATE media_items SET local_thumb_path = :localThumbPath WHERE id = :id")
    public abstract suspend fun updateLocalThumbPath(id: String, localThumbPath: String?): Int

    @Query(
        "UPDATE media_items SET local_uri = :localUri, sync_state = 'SYNCED', upload_attempt_uncertain = 0 " +
            "WHERE id = :id AND sync_state = :expectedState"
    )
    protected abstract suspend fun applyRestoredToDeviceCas(id: String, localUri: String, expectedState: SyncState): Int

    /**
     * Atomically validates `CLOUD_ONLY -> SYNCED` via [SyncStateTransitionValidator] and applies
     * the CAS update, returning a typed [MediaStateMutationResult].
     */
    @Transaction
    public open suspend fun markRestoredToDevice(id: String, localUri: String): MediaStateMutationResult {
        val current = getById(id)
            ?: return MediaStateMutationResult.StaleOrConcurrentModification(
                itemId = id,
                expectedState = SyncState.CLOUD_ONLY,
                actualState = null
            )
        return when (val validation = SyncStateTransitionValidator.validate(current.syncState, SyncState.SYNCED)) {
            is SyncStateTransitionResult.Rejected -> MediaStateMutationResult.RejectedTransition(validation)

            is SyncStateTransitionResult.Allowed -> {
                val rows = applyRestoredToDeviceCas(
                    id = id,
                    localUri = localUri,
                    expectedState = current.syncState
                )
                if (rows == 1) {
                    MediaStateMutationResult.Applied(
                        from = current.syncState,
                        to = SyncState.SYNCED
                    )
                } else {
                    MediaStateMutationResult.StaleOrConcurrentModification(
                        itemId = id,
                        expectedState = current.syncState,
                        actualState = getById(id)?.syncState
                    )
                }
            }
        }
    }

    @Query(
        "SELECT " +
            "COUNT(*) AS totalCount, " +
            "COALESCE(SUM(CASE WHEN sync_state = 'LOCAL_ONLY' THEN 1 ELSE 0 END), 0) AS localOnlyCount, " +
            "COALESCE(SUM(CASE WHEN sync_state = 'QUEUED' THEN 1 ELSE 0 END), 0) AS queuedCount, " +
            "COALESCE(SUM(CASE WHEN sync_state = 'UPLOADING' AND upload_attempt_uncertain = 0 THEN 1 ELSE 0 END), 0) " +
            "AS uploadingCount, " +
            "COALESCE(SUM(CASE WHEN sync_state = 'SYNCED' THEN 1 ELSE 0 END), 0) AS syncedCount, " +
            "COALESCE(SUM(CASE WHEN sync_state = 'CLOUD_ONLY' THEN 1 ELSE 0 END), 0) AS cloudOnlyCount, " +
            "COALESCE(SUM(CASE WHEN sync_state = 'FAILED' AND upload_attempt_uncertain = 0 THEN 1 ELSE 0 END), 0) " +
            "AS failedCount, " +
            "COALESCE(SUM(CASE WHEN upload_attempt_uncertain = 1 THEN 1 ELSE 0 END), 0) " +
            "AS waitingForReconciliationCount " +
            "FROM media_items WHERE dedup_canonical_id IS NULL"
    )
    public abstract fun observeBackupStatusCounts(): Flow<MediaBackupCountsTuple>

    @Query(
        "SELECT COUNT(*) AS itemCount, COALESCE(SUM(size_bytes), 0) AS totalBytes " +
            "FROM media_items " +
            "WHERE sync_state = 'SYNCED' AND local_uri IS NOT NULL AND dedup_canonical_id IS NULL"
    )
    public abstract fun observeFreeUpSpaceSummary(): Flow<FreeUpSpaceTuple>

    @Query(
        "SELECT * FROM media_items " +
            "WHERE sync_state = 'SYNCED' AND local_uri IS NOT NULL AND dedup_canonical_id IS NULL " +
            "ORDER BY taken_at ASC, id ASC"
    )
    public abstract suspend fun findFreeUpEligibleItems(): List<MediaItemEntity>

    @Query(
        "SELECT * FROM media_items " +
            "WHERE folder_id = :folderId AND dedup_canonical_id IS NULL " +
            "ORDER BY taken_at DESC, id DESC"
    )
    public abstract fun observeByFolder(folderId: String): Flow<List<MediaItemEntity>>
}
