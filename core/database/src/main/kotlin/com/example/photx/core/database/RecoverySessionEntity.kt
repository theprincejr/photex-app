package com.example.photx.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.photx.core.model.RecoveryStatus

/**
 * Persisted, account-scoped cross-device cloud recovery session with fenced lease ownership.
 */
@Entity(tableName = "recovery_sessions")
public data class RecoverySessionEntity(
    @PrimaryKey
    @ColumnInfo(name = "session_id")
    val sessionId: String,
    @ColumnInfo(name = "account_user_id")
    val accountUserId: Long,
    @ColumnInfo(name = "chat_id")
    val chatId: Long,
    @ColumnInfo(name = "status")
    val status: RecoveryStatus,
    @ColumnInfo(name = "start_epoch_ms")
    val startEpochMs: Long,
    @ColumnInfo(name = "high_water_message_id")
    val highWaterMessageId: Long,
    @ColumnInfo(name = "next_cursor_message_id")
    val nextCursorMessageId: Long,
    @ColumnInfo(name = "in_catch_up_phase")
    val inCatchUpPhase: Boolean = false,
    @ColumnInfo(name = "lease_owner")
    val leaseOwner: String? = null,
    @ColumnInfo(name = "fencing_token")
    val fencingToken: Long = 0L,
    @ColumnInfo(name = "lease_expires_at_epoch_ms")
    val leaseExpiresAtEpochMs: Long = 0L,
    @ColumnInfo(name = "discovered_count")
    val discoveredCount: Int = 0,
    @ColumnInfo(name = "matched_existing_count")
    val matchedExistingCount: Int = 0,
    @ColumnInfo(name = "matched_local_promoted_count")
    val matchedLocalPromotedCount: Int = 0,
    @ColumnInfo(name = "inserted_cloud_only_count")
    val insertedCloudOnlyCount: Int = 0,
    @ColumnInfo(name = "duplicate_skipped_count")
    val duplicateSkippedCount: Int = 0,
    @ColumnInfo(name = "ignored_non_photx_count")
    val ignoredNonPhotxCount: Int = 0,
    @ColumnInfo(name = "integrity_conflict_count")
    val integrityConflictCount: Int = 0,
    @ColumnInfo(name = "failed_count")
    val failedCount: Int = 0,
    @ColumnInfo(name = "retryable")
    val retryable: Boolean = true,
    @ColumnInfo(name = "last_error")
    val lastError: String? = null,
    @ColumnInfo(name = "last_retry_epoch_ms")
    val lastRetryEpochMs: Long = 0L,
    @ColumnInfo(name = "updated_at_epoch_ms")
    val updatedAtEpochMs: Long = 0L,
    @ColumnInfo(name = "completed_at_epoch_ms")
    val completedAtEpochMs: Long? = null
)
