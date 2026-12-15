package com.example.photx.core.data.recovery

import com.example.photx.core.common.AppError
import com.example.photx.core.common.DispatcherProvider
import com.example.photx.core.common.Outcome
import com.example.photx.core.data.toCloudOnlyEntity
import com.example.photx.core.database.MediaDao
import com.example.photx.core.database.MediaItemEntity
import com.example.photx.core.database.RecoveryIntegrityConflictEntity
import com.example.photx.core.database.RecoveryLeaseResult
import com.example.photx.core.database.RecoveryPageCommitResult
import com.example.photx.core.database.RecoveryPageItemAction
import com.example.photx.core.database.RecoverySessionDao
import com.example.photx.core.database.RecoverySessionEntity
import com.example.photx.core.database.VerifiedLocalPromotionEvidence
import com.example.photx.core.domain.backup.TelegramBackupGateway
import com.example.photx.core.domain.backup.TelegramConfirmedBackup
import com.example.photx.core.domain.backup.isRetryableTelegramError
import com.example.photx.core.domain.recovery.RecoveryRepository
import com.example.photx.core.domain.recovery.RecoverySession
import com.example.photx.core.media.MediaUriExistenceProbe
import com.example.photx.core.media.UploadFileStager
import com.example.photx.core.model.RecoveryStatus
import com.example.photx.core.model.SyncState
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Bounded, resumable, account-scoped cross-device cloud recovery engine.
 *
 * Commits each Telegram history page atomically inside a fenced Room transaction, verifies
 * local file content with a fresh streaming SHA-256 outside the transaction before promoting
 * local matches, persists integrity conflicts separately, and runs a catch-up scan before
 * marking the session [RecoveryStatus.COMPLETED].
 */
@Suppress("LongParameterList", "TooManyFunctions")
internal class CloudRecoveryEngine(
    private val mediaDao: MediaDao,
    private val recoverySessionDao: RecoverySessionDao,
    private val telegramBackupGateway: TelegramBackupGateway,
    private val uploadFileStager: UploadFileStager?,
    private val dispatcherProvider: DispatcherProvider,
    private val nowMsProvider: () -> Long = System::currentTimeMillis,
    private val pageSize: Int = DEFAULT_PAGE_SIZE,
    private val maxPagesPerBatch: Int = DEFAULT_MAX_PAGES_PER_BATCH,
    private val leaseDurationMs: Long = DEFAULT_LEASE_DURATION_MS,
    private val uriExistenceProbe: MediaUriExistenceProbe? = null,
    private val scheduleContinuation: suspend () -> Unit = {},
    private val isContinuationScheduled: suspend () -> Boolean = { false }
) : RecoveryRepository {
    @Inject
    constructor(
        mediaDao: MediaDao,
        recoverySessionDao: RecoverySessionDao,
        telegramBackupGateway: TelegramBackupGateway,
        uploadFileStager: UploadFileStager,
        dispatcherProvider: DispatcherProvider,
        uriExistenceProbe: MediaUriExistenceProbe,
        continuationScheduler: CloudRecoveryContinuationScheduler
    ) : this(
        mediaDao = mediaDao,
        recoverySessionDao = recoverySessionDao,
        telegramBackupGateway = telegramBackupGateway,
        uploadFileStager = uploadFileStager,
        dispatcherProvider = dispatcherProvider,
        nowMsProvider = { System.currentTimeMillis() },
        uriExistenceProbe = uriExistenceProbe,
        scheduleContinuation = { continuationScheduler.enqueueContinuation() },
        isContinuationScheduled = { continuationScheduler.hasActiveOrEnqueuedWork() }
    )

    override fun observeLatestRecoverySession(): Flow<RecoverySession?> =
        recoverySessionDao.observeLatestSession().map { it?.toDomain() }

    override suspend fun runCloudRecoveryBatch(restartFromScratch: Boolean): Outcome<RecoverySession, AppError> =
        runBatchWithWorkerId(
            workerId = UUID.randomUUID().toString(),
            restartFromScratch = restartFromScratch,
            maxPagesOverride = maxPagesPerBatch
        )

    @Suppress("ReturnCount")
    internal suspend fun runBatchWithWorkerId(
        workerId: String,
        restartFromScratch: Boolean = false,
        maxPagesOverride: Int = maxPagesPerBatch
    ): Outcome<RecoverySession, AppError> = withContext(dispatcherProvider.io) {
        val (accountUserId, chatId) = when (val ctx = telegramBackupGateway.resolveRecoveryAccountContext()) {
            is Outcome.Failure -> return@withContext ctx
            is Outcome.Success -> ctx.value
        }
        val sessionId = "$accountUserId:$chatId"
        val lease = recoverySessionDao.tryAcquireLease(
            sessionId = sessionId,
            accountUserId = accountUserId,
            chatId = chatId,
            owner = workerId,
            nowEpochMs = nowMsProvider(),
            leaseDurationMs = leaseDurationMs,
            highWaterMessageId = 0L,
            restartFromScratch = restartFromScratch
        )
        val acquired = when (lease) {
            is RecoveryLeaseResult.Busy -> return@withContext Outcome.Failure(
                AppError.Unexpected("Recovery session is currently owned by ${lease.currentOwner}.")
            )

            is RecoveryLeaseResult.Acquired -> lease
        }

        executeAcquiredBatch(
            acquired = acquired,
            accountUserId = accountUserId,
            chatId = chatId,
            workerId = workerId,
            maxPages = maxPagesOverride
        )
    }

    @Suppress("LoopWithTooManyJumpStatements")
    private suspend fun executeAcquiredBatch(
        acquired: RecoveryLeaseResult.Acquired,
        accountUserId: Long,
        chatId: Long,
        workerId: String,
        maxPages: Int
    ): Outcome<RecoverySession, AppError> {
        var session = acquired.session
        val token = acquired.fencingToken
        var pagesProcessed = 0
        var failureOutcome: Outcome.Failure<AppError>? = null
        while (pagesProcessed < maxPages && session.status == RecoveryStatus.RUNNING) {
            when (val step = processSinglePage(session, accountUserId, chatId, workerId, token)) {
                is Outcome.Failure -> {
                    failureOutcome = step
                    break
                }

                is Outcome.Success -> {
                    session = step.value
                    pagesProcessed += 1
                }
            }
        }
        return if (failureOutcome != null) {
            failureOutcome
        } else {
            if (session.status == RecoveryStatus.RUNNING) {
                recoverySessionDao.releaseLease(
                    sessionId = session.sessionId,
                    leaseOwner = workerId,
                    fencingToken = token,
                    status = RecoveryStatus.RUNNING,
                    retryable = true,
                    lastError = null,
                    nowEpochMs = nowMsProvider()
                )
                scheduleContinuation()
            }
            Outcome.Success(session.toDomain())
        }
    }

    @Suppress("ReturnCount")
    private suspend fun processSinglePage(
        session: RecoverySessionEntity,
        accountUserId: Long,
        chatId: Long,
        workerId: String,
        token: Long
    ): Outcome<RecoverySessionEntity, AppError> {
        val pageOutcome = telegramBackupGateway.discoverBackedUpDocuments(
            fromMessageId = session.nextCursorMessageId,
            limit = pageSize
        )
        if (pageOutcome is Outcome.Failure) {
            recoverySessionDao.releaseLease(
                sessionId = session.sessionId,
                leaseOwner = workerId,
                fencingToken = token,
                status = RecoveryStatus.FAILED,
                retryable = isRetryableTelegramError(pageOutcome.error),
                lastError = pageOutcome.error.message,
                nowEpochMs = nowMsProvider()
            )
            return pageOutcome
        }
        val page = (pageOutcome as Outcome.Success).value
        val pageHighWater = if (session.highWaterMessageId == 0L) {
            maxOf(page.newestRawMessageId, page.backups.maxOfOrNull { it.messageId } ?: 0L)
        } else {
            session.highWaterMessageId
        }
        val actions = buildPageActions(
            backups = page.backups,
            accountUserId = accountUserId,
            chatId = chatId,
            inCatchUp = session.inCatchUpPhase,
            highWaterMessageId = session.highWaterMessageId
        )
        val nextStep = computeNextCursorAndStatus(
            session = session.copy(highWaterMessageId = pageHighWater),
            rawNextCursor = page.nextFromMessageId,
            backups = page.backups
        )
        val commit = recoverySessionDao.commitRecoveryPageAtomically(
            mediaDao = mediaDao,
            sessionId = session.sessionId,
            accountUserId = accountUserId,
            chatId = chatId,
            leaseOwner = workerId,
            fencingToken = token,
            nowEpochMs = nowMsProvider(),
            leaseDurationMs = leaseDurationMs,
            nextCursorMessageId = nextStep.nextCursor,
            highWaterMessageId = pageHighWater,
            inCatchUpPhase = nextStep.inCatchUpPhase,
            nextStatus = nextStep.nextStatus,
            ignoredNonPhotxDelta = page.ignoredNonPhotxCount,
            actions = actions
        )
        return when (commit) {
            is RecoveryPageCommitResult.FencedOrExpired ->
                Outcome.Failure(AppError.Unexpected("Recovery lease fenced or expired during commit."))

            is RecoveryPageCommitResult.Committed -> Outcome.Success(commit.session)
        }
    }

    private suspend fun buildPageActions(
        backups: List<TelegramConfirmedBackup>,
        accountUserId: Long,
        chatId: Long,
        inCatchUp: Boolean,
        highWaterMessageId: Long
    ): List<RecoveryPageItemAction> {
        val actions = mutableListOf<RecoveryPageItemAction>()
        for (backup in backups) {
            if (inCatchUp && highWaterMessageId > 0L && backup.messageId <= highWaterMessageId) {
                continue
            }
            val discovered = backup.toCloudOnlyEntity(
                fallbackNowMs = nowMsProvider(),
                accountUserId = accountUserId
            )
            val existing = mediaDao.findCanonicalMatchForRecovery(
                accountUserId = accountUserId,
                correlationToken = discovered.uploadCorrelationToken,
                chatId = backup.chatId,
                messageId = backup.messageId,
                sha256 = backup.metadata.sha256
            )
            val evaluation = evaluateLocalMatch(
                existing = existing,
                backup = backup,
                discovered = discovered,
                accountUserId = accountUserId,
                chatId = chatId
            )
            actions.add(evaluation)
        }
        return actions
    }

    private suspend fun evaluateLocalMatch(
        existing: MediaItemEntity?,
        backup: TelegramConfirmedBackup,
        discovered: MediaItemEntity,
        accountUserId: Long,
        chatId: Long
    ): RecoveryPageItemAction {
        val freshSha = resolveStableFreshLocalSha(existing)
        return when {
            existing == null || freshSha == null -> RecoveryPageItemAction(
                cloudMessageId = backup.messageId,
                discoveredEntity = discovered,
                promotionEvidence = null,
                conflict = null
            )

            freshSha.equals(backup.metadata.sha256, ignoreCase = true) -> RecoveryPageItemAction(
                cloudMessageId = backup.messageId,
                discoveredEntity = discovered,
                promotionEvidence = VerifiedLocalPromotionEvidence(
                    localMediaId = existing.id,
                    verifiedLocalSha256 = freshSha
                ),
                conflict = null
            )

            else -> RecoveryPageItemAction(
                cloudMessageId = backup.messageId,
                discoveredEntity = discovered,
                promotionEvidence = null,
                conflict = RecoveryIntegrityConflictEntity(
                    id = "$accountUserId:$chatId:${backup.messageId}:${existing.id}",
                    accountUserId = accountUserId,
                    chatId = chatId,
                    cloudMessageId = backup.messageId,
                    cloudMediaId = discovered.id,
                    localMediaId = existing.id,
                    expectedSha256 = backup.metadata.sha256,
                    actualLocalSha256 = freshSha,
                    detectedAtEpochMs = nowMsProvider()
                )
            )
        }
    }

    private suspend fun resolveStableFreshLocalSha(existing: MediaItemEntity?): String? {
        val localUri = existing?.localUri
        val stager = uploadFileStager
        val eligible = existing != null &&
            !localUri.isNullOrBlank() &&
            existing.syncState in PROMOTABLE_LOCAL_STATES &&
            stager != null
        if (!eligible) return null
        val beforeLive = uriExistenceProbe?.readSourceFingerprint(localUri!!)
        val freshSha = (stager!!.computeSha256(localUri!!) as? Outcome.Success)?.value
        val afterLive = uriExistenceProbe?.readSourceFingerprint(localUri)
        val latest = mediaDao.getById(existing!!.id)
        val liveStable = (beforeLive == null && afterLive == null) || beforeLive == afterLive
        val sourceStable = latest != null &&
            latest.localUri == existing.localUri &&
            latest.sizeBytes == existing.sizeBytes &&
            latest.takenAt == existing.takenAt &&
            latest.dateModifiedEpochMs == existing.dateModifiedEpochMs &&
            latest.generationModified == existing.generationModified &&
            liveStable
        return freshSha?.takeIf { sourceStable && it.isNotBlank() }
    }

    private fun computeNextCursorAndStatus(
        session: RecoverySessionEntity,
        rawNextCursor: Long,
        backups: List<TelegramConfirmedBackup>
    ): NextStep {
        val reachedPageEnd = rawNextCursor <= 0L || rawNextCursor == session.nextCursorMessageId
        val inCatchUp = session.inCatchUpPhase
        val hasHighWater = session.highWaterMessageId > 0L
        val needsCatchUp = hasHighWater && (session.nextCursorMessageId > 0L || backups.isEmpty())

        return when {
            inCatchUp && (reachedPageEnd || isCatchUpBoundaryReached(session, rawNextCursor, backups)) ->
                NextStep(nextCursor = 0L, inCatchUpPhase = true, nextStatus = RecoveryStatus.COMPLETED)

            !inCatchUp && reachedPageEnd && needsCatchUp ->
                NextStep(nextCursor = 0L, inCatchUpPhase = true, nextStatus = RecoveryStatus.RUNNING)

            !inCatchUp && reachedPageEnd ->
                NextStep(nextCursor = 0L, inCatchUpPhase = false, nextStatus = RecoveryStatus.COMPLETED)

            else ->
                NextStep(
                    nextCursor = rawNextCursor,
                    inCatchUpPhase = inCatchUp,
                    nextStatus = RecoveryStatus.RUNNING
                )
        }
    }

    private fun isCatchUpBoundaryReached(
        session: RecoverySessionEntity,
        rawNextCursor: Long,
        backups: List<TelegramConfirmedBackup>
    ): Boolean = session.highWaterMessageId > 0L &&
        (rawNextCursor <= session.highWaterMessageId || backups.any { it.messageId <= session.highWaterMessageId })

    override suspend fun reconcilePendingRecoveryContinuations(): Int = withContext(dispatcherProvider.io) {
        val resumable = recoverySessionDao.findResumableUnownedSessions(nowMsProvider())
        if (resumable.isEmpty()) return@withContext 0
        if (isContinuationScheduled()) return@withContext 0
        scheduleContinuation()
        resumable.size
    }

    private data class NextStep(val nextCursor: Long, val inCatchUpPhase: Boolean, val nextStatus: RecoveryStatus)

    companion object {
        const val DEFAULT_PAGE_SIZE = 50
        const val DEFAULT_MAX_PAGES_PER_BATCH = 10
        const val DEFAULT_LEASE_DURATION_MS = 120_000L
        private val PROMOTABLE_LOCAL_STATES = setOf(SyncState.LOCAL_ONLY, SyncState.QUEUED, SyncState.FAILED)
    }
}

internal interface CloudRecoveryContinuationScheduler {
    suspend fun enqueueContinuation()

    suspend fun hasActiveOrEnqueuedWork(): Boolean
}

private fun RecoverySessionEntity.toDomain(): RecoverySession = RecoverySession(
    sessionId = sessionId,
    accountUserId = accountUserId,
    chatId = chatId,
    status = status,
    highWaterMessageId = highWaterMessageId,
    nextCursorMessageId = nextCursorMessageId,
    inCatchUpPhase = inCatchUpPhase,
    discoveredCount = discoveredCount,
    matchedExistingCount = matchedExistingCount,
    matchedLocalPromotedCount = matchedLocalPromotedCount,
    insertedCloudOnlyCount = insertedCloudOnlyCount,
    duplicateSkippedCount = duplicateSkippedCount,
    ignoredNonPhotxCount = ignoredNonPhotxCount,
    integrityConflictCount = integrityConflictCount,
    failedCount = failedCount,
    retryable = retryable,
    lastError = lastError,
    startEpochMs = startEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
    completedAtEpochMs = completedAtEpochMs
)
