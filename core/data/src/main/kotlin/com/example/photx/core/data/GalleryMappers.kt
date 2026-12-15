package com.example.photx.core.data

import com.example.photx.core.database.LocalMediaDiscovery
import com.example.photx.core.database.LocalTrackedSnapshot
import com.example.photx.core.database.MediaItemEntity
import com.example.photx.core.domain.backup.TelegramConfirmedBackup
import com.example.photx.core.domain.gallery.GalleryMediaItem
import com.example.photx.core.media.ScannedMediaItem
import com.example.photx.core.model.MediaType
import com.example.photx.core.model.SyncState
import java.util.UUID

internal fun MediaItemEntity.toDomain(): GalleryMediaItem = GalleryMediaItem(
    id = id,
    sha256 = sha256,
    localUri = localUri,
    localThumbPath = localThumbPath,
    mediaType = mediaType,
    fileName = fileName,
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    width = width,
    height = height,
    durationMs = durationMs,
    takenAt = takenAt,
    syncState = syncState,
    hasRemoteBackup = telegramChatId != null && telegramMessageId != null
)

internal fun stableMediaIdForUri(localUri: String): String =
    UUID.nameUUIDFromBytes("photx:mediastore:$localUri".toByteArray(Charsets.UTF_8)).toString()

internal fun ScannedMediaItem.toLocalDiscovery(existingId: String? = null): LocalMediaDiscovery = LocalMediaDiscovery(
    id = existingId ?: stableMediaIdForUri(localUri),
    localUri = localUri,
    mediaType = mediaType,
    fileName = fileName,
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    width = width,
    height = height,
    durationMs = durationMs,
    takenAt = takenAt,
    folderId = resolvedFolderId(),
    dateModifiedEpochMs = dateModifiedEpochMs,
    generationModified = generationModified
)

internal fun LocalTrackedSnapshot.matchesScannedMetadata(scanned: ScannedMediaItem): Boolean =
    mediaType == scanned.mediaType &&
        fileName == scanned.fileName &&
        mimeType == scanned.mimeType &&
        sizeBytes == scanned.sizeBytes &&
        width == scanned.width &&
        height == scanned.height &&
        durationMs == scanned.durationMs &&
        takenAt == scanned.takenAt &&
        folderId == scanned.resolvedFolderId()

internal fun TelegramConfirmedBackup.toCloudOnlyEntity(
    fallbackNowMs: Long = System.currentTimeMillis(),
    accountUserId: Long? = null
): MediaItemEntity {
    val stableCloudId = UUID.nameUUIDFromBytes("tg:$chatId:$messageId".toByteArray()).toString()
    val inferredType = if (mimeType.startsWith("video/", ignoreCase = true)) {
        MediaType.VIDEO
    } else {
        MediaType.IMAGE
    }
    return MediaItemEntity(
        id = stableCloudId,
        sha256 = metadata.sha256,
        localUri = null,
        localThumbPath = null,
        mediaType = inferredType,
        telegramChatId = chatId,
        telegramMessageId = messageId,
        telegramFileId = telegramFileId,
        telegramThumbFileId = telegramThumbFileId,
        fileName = fileName,
        mimeType = mimeType,
        sizeBytes = byteCount,
        width = 0,
        height = 0,
        durationMs = 0L,
        takenAt = if (dateSeconds > 0L) dateSeconds * 1_000L else fallbackNowMs,
        syncState = SyncState.CLOUD_ONLY,
        uploadCorrelationToken = metadata.correlationToken,
        uploadAttemptUncertain = false,
        telegramAccountUserId = accountUserId
    )
}
