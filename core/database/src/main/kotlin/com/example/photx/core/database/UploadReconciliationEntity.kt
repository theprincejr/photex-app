package com.example.photx.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Persists uncertain-upload reconciliation progress across worker restarts so
 * `SearchIncomplete(nextCursor)` resumes from the last scanned Saved Messages cursor
 * rather than re-scanning from the newest message.
 */
@Entity(
    tableName = "upload_reconciliation",
    indices = [
        Index(value = ["correlation_token"], name = "idx_upload_recon_correlation_token")
    ]
)
public data class UploadReconciliationEntity(
    @PrimaryKey
    @ColumnInfo(name = "media_id")
    val mediaId: String,
    @ColumnInfo(name = "correlation_token")
    val correlationToken: String,
    @ColumnInfo(name = "account_user_id")
    val accountUserId: Long,
    @ColumnInfo(name = "chat_id")
    val chatId: Long,
    @ColumnInfo(name = "search_stage")
    val searchStage: String,
    @ColumnInfo(name = "next_cursor_message_id")
    val nextCursorMessageId: Long,
    @ColumnInfo(name = "last_attempt_epoch_ms")
    val lastAttemptEpochMs: Long,
    @ColumnInfo(name = "retryable")
    val retryable: Boolean,
    @ColumnInfo(name = "last_error")
    val lastError: String? = null
)
