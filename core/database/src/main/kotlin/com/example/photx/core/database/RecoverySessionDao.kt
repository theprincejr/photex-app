package com.example.photx.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.example.photx.core.model.RecoveryStatus
import kotlinx.coroutines.flow.Flow

public sealed interface RecoveryLeaseResult {
    public data class Acquired(val session: RecoverySessionEntity, val fencingToken: Long) : RecoveryLeaseResult

    public data class Busy(val currentOwner: String?, val expiresAtEpochMs: Long) : RecoveryLeaseResult
}

public sealed interface RecoveryPageCommitResult {
    public data class Committed(val session: RecoverySessionEntity) : RecoveryPageCommitResult

    public data object FencedOrExpired : RecoveryPageCommitResult
}

public data class RecoveryPageItemAction(
    val cloudMessageId: Long,
    val discoveredEntity: MediaItemEntity,
    val promotionEvidence: VerifiedLocalPromotionEvidence? = null,
    val conflict: RecoveryIntegrityConflictEntity? = null
)

@Dao
@Suppress("TooManyFunctions")
public abstract class RecoverySessionDao {
    private class FencedRollbackException : RuntimeException()

    @Query("DELETE FROM processed_recovery_messages WHERE account_user_id = :accountUserId AND chat_id = :chatId")
    protected abstract suspend fun deleteProcessedMessagesForAccount(accountUserId: Long, chatId: Long): Int

    @Query("SELECT * FROM recovery_sessions ORDER BY updated_at_epoch_ms DESC LIMIT 1")
    public abstract fun observeLatestSession(): Flow<RecoverySessionEntity?>

    @Query("SELECT * FROM recovery_sessions WHERE session_id = :sessionId LIMIT 1")
    public abstract suspend fun getSession(sessionId: String): RecoverySessionEntity?

    @Query(
        "SELECT * FROM recovery_sessions WHERE status IN ('RUNNING', 'PAUSED', 'FAILED') " +
            "AND retryable = 1 AND (lease_owner IS NULL OR lease_expires_at_epoch_ms <= :nowEpochMs)"
    )
    public abstract suspend fun findResumableUnownedSessions(nowEpochMs: Long): List<RecoverySessionEntity>

    @Query("SELECT * FROM recovery_integrity_conflicts ORDER BY detected_at_epoch_ms DESC")
    public abstract suspend fun getAllIntegrityConflicts(): List<RecoveryIntegrityConflictEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertSessionIgnore(session: RecoverySessionEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertProcessedMessageIgnore(entity: ProcessedRecoveryMessageEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertConflictIgnore(entity: RecoveryIntegrityConflictEntity): Long

    @Query(
        "UPDATE recovery_sessions SET " +
            "status = 'RUNNING', " +
            "lease_owner = :owner, " +
            "fencing_token = fencing_token + 1, " +
            "lease_expires_at_epoch_ms = :expiresAtEpochMs, " +
            "high_water_message_id = CASE WHEN high_water_message_id = 0 THEN :highWaterMessageId " +
            "ELSE high_water_message_id END, " +
            "start_epoch_ms = CASE WHEN :resetSession = 1 THEN :nowEpochMs ELSE start_epoch_ms END, " +
            "next_cursor_message_id = CASE WHEN :resetSession = 1 THEN 0 ELSE next_cursor_message_id END, " +
            "in_catch_up_phase = CASE WHEN :resetSession = 1 THEN 0 ELSE in_catch_up_phase END, " +
            "discovered_count = CASE WHEN :resetSession = 1 THEN 0 ELSE discovered_count END, " +
            "matched_existing_count = CASE WHEN :resetSession = 1 THEN 0 ELSE matched_existing_count END, " +
            "matched_local_promoted_count = " +
            "CASE WHEN :resetSession = 1 THEN 0 ELSE matched_local_promoted_count END, " +
            "inserted_cloud_only_count = CASE WHEN :resetSession = 1 THEN 0 ELSE inserted_cloud_only_count END, " +
            "duplicate_skipped_count = CASE WHEN :resetSession = 1 THEN 0 ELSE duplicate_skipped_count END, " +
            "ignored_non_photx_count = CASE WHEN :resetSession = 1 THEN 0 ELSE ignored_non_photx_count END, " +
            "integrity_conflict_count = CASE WHEN :resetSession = 1 THEN 0 ELSE integrity_conflict_count END, " +
            "failed_count = CASE WHEN :resetSession = 1 THEN 0 ELSE failed_count END, " +
            "retryable = 1, " +
            "last_error = NULL, " +
            "completed_at_epoch_ms = CASE WHEN :resetSession = 1 THEN NULL ELSE completed_at_epoch_ms END, " +
            "updated_at_epoch_ms = :nowEpochMs " +
            "WHERE session_id = :sessionId AND (lease_owner IS NULL OR lease_owner = :owner " +
            "OR lease_expires_at_epoch_ms <= :nowEpochMs)"
    )
    @Suppress("LongParameterList")
    protected abstract suspend fun acquireLeaseCas(
        sessionId: String,
        owner: String,
        nowEpochMs: Long,
        expiresAtEpochMs: Long,
        highWaterMessageId: Long,
        resetSession: Boolean
    ): Int

    @Query(
        "UPDATE recovery_sessions SET " +
            "high_water_message_id = CASE WHEN high_water_message_id = 0 THEN :highWaterMessageId " +
            "ELSE high_water_message_id END, " +
            "next_cursor_message_id = :nextCursorMessageId, " +
            "in_catch_up_phase = :inCatchUpPhase, " +
            "status = :nextStatus, " +
            "discovered_count = discovered_count + :discoveredDelta, " +
            "matched_existing_count = matched_existing_count + :matchedExistingDelta, " +
            "matched_local_promoted_count = matched_local_promoted_count + :matchedLocalPromotedDelta, " +
            "inserted_cloud_only_count = inserted_cloud_only_count + :insertedCloudOnlyDelta, " +
            "duplicate_skipped_count = duplicate_skipped_count + :duplicateSkippedDelta, " +
            "ignored_non_photx_count = ignored_non_photx_count + :ignoredNonPhotxDelta, " +
            "integrity_conflict_count = integrity_conflict_count + :integrityConflictDelta, " +
            "failed_count = failed_count + :failedDelta, " +
            "lease_expires_at_epoch_ms = :newExpiresAtEpochMs, " +
            "lease_owner = CASE WHEN :isCompleted = 1 THEN NULL ELSE lease_owner END, " +
            "updated_at_epoch_ms = :nowEpochMs, " +
            "completed_at_epoch_ms = CASE WHEN :isCompleted = 1 THEN :nowEpochMs ELSE completed_at_epoch_ms END " +
            "WHERE session_id = :sessionId AND lease_owner = :leaseOwner " +
            "AND fencing_token = :fencingToken AND lease_expires_at_epoch_ms > :nowEpochMs"
    )
    @Suppress("LongParameterList")
    protected abstract suspend fun updateSessionPageProgressCas(
        sessionId: String,
        leaseOwner: String,
        fencingToken: Long,
        nowEpochMs: Long,
        newExpiresAtEpochMs: Long,
        nextCursorMessageId: Long,
        highWaterMessageId: Long,
        inCatchUpPhase: Boolean,
        nextStatus: RecoveryStatus,
        isCompleted: Boolean,
        discoveredDelta: Int,
        matchedExistingDelta: Int,
        matchedLocalPromotedDelta: Int,
        insertedCloudOnlyDelta: Int,
        duplicateSkippedDelta: Int,
        ignoredNonPhotxDelta: Int,
        integrityConflictDelta: Int,
        failedDelta: Int
    ): Int

    @Query(
        "UPDATE recovery_sessions SET " +
            "lease_owner = NULL, " +
            "status = :status, " +
            "retryable = :retryable, " +
            "last_error = :lastError, " +
            "last_retry_epoch_ms = CASE WHEN :status = 'FAILED' THEN :nowEpochMs ELSE last_retry_epoch_ms END, " +
            "updated_at_epoch_ms = :nowEpochMs " +
            "WHERE session_id = :sessionId AND lease_owner = :leaseOwner AND fencing_token = :fencingToken"
    )
    @Suppress("LongParameterList")
    public abstract suspend fun releaseLease(
        sessionId: String,
        leaseOwner: String,
        fencingToken: Long,
        status: RecoveryStatus,
        retryable: Boolean,
        lastError: String?,
        nowEpochMs: Long
    ): Int

    @Transaction
    @Suppress("LongParameterList")
    public open suspend fun tryAcquireLease(
        sessionId: String,
        accountUserId: Long,
        chatId: Long,
        owner: String,
        nowEpochMs: Long,
        leaseDurationMs: Long,
        highWaterMessageId: Long,
        restartFromScratch: Boolean
    ): RecoveryLeaseResult {
        insertSessionIgnore(
            RecoverySessionEntity(
                sessionId = sessionId,
                accountUserId = accountUserId,
                chatId = chatId,
                status = RecoveryStatus.IDLE,
                startEpochMs = nowEpochMs,
                highWaterMessageId = highWaterMessageId,
                nextCursorMessageId = 0L,
                updatedAtEpochMs = nowEpochMs
            )
        )
        val existing = getSession(sessionId)
        val shouldReset = restartFromScratch ||
            existing?.status == RecoveryStatus.IDLE ||
            existing?.status == RecoveryStatus.COMPLETED
        if (shouldReset) {
            deleteProcessedMessagesForAccount(accountUserId, chatId)
        }
        val updated = acquireLeaseCas(
            sessionId = sessionId,
            owner = owner,
            nowEpochMs = nowEpochMs,
            expiresAtEpochMs = nowEpochMs + leaseDurationMs,
            highWaterMessageId = highWaterMessageId,
            resetSession = shouldReset
        )
        val current = getSession(sessionId)!!
        return if (updated == 1) {
            RecoveryLeaseResult.Acquired(session = current, fencingToken = current.fencingToken)
        } else {
            RecoveryLeaseResult.Busy(
                currentOwner = current.leaseOwner,
                expiresAtEpochMs = current.leaseExpiresAtEpochMs
            )
        }
    }

    /**
     * Atomically commits one recovery page (media upserts, processed message ids, integrity
     * conflicts, counters, and cursor) ONLY if `(leaseOwner, fencingToken, leaseExpiresAtEpochMs)`
     * is still valid inside this Room transaction; otherwise rolls back every row.
     */
    @Suppress("LongParameterList", "ThrowsCount")
    public open suspend fun commitRecoveryPageAtomically(
        mediaDao: MediaDao,
        sessionId: String,
        accountUserId: Long,
        chatId: Long,
        leaseOwner: String,
        fencingToken: Long,
        nowEpochMs: Long,
        leaseDurationMs: Long,
        nextCursorMessageId: Long,
        highWaterMessageId: Long = 0L,
        inCatchUpPhase: Boolean,
        nextStatus: RecoveryStatus,
        ignoredNonPhotxDelta: Int,
        actions: List<RecoveryPageItemAction>
    ): RecoveryPageCommitResult = try {
        val updated = executeAtomicPageTransaction(
            mediaDao = mediaDao,
            sessionId = sessionId,
            accountUserId = accountUserId,
            chatId = chatId,
            leaseOwner = leaseOwner,
            fencingToken = fencingToken,
            nowEpochMs = nowEpochMs,
            leaseDurationMs = leaseDurationMs,
            nextCursorMessageId = nextCursorMessageId,
            highWaterMessageId = highWaterMessageId,
            inCatchUpPhase = inCatchUpPhase,
            nextStatus = nextStatus,
            ignoredNonPhotxDelta = ignoredNonPhotxDelta,
            actions = actions
        )
        RecoveryPageCommitResult.Committed(updated)
    } catch (_: FencedRollbackException) {
        RecoveryPageCommitResult.FencedOrExpired
    }

    @Transaction
    @Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
    protected open suspend fun executeAtomicPageTransaction(
        mediaDao: MediaDao,
        sessionId: String,
        accountUserId: Long,
        chatId: Long,
        leaseOwner: String,
        fencingToken: Long,
        nowEpochMs: Long,
        leaseDurationMs: Long,
        nextCursorMessageId: Long,
        highWaterMessageId: Long = 0L,
        inCatchUpPhase: Boolean,
        nextStatus: RecoveryStatus,
        ignoredNonPhotxDelta: Int,
        actions: List<RecoveryPageItemAction>
    ): RecoverySessionEntity {
        val current = getSession(sessionId)
        val leaseValid = current != null &&
            current.leaseOwner == leaseOwner &&
            current.fencingToken == fencingToken &&
            current.leaseExpiresAtEpochMs > nowEpochMs
        if (!leaseValid) throw FencedRollbackException()

        var discovered = 0
        var matchedExisting = 0
        var matchedPromoted = 0
        var insertedCloudOnly = 0
        var duplicateSkipped = 0
        var conflictAdded = 0

        for (action in actions) {
            val insertedMsg = insertProcessedMessageIgnore(
                ProcessedRecoveryMessageEntity(
                    accountUserId = accountUserId,
                    chatId = chatId,
                    messageId = action.cloudMessageId,
                    processedAtEpochMs = nowEpochMs
                )
            )
            if (insertedMsg == -1L) continue // Already processed in a prior committed page
            discovered += 1
            if (action.conflict != null) {
                if (insertConflictIgnore(action.conflict) != -1L) {
                    conflictAdded += 1
                }
                if (mediaDao.insertIndependentCloudOnlyIfAbsent(action.discoveredEntity)) {
                    insertedCloudOnly += 1
                } else {
                    matchedExisting += 1
                }
            } else {
                when (
                    mediaDao.upsertDiscoveredCloudOnly(
                        action.discoveredEntity,
                        promotionEvidence = action.promotionEvidence
                    )
                ) {
                    CloudOnlyUpsertResult.MATCHED_EXISTING -> matchedExisting += 1
                    CloudOnlyUpsertResult.MATCHED_LOCAL_PROMOTED -> matchedPromoted += 1
                    CloudOnlyUpsertResult.DUPLICATE_CLOUD_SKIPPED -> duplicateSkipped += 1
                    CloudOnlyUpsertResult.INSERTED_CLOUD_ONLY -> insertedCloudOnly += 1
                }
            }
        }

        val rows = updateSessionPageProgressCas(
            sessionId = sessionId,
            leaseOwner = leaseOwner,
            fencingToken = fencingToken,
            nowEpochMs = nowEpochMs,
            newExpiresAtEpochMs = nowEpochMs + leaseDurationMs,
            nextCursorMessageId = nextCursorMessageId,
            highWaterMessageId = highWaterMessageId,
            inCatchUpPhase = inCatchUpPhase,
            nextStatus = nextStatus,
            isCompleted = nextStatus == RecoveryStatus.COMPLETED,
            discoveredDelta = discovered,
            matchedExistingDelta = matchedExisting,
            matchedLocalPromotedDelta = matchedPromoted,
            insertedCloudOnlyDelta = insertedCloudOnly,
            duplicateSkippedDelta = duplicateSkipped,
            ignoredNonPhotxDelta = ignoredNonPhotxDelta,
            integrityConflictDelta = conflictAdded,
            failedDelta = 0
        )
        if (rows != 1) throw FencedRollbackException()
        return getSession(sessionId)!!
    }
}
