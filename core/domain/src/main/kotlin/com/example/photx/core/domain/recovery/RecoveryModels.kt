package com.example.photx.core.domain.recovery

import com.example.photx.core.common.AppError
import com.example.photx.core.common.Outcome
import com.example.photx.core.model.RecoveryStatus
import kotlinx.coroutines.flow.Flow

/**
 * Domain snapshot of a persisted, resumable cross-device cloud catalogue recovery session.
 */
public data class RecoverySession(
    val sessionId: String,
    val accountUserId: Long,
    val chatId: Long,
    val status: RecoveryStatus,
    val highWaterMessageId: Long,
    val nextCursorMessageId: Long,
    val inCatchUpPhase: Boolean,
    val discoveredCount: Int,
    val matchedExistingCount: Int,
    val matchedLocalPromotedCount: Int,
    val insertedCloudOnlyCount: Int,
    val duplicateSkippedCount: Int,
    val ignoredNonPhotxCount: Int,
    val integrityConflictCount: Int,
    val failedCount: Int,
    val retryable: Boolean,
    val lastError: String? = null,
    val startEpochMs: Long = 0L,
    val updatedAtEpochMs: Long = 0L,
    val completedAtEpochMs: Long? = null
)

/**
 * Domain contract for bounded, resumable cross-device cloud catalogue recovery.
 */
public interface RecoveryRepository {
    public fun observeLatestRecoverySession(): Flow<RecoverySession?>

    public suspend fun runCloudRecoveryBatch(restartFromScratch: Boolean = false): Outcome<RecoverySession, AppError>

    public suspend fun reconcilePendingRecoveryContinuations(): Int
}

public class ObserveRecoverySessionUseCase(private val recoveryRepository: RecoveryRepository) {
    public operator fun invoke(): Flow<RecoverySession?> = recoveryRepository.observeLatestRecoverySession()
}

public class RunCloudRecoveryUseCase(private val recoveryRepository: RecoveryRepository) {
    public suspend operator fun invoke(restartFromScratch: Boolean = false): Outcome<RecoverySession, AppError> =
        recoveryRepository.runCloudRecoveryBatch(restartFromScratch = restartFromScratch)
}
