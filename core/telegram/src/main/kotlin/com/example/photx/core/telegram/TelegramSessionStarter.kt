package com.example.photx.core.telegram

import com.example.photx.core.common.AppError
import com.example.photx.core.common.Outcome
import com.example.photx.core.domain.auth.AuthRepository
import com.example.photx.core.domain.auth.AuthState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Brings the saved Telegram session up without any screen open, so that a backup Android starts in
 * the background does not find Telegram switched off.
 */
internal class TelegramSessionStarter(
    private val authRepository: AuthRepository,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS
) {
    suspend fun ensureSignedIn(): Outcome<Unit, AppError> {
        val current = authRepository.authState.value
        if (current is AuthState.Initializing || current is AuthState.Closed) {
            val started = authRepository.initialize()
            if (started is Outcome.Failure) return started
        }
        val settled = withTimeoutOrNull(timeoutMs) {
            authRepository.authState.first { it !is AuthState.Initializing && it !is AuthState.WaitingForParameters }
        }
        return when (settled) {
            null -> Outcome.Failure(AppError.Network("Telegram took too long to start."))
            is AuthState.Authenticated -> Outcome.Success(Unit)
            is AuthState.Error -> Outcome.Failure(settled.error)
            else -> Outcome.Failure(AppError.Unauthorized("Sign in to Telegram to back up your photos."))
        }
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000L
    }
}
