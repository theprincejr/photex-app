package com.example.photx.core.data.backup

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.photx.core.common.Outcome
import com.example.photx.core.database.FolderBackupDao
import com.example.photx.core.domain.gallery.GalleryRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Looks for new photos while PhotX is closed, so folders set to back up automatically really do.
 */
@HiltWorker
internal class FolderScanWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val folderBackupDao: FolderBackupDao,
    private val galleryRepository: GalleryRepository
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        if (folderBackupDao.getEnabledFolderIds().isEmpty()) return Result.success()
        // A scan queues new photos and starts the backup. Without photo access there is nothing to retry.
        return when (galleryRepository.refreshLocalMedia()) {
            is Outcome.Success,
            is Outcome.Failure -> Result.success()
        }
    }
}
