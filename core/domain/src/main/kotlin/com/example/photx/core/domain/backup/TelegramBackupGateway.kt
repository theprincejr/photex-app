package com.example.photx.core.domain.backup

import com.example.photx.core.common.AppError
import com.example.photx.core.common.Outcome

/**
 * Request to upload an already-staged local file to Saved Messages as an uncompressed document.
 */
public data class TelegramBackupUploadRequest(
    public val stagedFilePath: String,
    public val fileName: String,
    public val mimeType: String,
    public val expectedByteCount: Long,
    public val metadata: PhotxBackupMetadata,
    public val thumbnailFilePath: String? = null
) {
    init {
        require(stagedFilePath.isNotBlank()) { "stagedFilePath must not be blank." }
        require(fileName.isNotBlank()) { "fileName must not be blank." }
        require(mimeType.isNotBlank()) { "mimeType must not be blank." }
        require(expectedByteCount > 0L) { "expectedByteCount must be positive." }
    }
}

/**
 * Server-confirmed Telegram Saved Messages document backup metadata.
 *
 * [messageId] is strictly the final server-assigned TDLib message ID (`UpdateMessageSendSucceeded`),
 * never a temporary local message identifier.
 */
public data class TelegramConfirmedBackup(
    public val chatId: Long,
    public val messageId: Long,
    public val telegramFileId: Int? = null,
    public val telegramThumbFileId: Int? = null,
    public val metadata: PhotxBackupMetadata,
    public val fileName: String,
    public val byteCount: Long,
    public val mimeType: String = "application/octet-stream",
    public val dateSeconds: Long = 0L
) {
    init {
        require(chatId != 0L) { "Telegram chatId must not be zero." }
        require(messageId > 0L) { "Confirmed Telegram messageId must be positive, got $messageId." }
    }
}

/**
 * Explicit three-way outcome of sending a staged document to Telegram Saved Messages.
 */
public sealed interface TelegramUploadResult {
    /** Server confirmed delivery via `UpdateMessageSendSucceeded` with a final [TelegramConfirmedBackup]. */
    public data class Confirmed(public val backup: TelegramConfirmedBackup) : TelegramUploadResult

    /** Explicit rejection before remote acceptance (safe to mark FAILED without reconciliation). */
    public data class DefiniteFailure(public val error: AppError) : TelegramUploadResult

    /**
     * Delivery outcome is unknown (timeout, network drop, or client closure after local submission).
     * Callers MUST reconcile Saved Messages using the persisted correlation token before retrying.
     */
    public data class Uncertain(public val reason: String, public val error: AppError? = null) : TelegramUploadResult
}

/**
 * Outcome of searching Saved Messages for an already-accepted upload by correlation token.
 */
public sealed interface TelegramReconciliationResult {
    public data class Matched(public val backup: TelegramConfirmedBackup) : TelegramReconciliationResult

    /** A complete search proved the upload is not in Saved Messages and is not still being sent. */
    public data object NotFound : TelegramReconciliationResult

    /** Telegram accepted the upload and is still sending it. Uploading again would create a duplicate. */
    public data object StillSending : TelegramReconciliationResult

    public data class Ambiguous(public val candidateCount: Int, public val reason: String) :
        TelegramReconciliationResult

    /**
     * Bounded search exhausted its page budget without reaching the end of Saved Messages history.
     * Callers MUST persist [nextCursor] and resume from it rather than marking `NotFound` or retrying.
     */
    public data class SearchIncomplete(public val nextCursor: Long) : TelegramReconciliationResult

    public data class Failed(
        public val error: AppError,
        public val retryable: Boolean = isRetryableTelegramError(error)
    ) : TelegramReconciliationResult
}

public fun isRetryableTelegramError(error: AppError): Boolean = when (error) {
    is AppError.Network -> error.isRetryable

    is AppError.Io -> true

    is AppError.Unauthorized,
    is AppError.Validation,
    is AppError.Unexpected -> false
}

/**
 * Single page of validated `#photx v1` backups discovered from Telegram Saved Messages.
 */
public data class TelegramDiscoveryPage(
    public val backups: List<TelegramConfirmedBackup>,
    public val nextFromMessageId: Long,
    public val ignoredNonPhotxCount: Int = 0,
    public val newestRawMessageId: Long = backups.maxOfOrNull { it.messageId } ?: 0L
)

/**
 * Genuine byte-level progress reported by TDLib during an on-demand original download.
 */
public data class CloudDownloadProgress(public val downloadedBytes: Long, public val totalBytes: Long)

/**
 * Request to download and verify the full-resolution original document for a `CLOUD_ONLY` item.
 */
public data class TelegramOriginalDownloadRequest(
    public val chatId: Long,
    public val messageId: Long,
    public val correlationToken: String,
    public val expectedSha256: String,
    public val expectedFileName: String? = null,
    public val expectedByteCount: Long? = null,
    public val destinationPath: String
)

/**
 * Outcome of validating, downloading, and SHA-256 verifying a Telegram original document.
 */
public sealed interface TelegramOriginalDownloadResult {
    public data class Verified(public val filePath: String, public val sha256: String, public val byteCount: Long) :
        TelegramOriginalDownloadResult

    public data class IntegrityFailed(public val reason: String) : TelegramOriginalDownloadResult

    public data class Failed(public val error: AppError) : TelegramOriginalDownloadResult
}

/**
 * Live Telegram thumbnail descriptors resolved via `TdApi.GetMessage`, preferring the
 * document thumbnail file ID and falling back to the embedded JPEG minithumbnail bytes.
 */
public data class TelegramThumbnailSource(
    public val thumbnailFileId: Int? = null,
    public val minithumbnailBytes: ByteArray? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TelegramThumbnailSource) return false
        return thumbnailFileId == other.thumbnailFileId &&
            minithumbnailBytes.contentEquals(other.minithumbnailBytes)
    }

    override fun hashCode(): Int {
        var result = thumbnailFileId ?: 0
        result = 31 * result + (minithumbnailBytes?.contentHashCode() ?: 0)
        return result
    }
}

/**
 * Domain-facing gateway for uploading staged media documents to Saved Messages, reconciling
 * uncertain uploads, discovering cloud-only backups, and downloading thumbnails without exposing
 * TDLib types to domain or worker layers.
 */
@Suppress("TooManyFunctions")
public interface TelegramBackupGateway {
    /**
     * Starts the Telegram client if this process has not done so and waits until it is signed in and
     * online. Fails with [AppError.Unauthorized] when the user has to sign in first.
     */
    public suspend fun awaitReady(): Outcome<Unit, AppError> = Outcome.Success(Unit)

    public suspend fun sendStagedDocument(request: TelegramBackupUploadRequest): TelegramUploadResult

    public suspend fun findBackupByCorrelationToken(
        correlationToken: String,
        expectedSha256: String,
        expectedFileName: String? = null,
        expectedByteCount: Long? = null
    ): TelegramReconciliationResult

    public suspend fun findBackupByCorrelationToken(
        correlationToken: String,
        expectedSha256: String,
        expectedFileName: String? = null,
        expectedByteCount: Long? = null,
        fromMessageId: Long = 0L
    ): TelegramReconciliationResult = findBackupByCorrelationToken(
        correlationToken = correlationToken,
        expectedSha256 = expectedSha256,
        expectedFileName = expectedFileName,
        expectedByteCount = expectedByteCount
    )

    /**
     * Directly verifies a known Saved Messages backup by `(chatId, messageId)` without scanning
     * chat history. Defaults to [findBackupByCorrelationToken] for legacy test fakes.
     */
    @Suppress("LongParameterList")
    public suspend fun verifyBackedUpMessage(
        chatId: Long,
        messageId: Long,
        correlationToken: String,
        expectedSha256: String,
        expectedFileName: String? = null,
        expectedByteCount: Long? = null
    ): TelegramReconciliationResult = findBackupByCorrelationToken(
        correlationToken = correlationToken,
        expectedSha256 = expectedSha256,
        expectedFileName = expectedFileName,
        expectedByteCount = expectedByteCount
    )

    /**
     * Conditionally evicts TDLib's cached original file for `(chatId, messageId)` only when
     * TDLib reports `canBeDeleted && !isDownloadingActive`. Returns `true` if deleted.
     */
    public suspend fun evictCachedTelegramFileIfSafe(chatId: Long, messageId: Long): Outcome<Boolean, AppError> =
        Outcome.Success(false)

    public suspend fun resolveRecoveryAccountContext(): Outcome<Pair<Long, Long>, AppError> = Outcome.Success(0L to 0L)

    public suspend fun discoverBackedUpDocuments(
        fromMessageId: Long = 0L,
        limit: Int = 50
    ): Outcome<TelegramDiscoveryPage, AppError> = Outcome.Success(TelegramDiscoveryPage(emptyList(), 0L, 0))

    public suspend fun downloadThumbnail(telegramThumbFileId: Int, destinationPath: String): Outcome<String, AppError> =
        Outcome.Failure(AppError.Io("Thumbnail download not supported."))

    public suspend fun resolveThumbnailFileId(chatId: Long, messageId: Long): Outcome<Int?, AppError> =
        Outcome.Success(null)

    public suspend fun resolveThumbnailSource(
        chatId: Long,
        messageId: Long,
        correlationToken: String? = null,
        expectedSha256: String? = null
    ): Outcome<TelegramThumbnailSource?, AppError> = when (val idOutcome = resolveThumbnailFileId(chatId, messageId)) {
        is Outcome.Failure -> idOutcome
        is Outcome.Success -> Outcome.Success(idOutcome.value?.let { TelegramThumbnailSource(thumbnailFileId = it) })
    }

    public suspend fun downloadVerifiedOriginalDocument(
        request: TelegramOriginalDownloadRequest,
        onProgress: (CloudDownloadProgress) -> Unit = {}
    ): TelegramOriginalDownloadResult =
        TelegramOriginalDownloadResult.Failed(AppError.Io("Original document download not supported."))
}
