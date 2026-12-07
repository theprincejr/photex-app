package com.example.photx.core.data.backup

import android.content.Context
import android.content.SharedPreferences
import com.example.photx.core.domain.backup.BackupPreferences
import com.example.photx.core.domain.backup.BackupPreferencesRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * [BackupPreferencesRepository] backed by [SharedPreferences] with reactive [StateFlow] emission.
 */
internal class SharedPreferencesBackupPreferencesRepository(private val preferences: SharedPreferences) :
    BackupPreferencesRepository {
    constructor(context: Context) : this(
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    private val state = MutableStateFlow(readSnapshot())

    override fun observePreferences(): Flow<BackupPreferences> = state.asStateFlow()

    override suspend fun getPreferences(): BackupPreferences = state.value

    override suspend fun setWifiOnly(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_WIFI_ONLY, enabled).apply()
        state.update { it.copy(wifiOnly = enabled) }
    }

    override suspend fun setChargingOnly(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_CHARGING_ONLY, enabled).apply()
        state.update { it.copy(chargingOnly = enabled) }
    }

    override suspend fun setPaused(paused: Boolean) {
        preferences.edit().putBoolean(KEY_IS_PAUSED, paused).apply()
        state.update { it.copy(isPaused = paused) }
    }

    private fun readSnapshot(): BackupPreferences = BackupPreferences(
        wifiOnly = preferences.getBoolean(KEY_WIFI_ONLY, false),
        chargingOnly = preferences.getBoolean(KEY_CHARGING_ONLY, false),
        isPaused = preferences.getBoolean(KEY_IS_PAUSED, false)
    )

    internal companion object {
        const val PREFS_NAME: String = "photx_backup_preferences"
        const val KEY_WIFI_ONLY: String = "wifi_only"
        const val KEY_CHARGING_ONLY: String = "charging_only"
        const val KEY_IS_PAUSED: String = "is_paused"
    }
}
