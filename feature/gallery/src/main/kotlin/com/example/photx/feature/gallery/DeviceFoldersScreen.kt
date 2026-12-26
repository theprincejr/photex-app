package com.example.photx.feature.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.photx.core.designsystem.PhotxTheme
import com.example.photx.core.domain.gallery.DeviceFolderSummary
import com.example.photx.core.model.MediaType
import com.example.photx.core.model.SyncState
import com.example.photx.core.ui.PhotxAlert
import com.example.photx.core.ui.PhotxBackAction
import com.example.photx.core.ui.PhotxBadgeDisplayMode
import com.example.photx.core.ui.PhotxEmptyState
import com.example.photx.core.ui.PhotxListDivider
import com.example.photx.core.ui.PhotxListRow
import com.example.photx.core.ui.PhotxListSection
import com.example.photx.core.ui.PhotxMediaTileUiModel
import com.example.photx.core.ui.PhotxPhotoThumbnailTile
import com.example.photx.core.ui.PhotxSwitch
import com.example.photx.core.ui.PhotxTitleScaffold
import com.example.photx.core.ui.groupedRowShape
import com.example.photx.core.ui.scrolledPx
import com.example.photx.core.ui.withMargins

private val FOLDER_THUMB_SIZE = 56.dp
private val FOLDER_THUMB_RADIUS = 8.dp
private val FOLDER_DIVIDER_INSET = 88.dp

/**
 * Route for choosing which Android device media folders PhotX backs up automatically.
 */
@Composable
public fun DeviceFoldersRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenFolder: (String) -> Unit = {},
    viewModel: GalleryViewModel = hiltViewModel()
) {
    val folders by viewModel.deviceFolders.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    DeviceFoldersScreen(
        folders = folders,
        feedbackMessage = uiState.backupFeedbackMessage,
        errorMessage = uiState.backupErrorMessage,
        onToggleFolder = viewModel::toggleFolderAutoBackup,
        onOpenFolder = onOpenFolder,
        onBack = onBack,
        modifier = modifier
    )
}

@Composable
public fun DeviceFoldersScreen(
    folders: List<DeviceFolderSummary>,
    feedbackMessage: String?,
    errorMessage: String?,
    onToggleFolder: (folderId: String, enabled: Boolean) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenFolder: (String) -> Unit = {}
) {
    val spacing = PhotxTheme.spacing
    val listState = rememberLazyListState()
    var pendingEnableFolder by remember { mutableStateOf<DeviceFolderSummary?>(null) }

    pendingEnableFolder?.let { folder ->
        EnableFolderBackupDialog(
            folder = folder,
            onConfirm = {
                onToggleFolder(folder.folderId, true)
                pendingEnableFolder = null
            },
            onDismiss = { pendingEnableFolder = null }
        )
    }

    PhotxTitleScaffold(
        title = "Device folders",
        scrolledPx = listState::scrolledPx,
        modifier = modifier,
        largeTitle = false,
        leading = { PhotxBackAction(onClick = onBack) }
    ) { barPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = barPadding.withMargins(horizontal = spacing.md, extraTop = spacing.sm)
        ) {
            item { DeviceFoldersBanner(enabledCount = folders.count { it.autoBackupEnabled }) }
            val statusMessage = errorMessage ?: feedbackMessage
            if (statusMessage != null) {
                item { FolderFeedbackBanner(message = statusMessage, isError = errorMessage != null) }
            }
            if (folders.isEmpty()) {
                item {
                    PhotxEmptyState(
                        title = "No device folders found",
                        message = "Grant media access and refresh Photos to discover folders on this device."
                    )
                }
            } else {
                itemsIndexed(folders, key = { _, folder -> folder.folderId }) { index, folder ->
                    DeviceFolderRow(
                        folder = folder,
                        shape = groupedRowShape(index, folders.lastIndex, PhotxTheme.radii.banner),
                        onOpenFolder = { onOpenFolder(folder.folderId) },
                        onCheckedChange = { checked ->
                            if (checked && folder.eligibleLocalCount > 0) {
                                pendingEnableFolder = folder
                            } else {
                                onToggleFolder(folder.folderId, checked)
                            }
                        }
                    )
                    if (index < folders.lastIndex) FolderDivider()
                }
            }
        }
    }
}

@Composable
private fun FolderDivider() {
    PhotxListDivider(
        modifier = Modifier.background(PhotxTheme.colorScheme.surface),
        startInset = FOLDER_DIVIDER_INSET
    )
}

@Composable
private fun DeviceFoldersBanner(enabledCount: Int) {
    val spacing = PhotxTheme.spacing
    PhotxListSection(
        modifier = Modifier.padding(bottom = spacing.lg),
        footer = "Turn on any folder to back up existing and newly added photos and videos " +
            "to Telegram Saved Messages."
    ) {
        PhotxListRow(
            title = if (enabledCount == 0) {
                "Automatic folder backup is off"
            } else {
                "$enabledCount folder(s) backing up automatically"
            }
        )
    }
}

@Composable
private fun FolderFeedbackBanner(message: String, isError: Boolean) {
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
    Surface(
        modifier = Modifier.padding(bottom = spacing.lg),
        shape = RoundedCornerShape(PhotxTheme.radii.banner),
        color = if (isError) colors.errorContainer else colors.surfaceVariant
    ) {
        Text(
            text = message,
            style = PhotxTheme.typography.bodyMedium,
            color = if (isError) colors.onErrorContainer else colors.onSurface,
            modifier = Modifier.fillMaxWidth().padding(spacing.md)
        )
    }
}

@Composable
private fun DeviceFolderRow(
    folder: DeviceFolderSummary,
    shape: Shape,
    onOpenFolder: () -> Unit,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
    Surface(
        modifier = Modifier.clickable(role = Role.Button, onClick = onOpenFolder),
        shape = shape,
        color = colors.surface
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.md, vertical = spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FolderCoverThumbnail(folder = folder, onClick = onOpenFolder)
            Spacer(modifier = Modifier.width(spacing.md))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = folder.displayName,
                    style = PhotxTheme.typography.titleMedium,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${folder.totalCount} item(s) • ${folder.backedUpCount} backed up",
                    style = PhotxTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                Text(
                    text = folderStatusLabel(folder),
                    style = PhotxTheme.typography.bodySmall,
                    color = if (folder.autoBackupEnabled) {
                        colors.primary
                    } else {
                        colors.onSurfaceVariant
                    }
                )
            }
            Spacer(modifier = Modifier.width(spacing.sm))
            PhotxSwitch(
                checked = folder.autoBackupEnabled,
                onCheckedChange = onCheckedChange,
                contentDescription = "Back up ${folder.displayName}"
            )
        }
    }
}

@Composable
private fun FolderCoverThumbnail(folder: DeviceFolderSummary, onClick: () -> Unit) {
    val colors = PhotxTheme.colorScheme
    val thumbPath = folder.coverThumbPath
    Box(
        modifier = Modifier
            .size(FOLDER_THUMB_SIZE)
            .clip(RoundedCornerShape(FOLDER_THUMB_RADIUS))
            .background(colors.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        if (!thumbPath.isNullOrBlank()) {
            PhotxPhotoThumbnailTile(
                item = PhotxMediaTileUiModel(
                    id = folder.folderId,
                    localThumbPath = thumbPath,
                    mediaType = MediaType.IMAGE,
                    syncState = SyncState.LOCAL_ONLY,
                    contentDescription = folder.displayName
                ),
                onClick = onClick,
                badgeDisplayMode = PhotxBadgeDisplayMode.SMART,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Folder,
                contentDescription = folder.displayName,
                tint = colors.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun EnableFolderBackupDialog(folder: DeviceFolderSummary, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    PhotxAlert(
        title = "Back up ${folder.displayName}?",
        message = "${folder.eligibleLocalCount} existing item(s) in this folder will be queued " +
            "for backup to Telegram Saved Messages, and new items will be backed up automatically.",
        confirmLabel = "Turn on",
        onConfirm = onConfirm,
        onDismiss = onDismiss
    )
}

private fun folderStatusLabel(folder: DeviceFolderSummary): String = when {
    folder.autoBackupEnabled && folder.queuedOrUploadingCount > 0 ->
        "Automatically backing up (${folder.queuedOrUploadingCount} queued)"

    folder.autoBackupEnabled -> "New items will be backed up automatically"

    folder.backedUpCount > 0 -> "Backup paused"

    else -> "Back up this folder"
}
