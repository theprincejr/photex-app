package com.example.photx.feature.viewer

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.example.photx.core.designsystem.PhotxTheme
import com.example.photx.core.domain.gallery.GalleryMediaItem
import com.example.photx.core.model.MediaType
import com.example.photx.core.model.SyncState
import java.io.File

@Composable
internal fun ViewerBottomActionBar(
    item: GalleryMediaItem,
    cloudOriginalState: CloudOriginalUiState,
    restoreState: CloudRestoreUiState,
    isVerifyingFreeUp: Boolean,
    feedbackMessage: String?,
    errorMessage: String?,
    onBackupItem: () -> Unit,
    onFreeUpItem: () -> Unit,
    onLoadFullRes: () -> Unit,
    onRestoreToDevice: () -> Unit
) {
    val context = LocalContext.current
    val spacing = PhotxTheme.spacing
    var showFreeUpConfirm by remember(item.id) { mutableStateOf(false) }

    val notice = resolveActionNotice(
        cloudOriginalState = cloudOriginalState,
        restoreState = restoreState,
        isVerifyingFreeUp = isVerifyingFreeUp,
        feedbackMessage = feedbackMessage,
        errorMessage = errorMessage
    )
    val canShare = item.localUri != null || cloudOriginalState is CloudOriginalUiState.Ready
    val showLoadFullRes = item.syncState == SyncState.CLOUD_ONLY &&
        item.mediaType == MediaType.IMAGE &&
        cloudOriginalState is CloudOriginalUiState.Idle &&
        restoreState !is CloudRestoreUiState.Restoring

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(spacing.md),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (notice != null) {
            ActionNoticePill(notice = notice)
            Spacer(modifier = Modifier.height(spacing.sm))
        } else if (showLoadFullRes) {
            LoadFullResPill(sizeBytes = item.sizeBytes, onClick = onLoadFullRes)
            Spacer(modifier = Modifier.height(spacing.sm))
        }

        Surface(shape = CircleShape, color = PhotxTheme.glass.scrimContainer) {
            ViewerBottomActionRow(
                item = item,
                restoreState = restoreState,
                isVerifyingFreeUp = isVerifyingFreeUp,
                canShare = canShare,
                onShare = { shareMediaItem(context, item, cloudOriginalState) },
                onBackupItem = onBackupItem,
                onRequestFreeUp = { showFreeUpConfirm = true },
                onRestoreToDevice = onRestoreToDevice
            )
        }
    }

    if (showFreeUpConfirm) {
        ViewerFreeUpConfirmDialog(
            fileName = item.fileName,
            onDismiss = { showFreeUpConfirm = false },
            onConfirm = {
                showFreeUpConfirm = false
                onFreeUpItem()
            }
        )
    }
}

@Composable
private fun ViewerBottomActionRow(
    item: GalleryMediaItem,
    restoreState: CloudRestoreUiState,
    isVerifyingFreeUp: Boolean,
    canShare: Boolean,
    onShare: () -> Unit,
    onBackupItem: () -> Unit,
    onRequestFreeUp: () -> Unit,
    onRestoreToDevice: () -> Unit
) {
    val spacing = PhotxTheme.spacing
    Row(
        modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ViewerShareButton(enabled = canShare, onClick = onShare)
        ViewerPrimarySyncButton(
            syncState = item.syncState,
            restoreState = restoreState,
            isVerifyingFreeUp = isVerifyingFreeUp,
            onBackupItem = onBackupItem,
            onRequestFreeUp = onRequestFreeUp,
            onRestoreToDevice = onRestoreToDevice
        )
    }
}

@Composable
private fun LoadFullResPill(sizeBytes: Long, onClick: () -> Unit) {
    val spacing = PhotxTheme.spacing
    val sizeSuffix = if (sizeBytes > 0L) " (${formatBytes(sizeBytes)})" else ""
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = PhotxTheme.glass.scrimContainer
    ) {
        Text(
            text = "Load Full Res$sizeSuffix",
            style = PhotxTheme.typography.labelMedium,
            color = PhotxTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.xs)
        )
    }
}

@Composable
private fun ActionNoticePill(notice: String) {
    val spacing = PhotxTheme.spacing
    Surface(shape = CircleShape, color = PhotxTheme.glass.scrimContainer) {
        Text(
            text = notice,
            style = PhotxTheme.typography.labelMedium,
            color = PhotxTheme.glass.onScrim,
            modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.xs)
        )
    }
}

@Composable
private fun ViewerShareButton(enabled: Boolean, onClick: () -> Unit) {
    val spacing = PhotxTheme.spacing
    val tint = if (enabled) PhotxTheme.glass.onScrim else PhotxTheme.glass.onScrim.copy(alpha = 0.4f)
    TextButton(onClick = onClick, enabled = enabled) {
        Icon(imageVector = Icons.Rounded.Share, contentDescription = "Share", tint = tint)
        Spacer(modifier = Modifier.padding(horizontal = spacing.xxs))
        Text(text = "Share", style = PhotxTheme.typography.labelLarge, color = tint)
    }
}

@Composable
private fun ViewerPrimarySyncButton(
    syncState: SyncState,
    restoreState: CloudRestoreUiState,
    isVerifyingFreeUp: Boolean,
    onBackupItem: () -> Unit,
    onRequestFreeUp: () -> Unit,
    onRestoreToDevice: () -> Unit
) {
    val syncColors = PhotxTheme.syncColors
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
    val spec = resolvePrimaryButtonSpec(syncState, restoreState, isVerifyingFreeUp) ?: return

    Button(
        onClick = when (syncState) {
            SyncState.LOCAL_ONLY, SyncState.FAILED -> onBackupItem
            SyncState.SYNCED -> onRequestFreeUp
            SyncState.CLOUD_ONLY -> onRestoreToDevice
            SyncState.QUEUED, SyncState.UPLOADING -> ({})
        },
        enabled = spec.enabled,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (spec.isError) colors.errorContainer else syncColors.ctaContainer,
            contentColor = if (spec.isError) colors.onErrorContainer else syncColors.onCtaContainer
        )
    ) {
        Icon(imageVector = spec.icon, contentDescription = null)
        Spacer(modifier = Modifier.padding(horizontal = spacing.xxs))
        Text(text = spec.label, style = PhotxTheme.typography.labelLarge)
    }
}

private data class PrimaryButtonSpec(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean,
    val isError: Boolean = false
)

private fun resolvePrimaryButtonSpec(
    syncState: SyncState,
    restoreState: CloudRestoreUiState,
    isVerifyingFreeUp: Boolean
): PrimaryButtonSpec? = when (syncState) {
    SyncState.LOCAL_ONLY -> PrimaryButtonSpec("Back Up", Icons.Rounded.CloudUpload, enabled = true)

    SyncState.FAILED -> PrimaryButtonSpec("Retry Back Up", Icons.Rounded.Refresh, enabled = true, isError = true)

    SyncState.QUEUED -> PrimaryButtonSpec("Queued", Icons.Rounded.CloudUpload, enabled = false)

    SyncState.UPLOADING -> PrimaryButtonSpec("Uploading…", Icons.Rounded.CloudUpload, enabled = false)

    SyncState.SYNCED -> PrimaryButtonSpec(
        label = if (isVerifyingFreeUp) "Verifying…" else "Free Up",
        icon = Icons.Rounded.CloudDone,
        enabled = !isVerifyingFreeUp
    )

    SyncState.CLOUD_ONLY -> if (restoreState is CloudRestoreUiState.Completed) {
        null
    } else {
        PrimaryButtonSpec(
            label = if (restoreState is CloudRestoreUiState.Restoring) "Restoring…" else "Restore",
            icon = Icons.Rounded.CloudDownload,
            enabled = restoreState !is CloudRestoreUiState.Restoring
        )
    }
}

private fun resolveActionNotice(
    cloudOriginalState: CloudOriginalUiState,
    restoreState: CloudRestoreUiState,
    isVerifyingFreeUp: Boolean,
    feedbackMessage: String?,
    errorMessage: String?
): String? = when {
    errorMessage != null -> errorMessage
    feedbackMessage != null -> feedbackMessage
    isVerifyingFreeUp -> "Verifying backup in Telegram Saved Messages…"
    else -> buildRestoreNotice(cloudOriginalState, restoreState)
}

@Composable
private fun ViewerFreeUpConfirmDialog(fileName: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remove local copy?") },
        text = {
            Text(
                "PhotX will verify $fileName in Telegram Saved Messages before removing the local copy. " +
                    "You can restore it anytime."
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("Free Up") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

private fun shareMediaItem(context: Context, item: GalleryMediaItem, cloudOriginalState: CloudOriginalUiState) {
    val shareUri: Uri? = when {
        item.localUri != null -> Uri.parse(item.localUri)

        cloudOriginalState is CloudOriginalUiState.Ready -> runCatching {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                File(cloudOriginalState.cachedFilePath)
            )
        }.getOrNull()

        else -> null
    }
    if (shareUri == null) return
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = item.mimeType
        putExtra(Intent.EXTRA_STREAM, shareUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(sendIntent, "Share ${item.fileName}"))
}
