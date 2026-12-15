package com.example.photx.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Explicit SQLite schema migrations for [PhotxDatabase].
 */
public object PhotxDatabaseMigrations {
    public val MIGRATION_1_2: Migration = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE media_items ADD COLUMN upload_correlation_token TEXT")
            db.execSQL(
                "ALTER TABLE media_items ADD COLUMN upload_attempt_uncertain INTEGER NOT NULL DEFAULT 0"
            )
            db.execSQL(
                "ALTER TABLE media_items ADD COLUMN dedup_canonical_id TEXT"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS idx_media_correlation_token " +
                    "ON media_items (upload_correlation_token)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS backup_execution_lease (" +
                    "id INTEGER NOT NULL PRIMARY KEY, " +
                    "owner_worker_id TEXT, " +
                    "active_media_id TEXT, " +
                    "acquired_at_ms INTEGER NOT NULL, " +
                    "expires_at_ms INTEGER NOT NULL, " +
                    "fencing_token INTEGER NOT NULL DEFAULT 0" +
                    ")"
            )
        }
    }

    public val MIGRATION_2_3: Migration = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE media_items ADD COLUMN folder_id TEXT")
            db.execSQL(
                "ALTER TABLE media_items ADD COLUMN queue_origin TEXT NOT NULL DEFAULT 'MANUAL'"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS idx_media_folder_id " +
                    "ON media_items (folder_id)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS folder_backup_preferences (" +
                    "folder_id TEXT NOT NULL PRIMARY KEY, " +
                    "display_name TEXT NOT NULL, " +
                    "relative_path TEXT NOT NULL, " +
                    "volume_name TEXT NOT NULL, " +
                    "auto_backup_enabled INTEGER NOT NULL DEFAULT 0, " +
                    "discovered_at INTEGER NOT NULL, " +
                    "updated_at INTEGER NOT NULL" +
                    ")"
            )
        }
    }

    public val MIGRATION_3_4: Migration = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS upload_reconciliation (" +
                    "media_id TEXT NOT NULL PRIMARY KEY, " +
                    "correlation_token TEXT NOT NULL, " +
                    "account_user_id INTEGER NOT NULL, " +
                    "chat_id INTEGER NOT NULL, " +
                    "search_stage TEXT NOT NULL, " +
                    "next_cursor_message_id INTEGER NOT NULL, " +
                    "last_attempt_epoch_ms INTEGER NOT NULL, " +
                    "retryable INTEGER NOT NULL, " +
                    "last_error TEXT" +
                    ")"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS idx_upload_recon_correlation_token " +
                    "ON upload_reconciliation (correlation_token)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS pending_restores (" +
                    "restore_operation_id TEXT NOT NULL PRIMARY KEY, " +
                    "media_id TEXT NOT NULL, " +
                    "expected_sha256 TEXT NOT NULL, " +
                    "expected_byte_count INTEGER NOT NULL, " +
                    "recovery_marker_name TEXT NOT NULL, " +
                    "pending_uri TEXT, " +
                    "created_at_epoch_ms INTEGER NOT NULL, " +
                    "updated_at_epoch_ms INTEGER NOT NULL" +
                    ")"
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS idx_pending_restore_media_id " +
                    "ON pending_restores (media_id)"
            )
        }
    }

    public val MIGRATION_4_5: Migration = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE media_items ADD COLUMN date_modified_ms INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE media_items ADD COLUMN generation_modified INTEGER")
            db.execSQL("ALTER TABLE media_items ADD COLUMN telegram_account_user_id INTEGER")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS recovery_sessions (" +
                    "session_id TEXT NOT NULL PRIMARY KEY, " +
                    "account_user_id INTEGER NOT NULL, " +
                    "chat_id INTEGER NOT NULL, " +
                    "status TEXT NOT NULL, " +
                    "start_epoch_ms INTEGER NOT NULL, " +
                    "high_water_message_id INTEGER NOT NULL, " +
                    "next_cursor_message_id INTEGER NOT NULL, " +
                    "in_catch_up_phase INTEGER NOT NULL DEFAULT 0, " +
                    "lease_owner TEXT, " +
                    "fencing_token INTEGER NOT NULL DEFAULT 0, " +
                    "lease_expires_at_epoch_ms INTEGER NOT NULL DEFAULT 0, " +
                    "discovered_count INTEGER NOT NULL DEFAULT 0, " +
                    "matched_existing_count INTEGER NOT NULL DEFAULT 0, " +
                    "matched_local_promoted_count INTEGER NOT NULL DEFAULT 0, " +
                    "inserted_cloud_only_count INTEGER NOT NULL DEFAULT 0, " +
                    "duplicate_skipped_count INTEGER NOT NULL DEFAULT 0, " +
                    "ignored_non_photx_count INTEGER NOT NULL DEFAULT 0, " +
                    "integrity_conflict_count INTEGER NOT NULL DEFAULT 0, " +
                    "failed_count INTEGER NOT NULL DEFAULT 0, " +
                    "retryable INTEGER NOT NULL DEFAULT 1, " +
                    "last_error TEXT, " +
                    "last_retry_epoch_ms INTEGER NOT NULL DEFAULT 0, " +
                    "updated_at_epoch_ms INTEGER NOT NULL DEFAULT 0, " +
                    "completed_at_epoch_ms INTEGER" +
                    ")"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS processed_recovery_messages (" +
                    "account_user_id INTEGER NOT NULL, " +
                    "chat_id INTEGER NOT NULL, " +
                    "message_id INTEGER NOT NULL, " +
                    "processed_at_epoch_ms INTEGER NOT NULL, " +
                    "PRIMARY KEY(account_user_id, chat_id, message_id)" +
                    ")"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS recovery_integrity_conflicts (" +
                    "id TEXT NOT NULL PRIMARY KEY, " +
                    "account_user_id INTEGER NOT NULL, " +
                    "chat_id INTEGER NOT NULL, " +
                    "cloud_message_id INTEGER NOT NULL, " +
                    "cloud_media_id TEXT NOT NULL, " +
                    "local_media_id TEXT NOT NULL, " +
                    "expected_sha256 TEXT NOT NULL, " +
                    "actual_local_sha256 TEXT NOT NULL, " +
                    "detected_at_epoch_ms INTEGER NOT NULL" +
                    ")"
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS idx_recovery_conflict_unique " +
                    "ON recovery_integrity_conflicts (account_user_id, chat_id, cloud_message_id, local_media_id)"
            )
        }
    }
}
