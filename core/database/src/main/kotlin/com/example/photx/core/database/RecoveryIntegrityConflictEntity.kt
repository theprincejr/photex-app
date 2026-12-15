package com.example.photx.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Persists a detected content-hash conflict between a remote `#photx v1` backup and a
 * locally modified file so repeated discovery never creates duplicate conflict rows.
 */
@Entity(
    tableName = "recovery_integrity_conflicts",
    indices = [
        Index(
            value = ["account_user_id", "chat_id", "cloud_message_id", "local_media_id"],
            unique = true,
            name = "idx_recovery_conflict_unique"
        )
    ]
)
public data class RecoveryIntegrityConflictEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "account_user_id")
    val accountUserId: Long,
    @ColumnInfo(name = "chat_id")
    val chatId: Long,
    @ColumnInfo(name = "cloud_message_id")
    val cloudMessageId: Long,
    @ColumnInfo(name = "cloud_media_id")
    val cloudMediaId: String,
    @ColumnInfo(name = "local_media_id")
    val localMediaId: String,
    @ColumnInfo(name = "expected_sha256")
    val expectedSha256: String,
    @ColumnInfo(name = "actual_local_sha256")
    val actualLocalSha256: String,
    @ColumnInfo(name = "detected_at_epoch_ms")
    val detectedAtEpochMs: Long
)
