package com.example.photx.core.data.recovery

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.photx.core.common.AppError
import com.example.photx.core.common.DispatcherProvider
import com.example.photx.core.common.Outcome
import com.example.photx.core.data.toCloudOnlyEntity
import com.example.photx.core.database.LocalMediaDiscovery
import com.example.photx.core.database.PhotxDatabase
import com.example.photx.core.database.RecoveryPageCommitResult
import com.example.photx.core.database.RecoveryPageItemAction
import com.example.photx.core.domain.backup.PhotxBackupMetadata
import com.example.photx.core.domain.backup.TelegramBackupGateway
import com.example.photx.core.domain.backup.TelegramBackupUploadRequest
import com.example.photx.core.domain.backup.TelegramConfirmedBackup
import com.example.photx.core.domain.backup.TelegramDiscoveryPage
import com.example.photx.core.domain.backup.TelegramReconciliationResult
import com.example.photx.core.domain.backup.TelegramUploadResult
import com.example.photx.core.media.StagedUploadFile
import com.example.photx.core.media.UploadFileStager
import com.example.photx.core.model.MediaType
import com.example.photx.core.model.RecoveryStatus
import com.example.photx.core.model.SyncState
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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
class CloudRecoveryEngineTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: PhotxDatabase
    private val dispatchers = object : DispatcherProvider {
        override val io: CoroutineDispatcher = Dispatchers.Unconfined
        override val default: CoroutineDispatcher = Dispatchers.Unconfined
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
        override val mainImmediate: CoroutineDispatcher = Dispatchers.Unconfined
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, PhotxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private class FakeStager(private val shaByUri: MutableMap<String, String> = mutableMapOf()) : UploadFileStager {
        override suspend fun stageAndHash(
            itemId: String,
            sourceUri: String,
            expectedSizeBytes: Long
        ): Outcome<StagedUploadFile, AppError> = Outcome.Failure(AppError.Unexpected("unused"))

        override suspend fun computeSha256(sourceUri: String): Outcome<String, AppError> =
            shaByUri[sourceUri]?.let { Outcome.Success(it) } ?: Outcome.Failure(AppError.Io("missing"))

        override suspend fun deleteStagedFile(itemId: String): Boolean = true

        override suspend fun sweepOrphanedStagingFiles(
            activeMediaIds: Set<String>,
            staleAgeMs: Long,
            nowMs: Long
        ): Int = 0
    }

    private class FakeDiscoveryGateway(private val accountCtx: Pair<Long, Long> = 101L to 42L) : TelegramBackupGateway {
        val pagesByCursor = mutableMapOf<Long, Outcome<TelegramDiscoveryPage, AppError>>()

        override suspend fun resolveRecoveryAccountContext(): Outcome<Pair<Long, Long>, AppError> =
            Outcome.Success(accountCtx)

        override suspend fun sendStagedDocument(request: TelegramBackupUploadRequest): TelegramUploadResult =
            TelegramUploadResult.DefiniteFailure(AppError.Unexpected("unused"))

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
            pagesByCursor[fromMessageId] ?: Outcome.Success(TelegramDiscoveryPage(emptyList(), 0L, 0))
    }

    private fun backup(msgId: Long, shaSuffix: Int = msgId.toInt()): TelegramConfirmedBackup {
        val sha = shaSuffix.toString().padStart(64, 'a')
        val token = "11111111-2222-4333-8444-${msgId.toString().padStart(12, '0')}"
        return TelegramConfirmedBackup(
            chatId = 42L,
            messageId = msgId,
            telegramFileId = msgId.toInt(),
            telegramThumbFileId = msgId.toInt(),
            metadata = PhotxBackupMetadata(sha256 = sha, correlationToken = token),
            fileName = "img_$msgId.jpg",
            byteCount = 2048L,
            mimeType = "image/jpeg",
            dateSeconds = 1_700_000_000L + msgId
        )
    }

    @Test
    fun `given 10050 remote items_when running bounded batches_then recovers all without duplicates`() = runTest {
        val gateway = FakeDiscoveryGateway()
        val totalItems = 10_050
        val pageSize = 50
        var msgId = totalItems.toLong()
        var cursor = 0L
        while (msgId > 0L) {
            val count = minOf(pageSize, msgId.toInt())
            val items = (0 until count).map { idx -> backup(msgId - idx) }
            val nextCursor = (msgId - count).coerceAtLeast(0L)
            gateway.pagesByCursor[cursor] = Outcome.Success(
                TelegramDiscoveryPage(backups = items, nextFromMessageId = nextCursor, ignoredNonPhotxCount = 1)
            )
            cursor = nextCursor
            msgId -= count
        }

        var continuations = 0
        val engine = CloudRecoveryEngine(
            mediaDao = db.mediaDao(),
            recoverySessionDao = db.recoverySessionDao(),
            telegramBackupGateway = gateway,
            uploadFileStager = FakeStager(),
            dispatcherProvider = dispatchers,
            pageSize = pageSize,
            maxPagesPerBatch = 25,
            scheduleContinuation = { continuations += 1 }
        )

        var lastSession = (engine.runCloudRecoveryBatch() as Outcome.Success).value
        var batches = 1
        while (lastSession.status == RecoveryStatus.RUNNING) {
            lastSession = (engine.runCloudRecoveryBatch() as Outcome.Success).value
            batches += 1
        }

        assertEquals(RecoveryStatus.COMPLETED, lastSession.status)
        assertEquals(totalItems, lastSession.discoveredCount)
        assertEquals(totalItems, lastSession.insertedCloudOnlyCount)
        assertTrue(batches > 1)
        assertTrue(continuations >= 1)
        assertEquals(totalItems, db.mediaDao().findCloudOnlyItems().size)
    }

    @Test
    fun `given stale recovery worker_when newer worker holds token_then atomic page commit is fenced`() = runTest {
        val dao = db.recoverySessionDao()
        val acqA = dao.tryAcquireLease(
            sessionId = "101:42",
            accountUserId = 101L,
            chatId = 42L,
            owner = "worker-A",
            nowEpochMs = 1_000L,
            leaseDurationMs = 5_000L,
            highWaterMessageId = 100L,
            restartFromScratch = false
        ) as com.example.photx.core.database.RecoveryLeaseResult.Acquired
        val acqB = dao.tryAcquireLease(
            sessionId = "101:42",
            accountUserId = 101L,
            chatId = 42L,
            owner = "worker-B",
            nowEpochMs = 10_000L,
            leaseDurationMs = 5_000L,
            highWaterMessageId = 100L,
            restartFromScratch = false
        ) as com.example.photx.core.database.RecoveryLeaseResult.Acquired
        assertTrue(acqB.fencingToken > acqA.fencingToken)

        val staleCommit = dao.commitRecoveryPageAtomically(
            mediaDao = db.mediaDao(),
            sessionId = "101:42",
            accountUserId = 101L,
            chatId = 42L,
            leaseOwner = "worker-A",
            fencingToken = acqA.fencingToken,
            nowEpochMs = 10_500L,
            leaseDurationMs = 5_000L,
            nextCursorMessageId = 50L,
            inCatchUpPhase = false,
            nextStatus = RecoveryStatus.RUNNING,
            ignoredNonPhotxDelta = 3,
            actions = listOf(
                RecoveryPageItemAction(
                    cloudMessageId = 99L,
                    discoveredEntity = backup(99L).toCloudOnlyEntity()
                )
            )
        )
        assertEquals(RecoveryPageCommitResult.FencedOrExpired, staleCommit)
        assertEquals(0, db.mediaDao().findCloudOnlyItems().size)
        assertEquals(0, dao.getSession("101:42")!!.discoveredCount)
    }

    @Test
    fun `given modified local file_when discovering remote backup_then records conflict and keeps cloud only`() =
        runTest {
            val remote = backup(500L, shaSuffix = 500)
            val localUri = "content://media/external/images/media/500"
            db.mediaDao().upsertLocalMedia(
                LocalMediaDiscovery(
                    id = "local-500",
                    localUri = localUri,
                    mediaType = MediaType.IMAGE,
                    fileName = "img_500.jpg",
                    mimeType = "image/jpeg",
                    sizeBytes = 2048L,
                    width = 100,
                    height = 100,
                    durationMs = 0L,
                    takenAt = 1_700_000_000L
                )
            )
            // Seed stale SHA matching remote, while actual file bytes now hash to a different digest.
            db.mediaDao().updateLocalSha256IfMissing("local-500", remote.metadata.sha256)
            val stager = FakeStager(mutableMapOf(localUri to "f".repeat(64)))
            val gateway = FakeDiscoveryGateway().apply {
                pagesByCursor[0L] = Outcome.Success(
                    TelegramDiscoveryPage(backups = listOf(remote), nextFromMessageId = 0L, ignoredNonPhotxCount = 0)
                )
            }
            val engine = CloudRecoveryEngine(
                mediaDao = db.mediaDao(),
                recoverySessionDao = db.recoverySessionDao(),
                telegramBackupGateway = gateway,
                uploadFileStager = stager,
                dispatcherProvider = dispatchers
            )

            val session = (engine.runCloudRecoveryBatch() as Outcome.Success).value
            assertEquals(RecoveryStatus.COMPLETED, session.status)
            assertEquals(1, session.integrityConflictCount)
            assertEquals(1, session.insertedCloudOnlyCount)
            assertEquals(0, session.matchedLocalPromotedCount)
            assertEquals(SyncState.LOCAL_ONLY, db.mediaDao().getById("local-500")!!.syncState)
            assertEquals(1, db.recoverySessionDao().getAllIntegrityConflicts().size)
            assertEquals(1, db.mediaDao().findCloudOnlyItems().size)

            // Re-running discovery does not create duplicate conflict rows.
            engine.runCloudRecoveryBatch(restartFromScratch = true)
            assertEquals(1, db.recoverySessionDao().getAllIntegrityConflicts().size)
        }

    @Test
    fun `given unfinished unowned recovery session_when reconciler runs_then schedules once without duplicating`() =
        runTest {
            val dao = db.recoverySessionDao()
            val acq = dao.tryAcquireLease(
                sessionId = "101:42",
                accountUserId = 101L,
                chatId = 42L,
                owner = "crashed-worker",
                nowEpochMs = 1_000L,
                leaseDurationMs = 1_000L,
                highWaterMessageId = 50L,
                restartFromScratch = false
            ) as com.example.photx.core.database.RecoveryLeaseResult.Acquired
            assertTrue(acq.fencingToken > 0L)

            var scheduledCalls = 0
            var alreadyScheduled = false
            val engine = CloudRecoveryEngine(
                mediaDao = db.mediaDao(),
                recoverySessionDao = dao,
                telegramBackupGateway = FakeDiscoveryGateway(),
                uploadFileStager = FakeStager(),
                dispatcherProvider = dispatchers,
                nowMsProvider = { 5_000L },
                scheduleContinuation = { scheduledCalls += 1 },
                isContinuationScheduled = { alreadyScheduled }
            )

            assertEquals(1, engine.reconcilePendingRecoveryContinuations())
            assertEquals(1, scheduledCalls)

            alreadyScheduled = true
            assertEquals(0, engine.reconcilePendingRecoveryContinuations())
            assertEquals(1, scheduledCalls)
        }

    @Test
    fun `given empty initial page with raw highWater_when new backup arrives_then catchUp discovers it`() = runTest {
        val gateway = FakeDiscoveryGateway()
        // Page 0 has 0 #photx documents, but raw Telegram history has newestRawMessageId = 1000L.
        gateway.pagesByCursor[0L] = Outcome.Success(
            TelegramDiscoveryPage(
                backups = emptyList(),
                nextFromMessageId = 0L,
                ignoredNonPhotxCount = 10,
                newestRawMessageId = 1000L
            )
        )
        val engine = CloudRecoveryEngine(
            mediaDao = db.mediaDao(),
            recoverySessionDao = db.recoverySessionDao(),
            telegramBackupGateway = gateway,
            uploadFileStager = FakeStager(),
            dispatcherProvider = dispatchers,
            maxPagesPerBatch = 1
        )

        val firstBatch = (engine.runCloudRecoveryBatch() as Outcome.Success).value
        assertEquals(RecoveryStatus.RUNNING, firstBatch.status)
        assertTrue(firstBatch.inCatchUpPhase)
        assertEquals(1000L, firstBatch.highWaterMessageId)

        // While initial scan ran, a new backup (messageId = 1001L) arrived above highWaterMessageId.
        gateway.pagesByCursor[0L] = Outcome.Success(
            TelegramDiscoveryPage(
                backups = listOf(backup(1001L)),
                nextFromMessageId = 1000L,
                ignoredNonPhotxCount = 0,
                newestRawMessageId = 1001L
            )
        )
        val catchUpBatch = (engine.runCloudRecoveryBatch() as Outcome.Success).value
        assertEquals(RecoveryStatus.COMPLETED, catchUpBatch.status)
        assertEquals(1, catchUpBatch.insertedCloudOnlyCount)
    }

    @Test
    fun `given account switch_then isolates recovery sessions and cloud records per account`() = runTest {
        val gateway101 = FakeDiscoveryGateway(accountCtx = 101L to 42L).apply {
            pagesByCursor[0L] = Outcome.Success(
                TelegramDiscoveryPage(backups = listOf(backup(10L)), nextFromMessageId = 0L, ignoredNonPhotxCount = 0)
            )
        }
        val engine101 = CloudRecoveryEngine(
            mediaDao = db.mediaDao(),
            recoverySessionDao = db.recoverySessionDao(),
            telegramBackupGateway = gateway101,
            uploadFileStager = FakeStager(),
            dispatcherProvider = dispatchers
        )
        val s101 = (engine101.runCloudRecoveryBatch() as Outcome.Success).value
        assertEquals("101:42", s101.sessionId)

        val gateway202 = FakeDiscoveryGateway(accountCtx = 202L to 84L).apply {
            pagesByCursor[0L] = Outcome.Success(
                TelegramDiscoveryPage(
                    backups = listOf(backup(10L).copy(chatId = 84L)),
                    nextFromMessageId = 0L,
                    ignoredNonPhotxCount = 0
                )
            )
        }
        val engine202 = CloudRecoveryEngine(
            mediaDao = db.mediaDao(),
            recoverySessionDao = db.recoverySessionDao(),
            telegramBackupGateway = gateway202,
            uploadFileStager = FakeStager(),
            dispatcherProvider = dispatchers
        )
        val s202 = (engine202.runCloudRecoveryBatch() as Outcome.Success).value
        assertEquals("202:84", s202.sessionId)
        assertEquals(1, s202.insertedCloudOnlyCount)
        assertEquals(2, db.mediaDao().findCloudOnlyItems().size)
    }
}
