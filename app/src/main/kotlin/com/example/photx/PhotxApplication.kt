package com.example.photx

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.example.photx.core.common.DispatcherProvider
import com.example.photx.core.domain.backup.BackupScheduler
import com.example.photx.core.domain.recovery.RecoveryRepository
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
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
    lateinit var dispatcherProvider: DispatcherProvider

    override fun onCreate() {
        super.onCreate()
        CoroutineScope(SupervisorJob() + dispatcherProvider.io).launch {
            backupScheduler.startFolderScans()
            recoveryRepository.reconcilePendingRecoveryContinuations()
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()
}
