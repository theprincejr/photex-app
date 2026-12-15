package com.example.photx.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Persists an in-flight `CLOUD_ONLY -> SYNCED` MediaStore restoration so crashes or Room
 * transition failures between MediaStore insertion and Room commit can recover or compensate
 * without creating duplicate MediaStore entries.
 */
@Entity(
    tableName = "pending_restores",
    indices = [
        Index(value = ["media_id"], unique = true, name = "idx_pending_restore_media_id")
    ]
)
public data class PendingRestoreEntity(
    @PrimaryKey
    @ColumnInfo(name = "restore_operation_id")
    val restoreOperationId: String,
    @ColumnInfo(name = "media_id")
    val mediaId: String,
    @ColumnInfo(name = "expected_sha256")
    val expectedSha256: String,
    @ColumnInfo(name = "expected_byte_count")
    val expectedByteCount: Long,
    @ColumnInfo(name = "recovery_marker_name")
    val recoveryMarkerName: String,
    @ColumnInfo(name = "pending_uri")
    val pendingUri: String? = null,
    @ColumnInfo(name = "created_at_epoch_ms")
    val createdAtEpochMs: Long,
    @ColumnInfo(name = "updated_at_epoch_ms")
    val updatedAtEpochMs: Long
)
