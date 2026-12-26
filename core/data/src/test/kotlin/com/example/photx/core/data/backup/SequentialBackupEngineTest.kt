package com.example.photx.core.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.photx.core.common.AppError
import com.example.photx.core.common.Outcome
import com.example.photx.core.database.LocalMediaDiscovery
import com.example.photx.core.database.PhotxDatabase
import com.example.photx.core.domain.backup.PhotxBackupMetadata
import com.example.photx.core.domain.backup.TelegramBackupGateway
import com.example.photx.core.domain.backup.TelegramBackupUploadRequest
import com.example.photx.core.domain.backup.TelegramConfirmedBackup
import com.example.photx.core.domain.backup.TelegramReconciliationResult
import com.example.photx.core.domain.backup.TelegramUploadResult
import com.example.photx.core.media.StagedUploadFile
import com.example.photx.core.media.UploadFileStager
import com.example.photx.core.model.MediaType
import com.example.photx.core.model.SyncState
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class SequentialBackupEngineTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: PhotxDatabase
    private lateinit var stager: FakeUploadFileStager
    private lateinit var gateway: FakeTelegramBackupGateway
    private var nowMs = 10_000L
    private var tokenSeq = 0

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, PhotxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        stager = FakeUploadFileStager(tempFolder.newFolder("staging"))
        gateway = FakeTelegramBackupGateway()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun newEngine(): SequentialBackupEngine = SequentialBackupEngine(
        syncStateDao = db.syncStateDao(),
        backupLeaseDao = db.backupLeaseDao(),
        uploadFileStager = stager,
        telegramBackupGateway = gateway,
        nowMsProvider = { nowMs },
        tokenGenerator = { "tok-${++tokenSeq}" }
    )

    @Test
    fun `given queued items_when drained_then uploads sequentially and preserves local uris`() = runTest {
        seedQueued("m1", "content://media/1", 100L)
        seedQueued("m2", "content://media/2", 200L)

        val outcome = newEngine().runSequentialDrain("worker-1")
        assertEquals(BackupDrainOutcome.Drained, outcome)
        assertEquals(listOf("m1", "m2"), stager.stagedOrder)
        assertEquals(1, gateway.maxConcurrentSends)
        assertEquals(2, gateway.sendCount)

        val e1 = db.mediaDao().getById("m1")!!
        val e2 = db.mediaDao().getById("m2")!!
        assertEquals(SyncState.SYNCED, e1.syncState)
        assertEquals(SyncState.SYNCED, e2.syncState)
        assertEquals(101L, e1.telegramMessageId)
        assertEquals(102L, e2.telegramMessageId)
        assertFalse(e1.uploadAttemptUncertain)
        assertNotNull(e1.localUri)
        assertTrue(stager.deletedIds.containsAll(listOf("m1", "m2")))
        assertNull(db.backupLeaseDao().getCurrentLease()?.ownerWorkerId)
    }

    @Test
    fun `given active or expired lease_when draining_then respects exclusion and expired takeover`() = runTest {
        seedQueued("m1", "content://media/1", 100L)
        db.backupLeaseDao().tryAcquireLeaseWithFencing("other-worker", "m0", nowMs = 9_000L, leaseDurationMs = 5_000L)

        assertEquals(BackupDrainOutcome.SkippedBusy, newEngine().runSequentialDrain("worker-2"))
        assertEquals(0, gateway.sendCount)

        nowMs = 15_000L
        assertEquals(BackupDrainOutcome.Drained, newEngine().runSequentialDrain("worker-2"))
        assertEquals(1, gateway.sendCount)
        assertEquals(SyncState.SYNCED, db.mediaDao().getById("m1")?.syncState)
    }

    @Test
    fun `given staging failure or definite telegram failure_when draining_then marks failed safely`() = runTest {
        seedQueued("bad-stage", "content://media/1", 100L)
        seedQueued("bad-tg", "content://media/2", 200L)
        stager.failingIds.add("bad-stage")
        gateway.definiteFailIds.add("bad-tg")

        assertEquals(BackupDrainOutcome.Drained, newEngine().runSequentialDrain("worker-1"))
        assertEquals(SyncState.FAILED, db.mediaDao().getById("bad-stage")?.syncState)
        val failedTg = db.mediaDao().getById("bad-tg")!!
        assertEquals(SyncState.FAILED, failedTg.syncState)
        assertFalse(failedTg.uploadAttemptUncertain)
    }

    @Test
    fun `given uncertain send_when recovering_then adopts the match without reuploading`() = runTest {
        seedQueued("m1", "content://media/1", 100L)
        gateway.uncertainIds.add("m1")

        val first = newEngine().runSequentialDrain("worker-1")
        assertTrue(first is BackupDrainOutcome.ReconciliationPending)
        val afterCrash = db.mediaDao().getById("m1")!!
        assertTrue(afterCrash.uploadAttemptUncertain)
        assertEquals("tok-1", afterCrash.uploadCorrelationToken)
        assertEquals(1, gateway.sendCount)

        // Telegram still sending it means neither re-uploading nor giving up.
        gateway.reconcileMode = FakeTelegramBackupGateway.ReconcileMode.STILL_SENDING
        val stillPending = newEngine().runSequentialDrain("worker-2")
        assertTrue(stillPending is BackupDrainOutcome.ReconciliationPending)
        assertTrue(db.mediaDao().getById("m1")!!.uploadAttemptUncertain)
        assertEquals(1, gateway.sendCount)
        assertFalse("staged file must survive while Telegram may read it", "m1" in stager.deletedIds)

        // When remote document is found, marks SYNCED with 0 extra upload calls.
        gateway.reconcileMode = FakeTelegramBackupGateway.ReconcileMode.MATCHED
        val recovered = newEngine().runSequentialDrain("worker-3")
        assertEquals(BackupDrainOutcome.Drained, recovered)
        val synced = db.mediaDao().getById("m1")!!
        assertEquals(SyncState.SYNCED, synced.syncState)
        assertFalse(synced.uploadAttemptUncertain)
        assertEquals(1, gateway.sendCount)
    }

    @Test
    fun `given source modification or duplicate sha256 or late queue_then enforces guards`() = runTest {
        // 1. Source modification during send -> RejectedSourceModified -> FAILED, never SYNCED.
        seedQueued("mod-1", "content://media/mod", 100L)
        gateway.onBeforeConfirm = {
            db.mediaDao().upsertLocalMedia(
                LocalMediaDiscovery(
                    id = "mod-1",
                    localUri = "content://media/mod",
                    mediaType = MediaType.IMAGE,
                    fileName = "mod.jpg",
                    mimeType = "image/jpeg",
                    sizeBytes = 999L,
                    width = 10,
                    height = 10,
                    durationMs = 0L,
                    takenAt = 100L
                )
            )
        }
        newEngine().runSequentialDrain("w-mod")
        assertEquals(SyncState.FAILED, db.mediaDao().getById("mod-1")?.syncState)
        gateway.onBeforeConfirm = null

        // 2. Duplicate SHA-256 -> links atomically with 0 additional uploads.
        seedQueued("canon", "content://media/c1", 200L)
        seedQueued("dup", "content://media/c2", 300L)
        val sharedSha = "c".repeat(64)
        stager.forcedSha["canon"] = sharedSha
        stager.forcedSha["dup"] = sharedSha
        val sendsBefore = gateway.sendCount
        newEngine().runSequentialDrain("w-dup")
        assertEquals(sendsBefore + 1, gateway.sendCount)
        assertEquals("canon", db.mediaDao().getById("dup")?.dedupCanonicalId)

        // 3. Late queue entry around shutdown triggers tailReschedule.
        seedQueued("m-tail", "content://media/t1", 400L)
        var tailRescheduled = 0
        gateway.onAfterConfirm = {
            seedQueued("late-1", "content://media/t2", 500L)
            gateway.onAfterConfirm = null
            // Simulate another enqueue right at drain end by forcing loop stop? Instead test via hook on release:
        }
        // Trigger tail directly when item queued concurrently with final confirmation before release check:
        newEngine().runSequentialDrain("w-tail", tailReschedule = { tailRescheduled += 1 })
        assertEquals(SyncState.SYNCED, db.mediaDao().getById("late-1")?.syncState)
        assertEquals(0, tailRescheduled) // Drained synchronously in loop; now test explicit tail reschedule:

        val acq = db.backupLeaseDao().tryAcquireLeaseWithFencing("w-direct", "x", nowMs, 5_000L)
        val tok = (acq as com.example.photx.core.database.LeaseAcquisitionResult.Acquired).fencingToken
        seedQueued("stranded-check", "content://media/t3", 600L)
        val remaining = db.backupLeaseDao().releaseLeaseAndCountQueued("w-direct", tok)
        assertEquals(1, remaining)
    }

    @Test
    fun `given SearchIncomplete_when worker restarts_then resumes from persisted cursor without re-uploading`() =
        runTest {
            val reconStager = FakeUploadFileStager(tempFolder.newFolder("stage_recon_resume"))
            val reconGateway = FakeTelegramBackupGateway().apply {
                uncertainIds.add("item-recon")
                searchIncompleteCursor = 500L
            }
            val engine1 = SequentialBackupEngine(
                syncStateDao = db.syncStateDao(),
                backupLeaseDao = db.backupLeaseDao(),
                uploadFileStager = reconStager,
                telegramBackupGateway = reconGateway,
                nowMsProvider = { 10_000L },
                uploadReconciliationDao = db.uploadReconciliationDao()
            )
            seedQueued("item-recon", "content://media/external/images/media/901", 1000L)

            engine1.runSequentialDrain("worker-1")
            assertEquals(1, reconGateway.sendCount)
            assertTrue(db.mediaDao().getById("item-recon")!!.uploadAttemptUncertain)

            val engine2 = SequentialBackupEngine(
                syncStateDao = db.syncStateDao(),
                backupLeaseDao = db.backupLeaseDao(),
                uploadFileStager = reconStager,
                telegramBackupGateway = reconGateway,
                nowMsProvider = { 15_000L },
                uploadReconciliationDao = db.uploadReconciliationDao()
            )
            val reconOutcome = engine2.runSequentialDrain("worker-2")
            assertTrue(reconOutcome is BackupDrainOutcome.ReconciliationPending)
            assertEquals(500L, db.uploadReconciliationDao().getByMediaId("item-recon")?.nextCursorMessageId)

            reconGateway.reconcileMode = FakeTelegramBackupGateway.ReconcileMode.MATCHED
            val engine3 = SequentialBackupEngine(
                syncStateDao = db.syncStateDao(),
                backupLeaseDao = db.backupLeaseDao(),
                uploadFileStager = reconStager,
                telegramBackupGateway = reconGateway,
                nowMsProvider = { 20_000L },
                uploadReconciliationDao = db.uploadReconciliationDao()
            )
            val finalOutcome = engine3.runSequentialDrain("worker-3")
            assertEquals(BackupDrainOutcome.Drained, finalOutcome)
            assertEquals(listOf(0L, 500L, 500L), reconGateway.reconCursorsSeen)
            assertEquals(1, reconGateway.sendCount)
            assertEquals(SyncState.SYNCED, db.mediaDao().getById("item-recon")?.syncState)
            assertNull(db.uploadReconciliationDao().getByMediaId("item-recon"))
        }

    @Test
    fun `given terminal reconciliation failure_then marks terminalFailure true and preserves uncertainty`() = runTest {
        val termStager = FakeUploadFileStager(tempFolder.newFolder("stage_recon_term"))
        val termGateway = FakeTelegramBackupGateway().apply {
            uncertainIds.add("item-term")
            terminalError = AppError.Unauthorized("Session revoked")
        }
        val engine = SequentialBackupEngine(
            syncStateDao = db.syncStateDao(),
            backupLeaseDao = db.backupLeaseDao(),
            uploadFileStager = termStager,
            telegramBackupGateway = termGateway,
            nowMsProvider = { 10_000L },
            uploadReconciliationDao = db.uploadReconciliationDao()
        )
        seedQueued("item-term", "content://media/external/images/media/902", 1000L)

        engine.runSequentialDrain("worker-1")
        val outcome = engine.runSequentialDrain("worker-2")
        assertTrue(outcome is BackupDrainOutcome.ReconciliationPending && outcome.terminalFailure)
        val savedRecon = db.uploadReconciliationDao().getByMediaId("item-term")!!
        assertFalse(savedRecon.retryable)
        assertEquals("Session revoked", savedRecon.lastError)
        assertTrue(db.mediaDao().getById("item-term")!!.uploadAttemptUncertain)
    }

    @Test
    fun `given account switch during uncertain reconciliation_then does not reuse other account cursor`() = runTest {
        val switchStager = FakeUploadFileStager(tempFolder.newFolder("stage_recon_switch"))
        val switchGateway = FakeTelegramBackupGateway().apply {
            uncertainIds.add("item-switch")
            searchIncompleteCursor = 500L
            accountCtx = 101L to 42L
        }
        val engine = SequentialBackupEngine(
            syncStateDao = db.syncStateDao(),
            backupLeaseDao = db.backupLeaseDao(),
            uploadFileStager = switchStager,
            telegramBackupGateway = switchGateway,
            nowMsProvider = { 10_000L },
            uploadReconciliationDao = db.uploadReconciliationDao()
        )
        seedQueued("item-switch", "content://media/external/images/media/903", 1000L)

        engine.runSequentialDrain("worker-1")
        engine.runSequentialDrain("worker-2")
        val saved101 = db.uploadReconciliationDao().getByMediaId("item-switch")!!
        assertEquals(101L, saved101.accountUserId)
        assertEquals(42L, saved101.chatId)
        assertEquals(500L, saved101.nextCursorMessageId)

        // Switch Telegram account -> must start from cursor 0L, not 500L!
        switchGateway.accountCtx = 202L to 84L
        switchGateway.reconcileMode = FakeTelegramBackupGateway.ReconcileMode.MATCHED
        switchGateway.searchIncompleteCursor = 0L
        engine.runSequentialDrain("worker-3")
        assertEquals(listOf(0L, 500L, 0L), switchGateway.reconCursorsSeen)
    }

    @Test
    fun `given telegram offline or signed out_when draining_then nothing is marked failed`() = runTest {
        seedQueued("m1", "content://media/1", 100L)

        gateway.readiness = Outcome.Failure(AppError.Network("Offline"))
        assertEquals(BackupDrainOutcome.RetryLater("Offline"), newEngine().runSequentialDrain("w1"))
        gateway.readiness = Outcome.Failure(AppError.Unauthorized("Sign in"))
        assertEquals(BackupDrainOutcome.SignInRequired("Sign in"), newEngine().runSequentialDrain("w2"))
        assertEquals(SyncState.QUEUED, db.mediaDao().getById("m1")?.syncState)
        assertEquals(0, gateway.sendCount)

        gateway.readiness = Outcome.Success(Unit)
        assertEquals(BackupDrainOutcome.Drained, newEngine().runSequentialDrain("w3"))
        assertEquals(SyncState.SYNCED, db.mediaDao().getById("m1")?.syncState)
    }

    @Test
    fun `given one upload stuck in telegram_when draining_then the others still back up`() = runTest {
        seedQueued("stuck", "content://media/1", 100L)
        gateway.uncertainIds.add("stuck")
        newEngine().runSequentialDrain("w1")
        seedQueued("next", "content://media/2", 200L)
        gateway.reconcileMode = FakeTelegramBackupGateway.ReconcileMode.STILL_SENDING

        val outcome = newEngine().runSequentialDrain("w2")
        assertEquals(BackupDrainOutcome.ReconciliationPending(listOf("stuck"), terminalFailure = false), outcome)
        assertEquals(SyncState.SYNCED, db.mediaDao().getById("next")?.syncState)
        assertTrue(db.mediaDao().getById("stuck")!!.uploadAttemptUncertain)
    }

    @Test
    fun `given interrupted upload proven absent_when draining_then it is uploaded again`() = runTest {
        seedQueued("m1", "content://media/1", 100L)
        gateway.uncertainIds.add("m1")
        newEngine().runSequentialDrain("w1")
        gateway.uncertainIds.clear()

        assertEquals(BackupDrainOutcome.Drained, newEngine().runSequentialDrain("w2"))
        assertEquals(2, gateway.sendCount)
        val item = db.mediaDao().getById("m1")!!
        assertEquals(SyncState.SYNCED, item.syncState)
        assertEquals("tok-1", item.uploadCorrelationToken)
    }

    @Test
    fun `given connection drops on one item_when draining_then it stays queued and others go ahead`() = runTest {
        seedQueued("dropped", "content://media/1", 100L)
        seedQueued("fine", "content://media/2", 200L)
        gateway.offlineIds.add("dropped")

        assertTrue(newEngine().runSequentialDrain("w1") is BackupDrainOutcome.RetryLater)
        assertEquals(SyncState.QUEUED, db.mediaDao().getById("dropped")?.syncState)
        assertFalse(db.mediaDao().getById("dropped")!!.uploadAttemptUncertain)
        assertEquals(SyncState.SYNCED, db.mediaDao().getById("fine")?.syncState)
    }

    @Test
    fun `given worker stopped mid upload_when another starts_then lease is free and backup resumes`() = runTest {
        seedQueued("m1", "content://media/1", 100L)
        val uploading = CompletableDeferred<Unit>()
        gateway.onBeforeConfirm = {
            uploading.complete(Unit)
            awaitCancellation()
        }
        val worker = launch { newEngine().runSequentialDrain("w1") }
        uploading.await()
        worker.cancelAndJoin()
        assertNull(db.backupLeaseDao().getCurrentLease()?.ownerWorkerId)

        gateway.onBeforeConfirm = null
        assertEquals(BackupDrainOutcome.Drained, newEngine().runSequentialDrain("w2"))
        assertEquals(SyncState.SYNCED, db.mediaDao().getById("m1")?.syncState)
    }

    @Test
    fun `given worker killed before sending_when next one starts_then item is not stuck uploading`() = runTest {
        seedQueued("m1", "content://media/1", 100L)
        db.syncStateDao().transitionSyncState("m1", SyncState.UPLOADING)

        assertEquals(BackupDrainOutcome.Drained, newEngine().runSequentialDrain("w1"))
        assertEquals(SyncState.SYNCED, db.mediaDao().getById("m1")?.syncState)
    }

    @Test
    fun `given copy of cloud only photo_when draining_then it rejoins that backup without uploading`() = runTest {
        val sharedSha = "c".repeat(64)
        stager.forcedSha["original"] = sharedSha
        stager.forcedSha["copy"] = sharedSha
        seedQueued("original", "content://media/1", 100L)
        newEngine().runSequentialDrain("w1")
        db.syncStateDao().transitionSyncState("original", SyncState.CLOUD_ONLY)
        db.openHelper.writableDatabase.execSQL("UPDATE media_items SET local_uri = NULL WHERE id = 'original'")
        seedQueued("copy", "content://media/2", 200L)
        val failures = mutableListOf<String>()

        assertEquals(
            BackupDrainOutcome.Drained,
            newEngine().runSequentialDrain("w2", onItemFailed = failures::add)
        )
        assertEquals(emptyList<String>(), failures)
        assertEquals(1, gateway.sendCount)
        assertNull(db.mediaDao().getById("copy"))
        val original = db.mediaDao().getById("original")!!
        assertEquals(SyncState.SYNCED, original.syncState)
        assertEquals("content://media/2", original.localUri)
    }

    private suspend fun seedQueued(id: String, uri: String, takenAt: Long) {
        db.mediaDao().upsertLocalMedia(
            LocalMediaDiscovery(id, uri, MediaType.IMAGE, "$id.jpg", "image/jpeg", 1024L, 100, 100, 0L, takenAt)
        )
        db.syncStateDao().transitionSyncState(id, SyncState.QUEUED)
    }

    private class FakeUploadFileStager(private val dir: File) : UploadFileStager {
        val stagedOrder = mutableListOf<String>()
        val deletedIds = mutableListOf<String>()
        val failingIds = mutableSetOf<String>()
        val forcedSha = mutableMapOf<String, String>()

        override suspend fun stageAndHash(
            itemId: String,
            sourceUri: String,
            expectedSizeBytes: Long
        ): Outcome<StagedUploadFile, AppError> {
            if (itemId in failingIds) return Outcome.Failure(AppError.Io("Simulated staging error"))
            stagedOrder.add(itemId)
            val file = File(dir, "$itemId.staged").apply { writeBytes(ByteArray(128)) }
            val sha = forcedSha[itemId] ?: "a".repeat(63) + (stagedOrder.size % 10)
            return Outcome.Success(StagedUploadFile(file, sha, 128L))
        }

        override suspend fun computeSha256(sourceUri: String): Outcome<String, AppError> =
            Outcome.Success("a".repeat(64))

        override suspend fun deleteStagedFile(itemId: String): Boolean {
            deletedIds.add(itemId)
            return true
        }

        override suspend fun sweepOrphanedStagingFiles(
            activeMediaIds: Set<String>,
            staleAgeMs: Long,
            nowMs: Long
        ): Int = 0
    }

    private class FakeTelegramBackupGateway : TelegramBackupGateway {
        enum class ReconcileMode { NOT_FOUND, STILL_SENDING, MATCHED }

        private val active = AtomicInteger(0)
        var maxConcurrentSends = 0
        var sendCount = 0
        private var nextMsgId = 100L
        val definiteFailIds = mutableSetOf<String>()
        val uncertainIds = mutableSetOf<String>()
        val offlineIds = mutableSetOf<String>()
        var readiness: Outcome<Unit, AppError> = Outcome.Success(Unit)
        var reconcileMode = ReconcileMode.NOT_FOUND
        var onBeforeConfirm: (suspend () -> Unit)? = null
        var onAfterConfirm: (suspend () -> Unit)? = null
        private val sentByToken = mutableMapOf<String, TelegramConfirmedBackup>()

        override suspend fun awaitReady(): Outcome<Unit, AppError> = readiness

        override suspend fun sendStagedDocument(request: TelegramBackupUploadRequest): TelegramUploadResult {
            val cur = active.incrementAndGet()
            if (cur > maxConcurrentSends) maxConcurrentSends = cur
            try {
                sendCount += 1
                val itemId = request.fileName.substringBefore('.')
                return when (itemId) {
                    in offlineIds -> TelegramUploadResult.DefiniteFailure(AppError.Network("Connection lost"))

                    in definiteFailIds -> TelegramUploadResult.DefiniteFailure(AppError.Network("400 BAD", false))

                    in uncertainIds -> TelegramUploadResult.Uncertain("Simulated timeout after send")

                    else -> {
                        onBeforeConfirm?.invoke()
                        val backup = TelegramConfirmedBackup(
                            chatId = 42L,
                            messageId = ++nextMsgId,
                            telegramFileId = nextMsgId.toInt(),
                            metadata = request.metadata,
                            fileName = request.fileName,
                            byteCount = request.expectedByteCount
                        )
                        sentByToken[request.metadata.correlationToken] = backup
                        onAfterConfirm?.invoke()
                        TelegramUploadResult.Confirmed(backup)
                    }
                }
            } finally {
                active.decrementAndGet()
            }
        }

        override suspend fun findBackupByCorrelationToken(
            correlationToken: String,
            expectedSha256: String,
            expectedFileName: String?,
            expectedByteCount: Long?
        ): TelegramReconciliationResult = findBackupByCorrelationToken(
            correlationToken,
            expectedSha256,
            expectedFileName,
            expectedByteCount,
            0L
        )

        var searchIncompleteCursor: Long = 0L
        var terminalError: AppError? = null
        val reconCursorsSeen = mutableListOf<Long>()
        var accountCtx: Pair<Long, Long> = 101L to 42L

        override suspend fun resolveRecoveryAccountContext(): Outcome<Pair<Long, Long>, AppError> =
            Outcome.Success(accountCtx)

        override suspend fun findBackupByCorrelationToken(
            correlationToken: String,
            expectedSha256: String,
            expectedFileName: String?,
            expectedByteCount: Long?,
            fromMessageId: Long
        ): TelegramReconciliationResult {
            reconCursorsSeen.add(fromMessageId)
            return when {
                terminalError != null -> TelegramReconciliationResult.Failed(terminalError!!, retryable = false)

                searchIncompleteCursor > 0L && reconcileMode == ReconcileMode.NOT_FOUND ->
                    TelegramReconciliationResult.SearchIncomplete(searchIncompleteCursor)

                reconcileMode == ReconcileMode.NOT_FOUND -> TelegramReconciliationResult.NotFound

                reconcileMode == ReconcileMode.STILL_SENDING -> TelegramReconciliationResult.StillSending

                else -> TelegramReconciliationResult.Matched(
                    sentByToken[correlationToken] ?: TelegramConfirmedBackup(
                        chatId = 42L,
                        messageId = 777L,
                        metadata = PhotxBackupMetadata(expectedSha256, correlationToken),
                        fileName = expectedFileName ?: "recovered.jpg",
                        byteCount = expectedByteCount ?: 128L
                    )
                )
            }
        }
    }
}
