package com.example.photx.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity

/**
 * Tracks each Telegram Saved Messages ID processed by a recovery session, scoped by
 * `(account_user_id, chat_id, message_id)` so retried pages never double-count records.
 */
@Entity(
    tableName = "processed_recovery_messages",
    primaryKeys = ["account_user_id", "chat_id", "message_id"]
)
public data class ProcessedRecoveryMessageEntity(
    @ColumnInfo(name = "account_user_id")
    val accountUserId: Long,
    @ColumnInfo(name = "chat_id")
    val chatId: Long,
    @ColumnInfo(name = "message_id")
    val messageId: Long,
    @ColumnInfo(name = "processed_at_epoch_ms")
    val processedAtEpochMs: Long
)
