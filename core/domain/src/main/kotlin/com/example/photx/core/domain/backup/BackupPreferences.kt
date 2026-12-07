package com.example.photx.core.domain.backup

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * User-configurable background backup constraints and pause state.
 */
public data class BackupPreferences(
    public val wifiOnly: Boolean = false,
    public val chargingOnly: Boolean = false,
    public val isPaused: Boolean = false
)

/**
 * Persists and observes [BackupPreferences].
 */
public interface BackupPreferencesRepository {
    public fun observePreferences(): Flow<BackupPreferences> = flowOf(BackupPreferences())

    public suspend fun getPreferences(): BackupPreferences = BackupPreferences()

    public suspend fun setWifiOnly(enabled: Boolean)

    public suspend fun setChargingOnly(enabled: Boolean)

    public suspend fun setPaused(paused: Boolean)
}
