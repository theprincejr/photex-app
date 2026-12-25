package com.example.photx.feature.gallery

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.example.photx.core.designsystem.PhotxTheme
import com.example.photx.core.domain.backup.BackupPreferences
import com.example.photx.core.domain.gallery.BackupExecutionState
import com.example.photx.core.ui.PhotxListDivider
import com.example.photx.core.ui.PhotxListRow
import com.example.photx.core.ui.PhotxListSection
import com.example.photx.core.ui.PhotxSwitch

internal fun LazyListScope.backupControlItems(
    uiState: GalleryUiState,
    onPauseBackup: () -> Unit,
    onResumeBackup: () -> Unit,
    onRetryFailedBackups: () -> Unit,
    onSetWifiOnly: (Boolean) -> Unit,
    onSetChargingOnly: (Boolean) -> Unit,
    onFreeUpSpace: () -> Unit
) {
    val summary = uiState.backupSummary
    if (summary.totalCount > 0) {
        item {
            BackupExecutionStatusCard(
                executionState = uiState.backupExecutionState,
                queuedCount = summary.queuedCount,
                failedCount = summary.failedCount,
                onPauseBackup = onPauseBackup,
                onResumeBackup = onResumeBackup,
                onRetryFailedBackups = onRetryFailedBackups
            )
        }
        item {
            FreeUpSpaceCard(
                summary = uiState.freeUpSummary,
                isPreparing = uiState.isPreparingFreeUp,
                progress = uiState.freeUpProgress,
                onConfirmFreeUp = onFreeUpSpace
            )
        }
    }
    item {
        BackupSettingsCard(
            preferences = uiState.backupPreferences,
            onSetWifiOnly = onSetWifiOnly,
            onSetChargingOnly = onSetChargingOnly
        )
    }
}

@Composable
internal fun BackupExecutionStatusCard(
    executionState: BackupExecutionState,
    queuedCount: Int,
    failedCount: Int,
    onPauseBackup: () -> Unit,
    onResumeBackup: () -> Unit,
    onRetryFailedBackups: () -> Unit
) {
    val colors = PhotxTheme.colorScheme
    val visuals = resolveExecutionCardVisuals(executionState, queuedCount, colors)
    val showPause = executionState is BackupExecutionState.Queued || executionState is BackupExecutionState.Running
    val showResume = executionState is BackupExecutionState.Paused

    PhotxListSection(header = "Status", containerColor = visuals.container) {
        PhotxListRow(
            title = visuals.title,
            subtitle = visuals.detail,
            titleColor = visuals.content,
            subtitleColor = visuals.content
        )
        if (showPause || showResume) {
            PhotxListDivider()
            PhotxListRow(
                title = if (showPause) "Pause Backup" else "Resume Backup",
                titleColor = colors.primary,
                onClick = if (showPause) onPauseBackup else onResumeBackup
            )
        }
        if (failedCount > 0) {
            PhotxListDivider()
            PhotxListRow(
                title = "Retry $failedCount Failed",
                titleColor = if (executionState is BackupExecutionState.Failed) visuals.content else colors.error,
                onClick = onRetryFailedBackups
            )
        }
    }
}

private fun resolveExecutionCardVisuals(
    executionState: BackupExecutionState,
    queuedCount: Int,
    colors: ColorScheme
): ExecutionCardVisuals = when (executionState) {
    is BackupExecutionState.Idle -> ExecutionCardVisuals(
        title = "Engine Idle",
        detail = "No active background upload scheduled.",
        container = colors.surface,
        content = colors.onSurface
    )

    is BackupExecutionState.Queued -> ExecutionCardVisuals(
        title = "Backup Queued",
        detail = "Waiting for network constraints to start sequential upload.",
        container = colors.surface,
        content = colors.onSurface
    )

    is BackupExecutionState.Running -> ExecutionCardVisuals(
        title = "Backup Running",
        detail = executionState.activeMediaId?.let {
            "Uploading 1 file sequentially (item $it)."
        } ?: "Uploading queued media sequentially (1 file at a time).",
        container = colors.surface,
        content = colors.onSurface
    )

    is BackupExecutionState.Paused -> ExecutionCardVisuals(
        title = "Backup Paused",
        detail = if (queuedCount > 0) {
            "$queuedCount queued item(s) waiting to resume."
        } else {
            "Background uploads are paused."
        },
        container = colors.surface,
        content = colors.onSurface
    )

    is BackupExecutionState.WaitingForReconciliation -> ExecutionCardVisuals(
        title = "Waiting for Reconciliation",
        detail = "${executionState.uncertainMediaIds.size} uncertain upload(s) must be verified in " +
            "Saved Messages before any new upload can run.",
        container = colors.surface,
        content = colors.primary
    )

    is BackupExecutionState.Failed -> ExecutionCardVisuals(
        title = "Backup Attention Needed",
        detail = executionState.reason ?: "One or more uploads failed before completion.",
        container = colors.errorContainer,
        content = colors.onErrorContainer
    )

    is BackupExecutionState.Completed -> ExecutionCardVisuals(
        title = "Backup Completed",
        detail = "All queued uploads finished.",
        container = colors.surface,
        content = colors.onSurface
    )
}

private data class ExecutionCardVisuals(val title: String, val detail: String, val container: Color, val content: Color)

@Composable
internal fun BackupSettingsCard(
    preferences: BackupPreferences,
    onSetWifiOnly: (Boolean) -> Unit,
    onSetChargingOnly: (Boolean) -> Unit
) {
    PhotxListSection(header = "Backup settings") {
        BackupPreferenceSwitchRow(
            label = "Wi-Fi only (unmetered)",
            checked = preferences.wifiOnly,
            onCheckedChange = onSetWifiOnly
        )
        PhotxListDivider()
        BackupPreferenceSwitchRow(
            label = "While charging only",
            checked = preferences.chargingOnly,
            onCheckedChange = onSetChargingOnly
        )
    }
}

@Composable
private fun BackupPreferenceSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    PhotxListRow(
        title = label,
        trailing = { PhotxSwitch(checked = checked, onCheckedChange = onCheckedChange, contentDescription = label) }
    )
}
