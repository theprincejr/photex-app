package com.example.photx.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

/**
 * Primary PhotX Room database acting as the single local source of truth (`SPEC.md` Section 7.3).
 */
@Database(
    entities = [
        MediaItemEntity::class,
        BackupExecutionLeaseEntity::class,
        FolderBackupPreferenceEntity::class,
        UploadReconciliationEntity::class,
        PendingRestoreEntity::class,
        RecoverySessionEntity::class,
        ProcessedRecoveryMessageEntity::class,
        RecoveryIntegrityConflictEntity::class
    ],
    version = 5,
    exportSchema = true
)
@TypeConverters(PhotxTypeConverters::class)
public abstract class PhotxDatabase : RoomDatabase() {
    /** DAO managing indexed media metadata queries and upserts. */
    public abstract fun mediaDao(): MediaDao

    /** DAO enforcing centrally validated transactional sync state transitions. */
    public abstract fun syncStateDao(): SyncStateDao

    /** DAO providing batch reconciliation snapshots and unbacked local index pruning. */
    public abstract fun localReconciliationDao(): LocalReconciliationDao

    /** DAO enforcing the global single-upload execution lease. */
    public abstract fun backupLeaseDao(): BackupLeaseDao

    /** DAO managing device folder discovery and automatic backup preferences. */
    public abstract fun folderBackupDao(): FolderBackupDao

    /** DAO persisting uncertain-upload reconciliation search cursors. */
    public abstract fun uploadReconciliationDao(): UploadReconciliationDao

    /** DAO persisting crash-recoverable MediaStore restoration intents. */
    public abstract fun pendingRestoreDao(): PendingRestoreDao

    /** DAO persisting fenced, atomic cross-device cloud recovery sessions. */
    public abstract fun recoverySessionDao(): RecoverySessionDao
}
