package com.example.photx.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * DAO managing crash-recoverable pending MediaStore restoration intents.
 */
@Dao
public interface PendingRestoreDao {
    @Query("SELECT * FROM pending_restores WHERE media_id = :mediaId LIMIT 1")
    public suspend fun getByMediaId(mediaId: String): PendingRestoreEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    public suspend fun upsert(entity: PendingRestoreEntity)

    @Query(
        "UPDATE pending_restores SET pending_uri = :pendingUri, updated_at_epoch_ms = :updatedAtEpochMs " +
            "WHERE restore_operation_id = :restoreOperationId"
    )
    public suspend fun updatePendingUri(restoreOperationId: String, pendingUri: String, updatedAtEpochMs: Long): Int

    @Query("DELETE FROM pending_restores WHERE media_id = :mediaId")
    public suspend fun deleteByMediaId(mediaId: String): Int
}
