package com.example.photx

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.example.photx.core.common.DispatcherProvider
import com.example.photx.core.domain.auth.AuthRepository
import com.example.photx.core.domain.auth.AuthState
import com.example.photx.core.domain.backup.BackupScheduler
import com.example.photx.core.domain.recovery.RecoveryRepository
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Root Android [Application] entry point for PhotX, initialized by Hilt and configuring
 * WorkManager to construct `@HiltWorker` instances via [HiltWorkerFactory].
 */
@HiltAndroidApp
class PhotxApplication :
    Application(),
    Configuration.Provider {
    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var recoveryRepository: RecoveryRepository

    @Inject
    lateinit var backupScheduler: BackupScheduler

    @Inject
    lateinit var authRepository: AuthRepository

    @Inject
    lateinit var dispatcherProvider: DispatcherProvider

    override fun onCreate() {
        super.onCreate()
        val scope = CoroutineScope(SupervisorJob() + dispatcherProvider.io)
        scope.launch {
            backupScheduler.startFolderScans()
            recoveryRepository.reconcilePendingRecoveryContinuations()
        }
        scope.launch {
            // Whatever was waiting for Telegram, or failed without it, gets another go once it is back.
            authRepository.authState
                .map { it is AuthState.Authenticated }
                .distinctUntilChanged()
                .filter { isSignedIn -> isSignedIn }
                .collect { backupScheduler.retryFailedBackups() }
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()
}
