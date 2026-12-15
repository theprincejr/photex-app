package com.example.photx.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * DAO persisting per-upload uncertain reconciliation cursors and failure classifications.
 */
@Dao
public interface UploadReconciliationDao {
    @Query("SELECT * FROM upload_reconciliation WHERE media_id = :mediaId LIMIT 1")
    public suspend fun getByMediaId(mediaId: String): UploadReconciliationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    public suspend fun upsert(entity: UploadReconciliationEntity)

    @Query("DELETE FROM upload_reconciliation WHERE media_id = :mediaId")
    public suspend fun deleteByMediaId(mediaId: String): Int
}
