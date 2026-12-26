package com.example.photx.feature.viewer

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.example.photx.core.designsystem.PhotxPalette
import com.example.photx.core.designsystem.PhotxTheme
import com.example.photx.core.domain.gallery.GalleryMediaItem
import com.example.photx.core.model.MediaType
import com.example.photx.core.model.SyncState
import com.example.photx.core.ui.PhotxAlert
import com.example.photx.core.ui.PhotxBackdropState
import com.example.photx.core.ui.photxBackdropBlur
import java.io.File

private val TOOLBAR_HEIGHT = 56.dp
private val TOOLBAR_ICON_SIZE = 24.dp
private const val DISABLED_ALPHA = 0.4f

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
    onRestoreToDevice: () -> Unit,
    onOpenInfo: () -> Unit,
    backdrop: PhotxBackdropState?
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

    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (notice != null) {
            ActionNoticePill(notice = notice)
        } else if (showLoadFullRes) {
            LoadFullResPill(sizeBytes = item.sizeBytes, onClick = onLoadFullRes)
        }
        Spacer(modifier = Modifier.height(spacing.sm))

        ViewerToolbar(backdrop = backdrop) {
            ViewerToolbarAction(
                label = "Share",
                icon = Icons.Rounded.IosShare,
                enabled = canShare,
                onClick = { shareMediaItem(context, item, cloudOriginalState) },
                modifier = Modifier.weight(1f)
            )
            ViewerPrimarySyncButton(
                syncState = item.syncState,
                restoreState = restoreState,
                isVerifyingFreeUp = isVerifyingFreeUp,
                onBackupItem = onBackupItem,
                onRequestFreeUp = { showFreeUpConfirm = true },
                onRestoreToDevice = onRestoreToDevice,
                modifier = Modifier.weight(1f)
            )
            ViewerToolbarAction(
                label = "Info",
                icon = Icons.Rounded.Info,
                contentDescription = "Media info",
                onClick = onOpenInfo,
                modifier = Modifier.weight(1f)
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
private fun LoadFullResPill(sizeBytes: Long, onClick: () -> Unit) {
    val spacing = PhotxTheme.spacing
    val sizeSuffix = if (sizeBytes > 0L) " (${formatBytes(sizeBytes)})" else ""
    Surface(
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
        shape = CircleShape,
        color = PhotxTheme.glass.scrimContainer
    ) {
        Text(
            text = "Load Full Res$sizeSuffix",
            style = PhotxTheme.typography.labelMedium,
            color = PhotxTheme.glass.onScrim,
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
private fun ViewerToolbar(backdrop: PhotxBackdropState?, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .viewerBarBackground(backdrop)
            .navigationBarsPadding()
            .padding(horizontal = PhotxTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/** Icon with a small caption, spaced evenly along the viewer's bottom toolbar. */
@Composable
private fun ViewerToolbarAction(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = PhotxTheme.glass.onScrim,
    contentDescription: String? = null
) {
    Column(
        modifier = modifier
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = TOOLBAR_HEIGHT),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(TOOLBAR_ICON_SIZE)
        )
        Spacer(modifier = Modifier.height(PhotxTheme.spacing.xxs))
        Text(text = label, style = PhotxTheme.typography.labelSmall, color = tint, maxLines = 1)
    }
}

/** Frosted dark fill for the viewer's bars. Without a [backdrop], as over video, it is a flat dark tint. */
@Composable
internal fun Modifier.viewerBarBackground(backdrop: PhotxBackdropState?): Modifier = photxBackdropBlur(
    state = backdrop,
    shape = RectangleShape,
    tint = PhotxTheme.glass.scrimContainer,
    fallback = PhotxTheme.glass.scrimContainer
)

@Composable
private fun ViewerPrimarySyncButton(
    syncState: SyncState,
    restoreState: CloudRestoreUiState,
    isVerifyingFreeUp: Boolean,
    onBackupItem: () -> Unit,
    onRequestFreeUp: () -> Unit,
    onRestoreToDevice: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spec = resolvePrimaryButtonSpec(syncState, restoreState, isVerifyingFreeUp) ?: return

    ViewerToolbarAction(
        label = spec.label,
        icon = spec.icon,
        onClick = when (syncState) {
            SyncState.LOCAL_ONLY, SyncState.FAILED -> onBackupItem
            SyncState.SYNCED -> onRequestFreeUp
            SyncState.CLOUD_ONLY -> onRestoreToDevice
            SyncState.QUEUED, SyncState.UPLOADING -> ({})
        },
        modifier = modifier,
        enabled = spec.enabled,
        tint = if (spec.isError) PhotxPalette.DarkError else PhotxTheme.glass.onScrim
    )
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
    PhotxAlert(
        title = "Remove local copy?",
        message = "PhotX will verify $fileName in Telegram Saved Messages before removing the local copy. " +
            "You can restore it anytime.",
        confirmLabel = "Free Up",
        onConfirm = onConfirm,
        onDismiss = onDismiss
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
