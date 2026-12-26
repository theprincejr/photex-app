package com.example.photx.core.data.backup

import com.example.photx.core.common.Outcome
import com.example.photx.core.database.MediaItemEntity
import com.example.photx.core.database.MediaStateMutationResult
import com.example.photx.core.database.SyncStateDao
import com.example.photx.core.database.TelegramBackupRef
import com.example.photx.core.database.UploadReconciliationDao
import com.example.photx.core.database.UploadReconciliationEntity
import com.example.photx.core.domain.backup.TelegramBackupGateway
import com.example.photx.core.domain.backup.TelegramConfirmedBackup
import com.example.photx.core.domain.backup.TelegramReconciliationResult
import com.example.photx.core.domain.backup.isRetryableTelegramError
import com.example.photx.core.media.UploadFileStager

/** Uploads whose fate is still unknown after a reconciliation pass. */
internal data class UncertainUploads(val pendingIds: List<String>, val hasTerminalFailure: Boolean)

/**
 * Settles uploads that were interrupted before Telegram confirmed them.
 *
 * Each one is looked up in Saved Messages: a match is recorded as backed up, an upload Telegram is
 * still sending is left alone, and one that a complete search proves was never sent is queued again.
 */
internal class UncertainUploadReconciler(
    private val syncStateDao: SyncStateDao,
    private val uploadFileStager: UploadFileStager,
    private val telegramBackupGateway: TelegramBackupGateway,
    private val uploadReconciliationDao: UploadReconciliationDao?,
    private val nowMsProvider: () -> Long
) {
    suspend fun reconcileAll(): UncertainUploads {
        val pendingIds = mutableListOf<String>()
        var hasTerminalFailure = false
        syncStateDao.findUncertainUploads().forEach { item ->
            when (reconcile(item)) {
                Settlement.SETTLED -> Unit

                Settlement.PENDING -> pendingIds.add(item.id)

                Settlement.PENDING_TERMINAL -> {
                    pendingIds.add(item.id)
                    hasTerminalFailure = true
                }
            }
        }
        return UncertainUploads(pendingIds, hasTerminalFailure)
    }

    private suspend fun reconcile(item: MediaItemEntity): Settlement {
        val token = item.uploadCorrelationToken
        val sha256 = item.sha256
        if (token.isNullOrBlank() || sha256.isNullOrBlank()) {
            // The file changed while it was being sent, so whatever was sent is not this version.
            return queueAgain(item.id, forgetToken = true)
        }
        return when (val account = telegramBackupGateway.resolveRecoveryAccountContext()) {
            is Outcome.Failure ->
                if (isRetryableTelegramError(account.error)) Settlement.PENDING else Settlement.PENDING_TERMINAL

            is Outcome.Success -> search(item, SearchKey(token, sha256, account.value.first, account.value.second))
        }
    }

    private suspend fun search(item: MediaItemEntity, key: SearchKey): Settlement {
        val saved = uploadReconciliationDao?.getByMediaId(item.id)?.takeIf {
            it.correlationToken == key.token && it.accountUserId == key.accountUserId && it.chatId == key.chatId
        }
        var cursor = saved?.nextCursorMessageId ?: 0L
        var batches = 0
        while (true) {
            val result = telegramBackupGateway.findBackupByCorrelationToken(
                correlationToken = key.token,
                expectedSha256 = key.sha256,
                expectedFileName = item.fileName,
                expectedByteCount = item.sizeBytes.takeIf { it > 0L },
                fromMessageId = cursor
            )
            batches += 1
            val next = (result as? TelegramReconciliationResult.SearchIncomplete)?.nextCursor
            // Message IDs fall as the search goes back in time; anything else would loop forever.
            val isAdvancing = next != null && next > 0L && (cursor == 0L || next < cursor)
            if (next == null || !isAdvancing || batches >= MAX_SEARCH_BATCHES_PER_RUN) {
                return settle(item, key, cursor = next ?: cursor, result = result)
            }
            cursor = next
            saveProgress(item.id, key, cursor)
        }
    }

    private suspend fun settle(
        item: MediaItemEntity,
        key: SearchKey,
        cursor: Long,
        result: TelegramReconciliationResult
    ): Settlement = when (result) {
        is TelegramReconciliationResult.Matched -> {
            recordMatch(item, key.sha256, result.backup)
            Settlement.SETTLED
        }

        is TelegramReconciliationResult.NotFound -> queueAgain(item.id, forgetToken = false)

        is TelegramReconciliationResult.StillSending,
        is TelegramReconciliationResult.Ambiguous -> Settlement.PENDING

        is TelegramReconciliationResult.SearchIncomplete -> {
            saveProgress(item.id, key, cursor)
            Settlement.PENDING
        }

        is TelegramReconciliationResult.Failed -> {
            saveProgress(item.id, key, cursor, retryable = result.retryable, lastError = result.error.message)
            if (result.retryable) Settlement.PENDING else Settlement.PENDING_TERMINAL
        }
    }

    private suspend fun recordMatch(item: MediaItemEntity, sha256: String, backup: TelegramConfirmedBackup) {
        val synced = syncStateDao.markSyncedWithTelegramRef(
            id = item.id,
            sha256 = sha256,
            backupRef = TelegramBackupRef(
                backup.chatId,
                backup.messageId,
                backup.telegramFileId,
                backup.telegramThumbFileId
            ),
            expectedLocalUri = item.localUri,
            expectedSizeBytes = item.sizeBytes
        )
        if (synced !is MediaStateMutationResult.Applied) {
            // Changed since, or a copy of a photo that is already backed up: the queue sorts out which.
            syncStateDao.requeueUnsentUpload(item.id, forgetToken = true)
        }
        clearLeftovers(item.id)
    }

    private suspend fun queueAgain(id: String, forgetToken: Boolean): Settlement {
        syncStateDao.requeueUnsentUpload(id, forgetToken)
        clearLeftovers(id)
        return Settlement.SETTLED
    }

    private suspend fun clearLeftovers(id: String) {
        uploadReconciliationDao?.deleteByMediaId(id)
        uploadFileStager.deleteStagedFile(id)
    }

    private suspend fun saveProgress(
        id: String,
        key: SearchKey,
        cursor: Long,
        retryable: Boolean = true,
        lastError: String? = null
    ) {
        uploadReconciliationDao?.upsert(
            UploadReconciliationEntity(
                mediaId = id,
                correlationToken = key.token,
                accountUserId = key.accountUserId,
                chatId = key.chatId,
                searchStage = SEARCH_STAGE_HISTORY,
                nextCursorMessageId = cursor,
                lastAttemptEpochMs = nowMsProvider(),
                retryable = retryable,
                lastError = lastError
            )
        )
    }

    private data class SearchKey(val token: String, val sha256: String, val accountUserId: Long, val chatId: Long)

    private enum class Settlement { SETTLED, PENDING, PENDING_TERMINAL }

    private companion object {
        const val SEARCH_STAGE_HISTORY = "SAVED_MESSAGES_HISTORY"
        const val MAX_SEARCH_BATCHES_PER_RUN = 20
    }
}
