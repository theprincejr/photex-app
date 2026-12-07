package com.example.photx.feature.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.example.photx.core.designsystem.PhotxTheme
import com.example.photx.core.domain.backup.BackupPreferences
import com.example.photx.core.domain.gallery.BackupExecutionState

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
    val spacing = PhotxTheme.spacing
    val visuals = resolveExecutionCardVisuals(executionState, queuedCount, colors)

    Surface(shape = RoundedCornerShape(PhotxTheme.radii.banner), color = visuals.container) {
        Column(modifier = Modifier.fillMaxWidth().padding(spacing.md)) {
            Text(text = visuals.title, style = PhotxTheme.typography.titleMedium, color = visuals.content)
            Spacer(modifier = Modifier.height(spacing.xs))
            Text(text = visuals.detail, style = PhotxTheme.typography.bodyMedium, color = visuals.content)
            ExecutionStatusActionsRow(
                executionState = executionState,
                failedCount = failedCount,
                onPauseBackup = onPauseBackup,
                onResumeBackup = onResumeBackup,
                onRetryFailedBackups = onRetryFailedBackups
            )
        }
    }
}

@Composable
private fun ExecutionStatusActionsRow(
    executionState: BackupExecutionState,
    failedCount: Int,
    onPauseBackup: () -> Unit,
    onResumeBackup: () -> Unit,
    onRetryFailedBackups: () -> Unit
) {
    val showPause = executionState is BackupExecutionState.Queued || executionState is BackupExecutionState.Running
    val showResume = executionState is BackupExecutionState.Paused
    val showRetry = failedCount > 0
    if (!showPause && !showResume && !showRetry) return

    val colors = PhotxTheme.colorScheme
    val syncColors = PhotxTheme.syncColors
    val spacing = PhotxTheme.spacing
    Spacer(modifier = Modifier.height(spacing.md))
    Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
        if (showPause || showResume) {
            Button(
                onClick = if (showPause) onPauseBackup else onResumeBackup,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = syncColors.ctaContainer,
                    contentColor = syncColors.onCtaContainer
                )
            ) {
                Text(
                    text = if (showPause) "Pause Backup" else "Resume Backup",
                    style = PhotxTheme.typography.labelLarge
                )
            }
        }
        if (showRetry) {
            Button(
                onClick = onRetryFailedBackups,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.errorContainer,
                    contentColor = colors.onErrorContainer
                )
            ) {
                Text(text = "Retry $failedCount Failed", style = PhotxTheme.typography.labelLarge)
            }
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
        container = colors.surfaceVariant,
        content = colors.onSurface
    )

    is BackupExecutionState.Running -> ExecutionCardVisuals(
        title = "Backup Running",
        detail = executionState.activeMediaId?.let {
            "Uploading 1 file sequentially (item $it)."
        } ?: "Uploading queued media sequentially (1 file at a time).",
        container = colors.surfaceVariant,
        content = colors.onSurface
    )

    is BackupExecutionState.Paused -> ExecutionCardVisuals(
        title = "Backup Paused",
        detail = if (queuedCount > 0) {
            "$queuedCount queued item(s) waiting to resume."
        } else {
            "Background uploads are paused."
        },
        container = colors.surfaceVariant,
        content = colors.onSurface
    )

    is BackupExecutionState.WaitingForReconciliation -> ExecutionCardVisuals(
        title = "Waiting for Reconciliation",
        detail = "${executionState.uncertainMediaIds.size} uncertain upload(s) must be verified in " +
            "Saved Messages before any new upload can run.",
        container = colors.surfaceVariant,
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
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
    Surface(shape = RoundedCornerShape(PhotxTheme.radii.banner), color = colors.surface) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.sm)
        ) {
            Text(text = "Backup settings", style = PhotxTheme.typography.titleMedium, color = colors.onSurface)
            BackupPreferenceSwitchRow(
                label = "Wi-Fi only (unmetered)",
                checked = preferences.wifiOnly,
                onCheckedChange = onSetWifiOnly
            )
            BackupPreferenceSwitchRow(
                label = "While charging only",
                checked = preferences.chargingOnly,
                onCheckedChange = onSetChargingOnly
            )
        }
    }
}

@Composable
private fun BackupPreferenceSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val colors = PhotxTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = PhotxTheme.typography.bodyMedium, color = colors.onSurface)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
