package com.example.photx.core.media

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.BaseColumns
import android.provider.MediaStore
import com.example.photx.core.common.DispatcherProvider
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.withContext

/**
 * Safely probes whether a tracked `content://` URI still resolves to an accessible local original.
 */
public interface MediaUriExistenceProbe {
    public suspend fun checkExists(localUri: String): MediaUriStatus

    public suspend fun readSourceFingerprint(localUri: String): LocalSourceFingerprint? = null
}

internal class AndroidMediaUriExistenceProbe(
    private val context: Context,
    private val dispatcherProvider: DispatcherProvider
) : MediaUriExistenceProbe {
    override suspend fun checkExists(localUri: String): MediaUriStatus = withContext(dispatcherProvider.io) {
        val parsed = runCatching { Uri.parse(localUri) }.getOrNull()
        if (parsed == null || localUri.isBlank()) {
            return@withContext MediaUriStatus.ACCESS_RESTRICTED
        }

        probeContentResolver(parsed)
    }

    override suspend fun readSourceFingerprint(localUri: String): LocalSourceFingerprint? =
        withContext(dispatcherProvider.io) {
            val parsed = runCatching { Uri.parse(localUri) }.getOrNull() ?: return@withContext null
            val projection = buildList {
                add(MediaStore.MediaColumns.SIZE)
                add(MediaStore.MediaColumns.DATE_MODIFIED)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    add(MediaStore.MediaColumns.GENERATION_MODIFIED)
                }
            }.toTypedArray()
            runCatching {
                context.contentResolver.query(parsed, projection, null, null, null)?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val size = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                        .takeIf { it >= 0 && !cursor.isNull(it) }?.let { cursor.getLong(it) } ?: 0L
                    val modifiedSec = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                        .takeIf { it >= 0 && !cursor.isNull(it) }?.let { cursor.getLong(it) } ?: 0L
                    val gen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        cursor.getColumnIndex(MediaStore.MediaColumns.GENERATION_MODIFIED)
                            .takeIf { it >= 0 && !cursor.isNull(it) }?.let { cursor.getLong(it) }
                    } else {
                        null
                    }
                    LocalSourceFingerprint(
                        localUri = localUri,
                        sizeBytes = size,
                        dateModifiedEpochMs = modifiedSec * MILLIS_PER_SEC,
                        generationModified = gen
                    )
                }
            }.getOrNull()
        }

    private companion object {
        const val MILLIS_PER_SEC = 1_000L
    }

    private fun probeContentResolver(uri: Uri): MediaUriStatus = try {
        val hasRow = context.contentResolver.query(
            uri,
            arrayOf(BaseColumns._ID),
            null,
            null,
            null
        )?.use { cursor -> cursor.moveToFirst() } ?: false

        if (!hasRow) {
            MediaUriStatus.CONFIRMED_MISSING
        } else {
            val opened = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
            if (opened) MediaUriStatus.EXISTS else MediaUriStatus.CONFIRMED_MISSING
        }
    } catch (_: FileNotFoundException) {
        MediaUriStatus.CONFIRMED_MISSING
    } catch (_: SecurityException) {
        MediaUriStatus.ACCESS_RESTRICTED
    } catch (_: IllegalArgumentException) {
        MediaUriStatus.ACCESS_RESTRICTED
    } catch (_: IOException) {
        MediaUriStatus.ACCESS_RESTRICTED
    }
}
