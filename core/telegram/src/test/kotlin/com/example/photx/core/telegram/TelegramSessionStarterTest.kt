package com.example.photx.core.telegram

import com.example.photx.core.common.AppError
import com.example.photx.core.common.Outcome
import com.example.photx.core.domain.auth.AuthRepository
import com.example.photx.core.domain.auth.AuthState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramSessionStarterTest {
    private class FakeAuthRepository(initial: AuthState, private val afterStart: AuthState?) : AuthRepository {
        override val authState = MutableStateFlow(initial)
        var startCount = 0

        override suspend fun initialize(): Outcome<Unit, AppError> {
            startCount += 1
            afterStart?.let { authState.value = it }
            return Outcome.Success(Unit)
        }

        override suspend fun submitPhoneNumber(phoneNumber: String): Outcome<Unit, AppError> = error("unused")
        override suspend fun submitAuthenticationCode(code: String): Outcome<Unit, AppError> = error("unused")
        override suspend fun submitPassword(password: String): Outcome<Unit, AppError> = error("unused")
        override suspend fun logOut(): Outcome<Unit, AppError> = error("unused")
    }

    @Test
    fun `given no screen has started telegram_when backing up_then starts it`() = runTest {
        val auth = FakeAuthRepository(AuthState.Initializing, AuthState.Authenticated("me"))
        assertEquals(Outcome.Success(Unit), TelegramSessionStarter(auth).ensureSignedIn())
        assertEquals(1, auth.startCount)

        assertEquals(Outcome.Success(Unit), TelegramSessionStarter(auth).ensureSignedIn())
        assertEquals(1, auth.startCount)
    }

    @Test
    fun `given signed out or stuck client_when backing up_then tells the two apart`() = runTest {
        val signedOut = FakeAuthRepository(AuthState.Initializing, AuthState.WaitingForPhoneNumber)
        val signedOutResult = TelegramSessionStarter(signedOut).ensureSignedIn()
        assertTrue((signedOutResult as Outcome.Failure).error is AppError.Unauthorized)

        val stuck = FakeAuthRepository(AuthState.Initializing, afterStart = null)
        val stuckResult = TelegramSessionStarter(stuck).ensureSignedIn()
        assertTrue(((stuckResult as Outcome.Failure).error as AppError.Network).isRetryable)
    }
}
