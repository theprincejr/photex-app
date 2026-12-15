package com.example.photx.core.data

import android.content.Context
import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.photx.core.common.AppError
import com.example.photx.core.common.DispatcherProvider
import com.example.photx.core.common.Outcome
import com.example.photx.core.data.recovery.CloudRecoveryEngine
import com.example.photx.core.database.FolderBackupPreferenceEntity
import com.example.photx.core.database.PhotxDatabase
import com.example.photx.core.database.di.PhotxMediaDaos
import com.example.photx.core.domain.backup.PhotxBackupMetadata
import com.example.photx.core.domain.backup.TelegramBackupGateway
import com.example.photx.core.domain.backup.TelegramBackupUploadRequest
import com.example.photx.core.domain.backup.TelegramConfirmedBackup
import com.example.photx.core.domain.backup.TelegramDiscoveryPage
import com.example.photx.core.domain.backup.TelegramReconciliationResult
import com.example.photx.core.domain.backup.TelegramUploadResult
import com.example.photx.core.domain.gallery.ActiveUploadRegistry
import com.example.photx.core.domain.gallery.ActiveUploadSnapshot
import com.example.photx.core.domain.gallery.BackupExecutionState
import com.example.photx.core.domain.gallery.MediaPermissionState
import com.example.photx.core.domain.gallery.MediaScanScope
import com.example.photx.core.media.LocalThumbnailGenerator
import com.example.photx.core.media.MediaPermissionChecker
import com.example.photx.core.media.MediaStoreScanner
import com.example.photx.core.media.MediaUriExistenceProbe
import com.example.photx.core.media.MediaUriStatus
import com.example.photx.core.media.ScannedMediaItem
import com.example.photx.core.media.StagedUploadFile
import com.example.photx.core.media.UploadFileStager
import com.example.photx.core.media.di.PhotxMediaServices
import com.example.photx.core.model.MediaType
import com.example.photx.core.model.SyncState
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudCatalogueDeduplicationTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: PhotxDatabase
    private lateinit var thumbDir: File
    private lateinit var gateway: FakeDiscoveryGateway
    private lateinit var scannerItems: MutableList<ScannedMediaItem>
    private lateinit var uriShaMap: MutableMap<String, String>
    private lateinit var repo: DefaultGalleryRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, PhotxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        thumbDir = tempFolder.newFolder("thumbs")
        gateway = FakeDiscoveryGateway()
        scannerItems = mutableListOf()
        uriShaMap = mutableMapOf()
        val daos = PhotxMediaDaos(db.mediaDao(), db.syncStateDao(), db.localReconciliationDao())
        val services = PhotxMediaServices(
            permissionChecker = object : MediaPermissionChecker {
                override fun checkPermissionState(): MediaPermissionState = MediaPermissionState.Full
                override fun requiredPermissionsForCurrentApi(): List<String> = emptyList()
            },
            mediaStoreScanner = object : MediaStoreScanner {
                override suspend fun scan(scope: MediaScanScope): Outcome<List<ScannedMediaItem>, AppError> =
                    Outcome.Success(scannerItems.toList())
            },
            uriExistenceProbe = object : MediaUriExistenceProbe {
                override suspend fun checkExists(localUri: String): MediaUriStatus = MediaUriStatus.EXISTS
            },
            thumbnailGenerator = object : LocalThumbnailGenerator {
                override suspend fun generateThumbnail(
                    itemId: String,
                    sourceUri: String,
                    mediaType: MediaType
                ): Outcome<String, AppError> {
                    val file = thumbnailFileFor(itemId).apply { writeBytes(byteArrayOf(1, 2, 3)) }
                    return Outcome.Success(file.absolutePath)
                }

                override fun thumbnailFileFor(itemId: String): File = File(thumbDir, "$itemId.webp")

                override fun isThumbnailUsable(path: String?): Boolean =
                    !path.isNullOrBlank() && File(path).let { it.isFile && it.length() > 0L }

                override suspend fun pruneOrphanThumbnails(
                    referencedPaths: Set<String>,
                    activeMediaIds: Set<String>,
                    staleTempAgeMs: Long,
                    nowMs: Long
                ): Int = 0
            }
        )
        val registry = object : ActiveUploadRegistry {
            override suspend fun queryActiveUploads(): ActiveUploadSnapshot =
                ActiveUploadSnapshot.Authoritative(emptySet(), 1_000L)

            override fun observeExecutionState(): Flow<BackupExecutionState> = flowOf(BackupExecutionState.Idle)
        }
        val dispatchers = object : DispatcherProvider {
            override val io: CoroutineDispatcher = Dispatchers.Unconfined
            override val default: CoroutineDispatcher = Dispatchers.Unconfined
            override val main: CoroutineDispatcher = Dispatchers.Unconfined
            override val mainImmediate: CoroutineDispatcher = Dispatchers.Unconfined
        }
        val stager = object : UploadFileStager {
            override suspend fun stageAndHash(
                itemId: String,
                sourceUri: String,
                expectedSizeBytes: Long
            ): Outcome<StagedUploadFile, AppError> = Outcome.Failure(AppError.Io("unused"))

            override suspend fun computeSha256(sourceUri: String): Outcome<String, AppError> =
                uriShaMap[sourceUri]?.let { Outcome.Success(it) }
                    ?: Outcome.Failure(AppError.Io("No sha configured for $sourceUri"))

            override suspend fun deleteStagedFile(itemId: String): Boolean = true

            override suspend fun sweepOrphanedStagingFiles(
                activeMediaIds: Set<String>,
                staleAgeMs: Long,
                nowMs: Long
            ): Int = 0
        }
        repo = DefaultGalleryRepository(
            daos = daos,
            mediaServices = services,
            activeUploadRegistry = registry,
            dispatcherProvider = dispatchers,
            clockMillis = { 5_000L },
            telegramBackupGateway = gateway,
            thumbnailCacheDir = thumbDir,
            folderBackupDao = db.folderBackupDao(),
            uploadFileStager = stager,
            recoveryRepository = CloudRecoveryEngine(
                mediaDao = db.mediaDao(),
                recoverySessionDao = db.recoverySessionDao(),
                telegramBackupGateway = gateway,
                uploadFileStager = stager,
                dispatcherProvider = dispatchers
            )
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `given local photo without sha256_when cloud sync matches_then promotes to synced`() = runTest {
        val sha = "a".repeat(64)
        scannerItems += scanned("content://media/1", "orchid.jpg", "101", "Camera", "DCIM/Camera")
        uriShaMap["content://media/1"] = sha
        repo.refreshLocalMedia()
        db.folderBackupDao().setAutoBackupEnabled("external_primary:101", enabled = true, updatedAt = 6_000L)

        val localRowBefore = db.mediaDao().findByLocalUri("content://media/1")!!
        assertEquals(SyncState.LOCAL_ONLY, localRowBefore.syncState)
        assertNull(localRowBefore.sha256)

        gateway.pages = listOf(
            TelegramDiscoveryPage(
                backups = listOf(
                    backup(
                        messageId = 9001L,
                        sha256 = sha,
                        token = "tok-cloud-1",
                        fileName = "renamed_in_cloud.jpg",
                        thumbFileId = 444
                    )
                ),
                nextFromMessageId = 0L,
                ignoredNonPhotxCount = 2
            )
        )

        // Run 3 times repeatedly (including idempotency).
        val first = (repo.discoverCloudOnlyMedia() as Outcome.Success).value
        val second = (repo.discoverCloudOnlyMedia() as Outcome.Success).value
        val third = (repo.discoverCloudOnlyMedia() as Outcome.Success).value

        assertEquals(1, first.matchedLocalPromotedCount)
        assertEquals(0, first.insertedCloudOnlyCount)
        assertEquals(2, first.ignoredNonPhotxCount)
        assertEquals(1, second.matchedExistingCount)
        assertEquals(0, second.insertedCloudOnlyCount)
        assertEquals(1, third.matchedExistingCount)

        assertEquals(1, db.mediaDao().observeTotalCount().first())
        val rowAfter = db.mediaDao().getById(localRowBefore.id)!!
        assertEquals(SyncState.SYNCED, rowAfter.syncState)
        assertEquals("content://media/1", rowAfter.localUri)
        assertEquals(localRowBefore.localThumbPath, rowAfter.localThumbPath)
        assertEquals("external_primary:101", rowAfter.folderId)
        assertEquals(9001L, rowAfter.telegramMessageId)
        assertEquals(sha, rowAfter.sha256)
        assertTrue(db.folderBackupDao().isFolderAutoBackupEnabled("external_primary:101") == true)
    }

    @Test
    fun `given synced photo and duplicate cloud docs_when syncing_then keeps primary ref`() = runTest {
        val shaA = "b".repeat(64)
        val shaB = "c".repeat(64)
        scannerItems += listOf(
            scanned("content://media/a", "photo.jpg", "101", "Camera", "DCIM/Camera"),
            scanned("content://media/b", "photo.jpg", "101", "Camera", "DCIM/Camera")
        )
        uriShaMap["content://media/a"] = shaA
        uriShaMap["content://media/b"] = shaB
        repo.refreshLocalMedia()

        val itemA = db.mediaDao().findByLocalUri("content://media/a")!!
        db.syncStateDao().transitionSyncState(itemA.id, SyncState.QUEUED)
        db.syncStateDao().transitionSyncState(itemA.id, SyncState.UPLOADING)
        db.syncStateDao().markSyncedWithTelegramRef(
            id = itemA.id,
            sha256 = shaA,
            backupRef = com.example.photx.core.database.TelegramBackupRef(42L, 1001L, 10, 20)
        )
        // Also seed one standalone CLOUD_ONLY item (shaC) + 2 duplicate Telegram docs for shaA.
        val shaC = "d".repeat(64)
        gateway.pages = listOf(
            TelegramDiscoveryPage(
                backups = listOf(
                    backup(1001L, shaA, "tok-a1", "photo.jpg"),
                    backup(1002L, shaA, "tok-a2", "photo_dup.jpg"),
                    backup(2001L, shaC, "tok-c1", "cloud_only.jpg")
                ),
                nextFromMessageId = 0L
            )
        )

        val summary = (repo.discoverCloudOnlyMedia() as Outcome.Success).value
        assertEquals(1, summary.matchedExistingCount)
        assertEquals(1, summary.duplicateCloudSkippedCount)
        assertEquals(1, summary.insertedCloudOnlyCount)

        // Total logical items = 3 (itemA SYNCED, itemB LOCAL_ONLY with same filename, itemC CLOUD_ONLY).
        assertEquals(3, db.mediaDao().observeTotalCount().first())
        // Primary Telegram reference on itemA is NOT overwritten by duplicate 1002L.
        assertEquals(1001L, db.mediaDao().getById(itemA.id)?.telegramMessageId)

        val page = db.mediaDao().observeTimelinePagingSource()
            .load(PagingSource.LoadParams.Refresh(null, 20, false)) as PagingSource.LoadResult.Page
        assertEquals(3, page.data.size)
    }

    @Test
    fun `given concurrent scan and cloud discovery_then mutex prevents duplicate rows and alias rows stay hidden`() =
        runTest {
            val sha = "e".repeat(64)
            scannerItems += scanned("content://media/x", "x.jpg", "101", "Camera", "DCIM/Camera")
            uriShaMap["content://media/x"] = sha
            gateway.pages = listOf(
                TelegramDiscoveryPage(backups = listOf(backup(3001L, sha, "tok-x", "x.jpg")), nextFromMessageId = 0L)
            )

            awaitAll(
                async { repo.refreshLocalMedia() },
                async { repo.discoverCloudOnlyMedia() },
                async { repo.discoverCloudOnlyMedia() }
            )
            assertEquals(1, db.mediaDao().observeTotalCount().first())
            val canonical = db.mediaDao().findByLocalUri("content://media/x")
            assertNotNull(canonical)
            assertEquals(SyncState.SYNCED, canonical?.syncState)

            // Seed an explicit alias row with dedup_canonical_id pointing to canonical; verify UI queries hide it.
            db.openHelper.writableDatabase.execSQL(
                "INSERT INTO media_items (id, media_type, file_name, mime_type, size_bytes, width, height, " +
                    "duration_ms, taken_at, sha256, sync_state, dedup_canonical_id, folder_id) " +
                    "VALUES ('alias-1', 'IMAGE', 'dup.jpg', 'image/jpeg', 100, 10, 10, 0, 1000, '$sha', " +
                    "'CLOUD_ONLY', '${canonical!!.id}', 'external_primary:101')"
            )
            assertEquals(1, db.mediaDao().observeTotalCount().first())
            assertEquals(1, db.localReconciliationDao().observeRecentItems(50).first().size)
            assertEquals(1, db.mediaDao().observeBackupStatusCounts().first().totalCount)
        }

    private fun scanned(
        uri: String,
        name: String,
        bucketId: String,
        bucketName: String,
        relPath: String
    ): ScannedMediaItem = ScannedMediaItem(
        localUri = uri,
        mediaType = MediaType.IMAGE,
        fileName = name,
        mimeType = "image/jpeg",
        sizeBytes = 1024L,
        width = 100,
        height = 100,
        durationMs = 0L,
        takenAt = 1_000L,
        relativePath = relPath,
        bucketId = bucketId,
        bucketDisplayName = bucketName,
        volumeName = "external_primary"
    )

    private fun backup(
        messageId: Long,
        sha256: String,
        token: String,
        fileName: String,
        thumbFileId: Int? = 881
    ): TelegramConfirmedBackup = TelegramConfirmedBackup(
        chatId = 42L,
        messageId = messageId,
        telegramFileId = messageId.toInt(),
        telegramThumbFileId = thumbFileId,
        metadata = PhotxBackupMetadata(sha256 = sha256, correlationToken = token),
        fileName = fileName,
        byteCount = 1024L,
        mimeType = "image/jpeg",
        dateSeconds = 1_700_000_000L
    )

    private class FakeDiscoveryGateway : TelegramBackupGateway {
        var pages: List<TelegramDiscoveryPage> = emptyList()
        override suspend fun sendStagedDocument(request: TelegramBackupUploadRequest): TelegramUploadResult =
            TelegramUploadResult.DefiniteFailure(AppError.Io("unused"))

        override suspend fun findBackupByCorrelationToken(
            correlationToken: String,
            expectedSha256: String,
            expectedFileName: String?,
            expectedByteCount: Long?
        ): TelegramReconciliationResult = TelegramReconciliationResult.NotFound

        override suspend fun discoverBackedUpDocuments(
            fromMessageId: Long,
            limit: Int
        ): Outcome<TelegramDiscoveryPage, AppError> =
            Outcome.Success(pages.firstOrNull() ?: TelegramDiscoveryPage(emptyList(), 0L, 0))

        override suspend fun downloadThumbnail(
            telegramThumbFileId: Int,
            destinationPath: String
        ): Outcome<String, AppError> {
            File(destinationPath).apply {
                parentFile?.mkdirs()
                writeBytes(byteArrayOf(1, 2, 3))
            }
            return Outcome.Success(destinationPath)
        }
    }
}
