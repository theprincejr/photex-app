package com.example.photx.feature.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.photx.core.designsystem.PhotxTheme
import com.example.photx.core.domain.gallery.GalleryMediaItem
import com.example.photx.core.model.SyncState
import com.example.photx.core.ui.PhotxBadgeDisplayMode
import com.example.photx.core.ui.PhotxEmptyState
import com.example.photx.core.ui.PhotxErrorState
import com.example.photx.core.ui.PhotxLargeTitle
import com.example.photx.core.ui.PhotxPhotoThumbnailTile
import com.example.photx.core.ui.PhotxPillButton
import com.example.photx.core.ui.PhotxSearchField
import com.example.photx.core.ui.PhotxSyncStatusBadge
import com.example.photx.core.ui.PhotxTitleScaffold
import com.example.photx.core.ui.scrolledPx
import com.example.photx.core.ui.withMargins

private const val SEARCH_COLUMN_COUNT = 4
private const val BACKUP_TITLE = "Backup"
private const val SEARCH_TITLE = "Search"

/**
 * Backup summary screen reflecting live Room synchronization counts and Telegram account state.
 */
@Composable
public fun BackupRoute(
    onOpenAuth: () -> Unit,
    onRetryScan: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenDeviceFolders: () -> Unit = {},
    viewModel: GalleryViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val folders by viewModel.deviceFolders.collectAsStateWithLifecycle()
    VerifiedDeleteRequestEffect(
        pendingDeleteUris = uiState.pendingDeleteUris,
        onResult = viewModel::onLocalDeletionResult
    )
    BackupScreen(
        uiState = uiState,
        enabledFolderCount = folders.count { it.autoBackupEnabled },
        totalFolderCount = folders.size,
        onOpenAuth = onOpenAuth,
        onRetryScan = onRetryScan,
        onDiscoverCloudMedia = viewModel::discoverCloudMedia,
        onOpenDeviceFolders = onOpenDeviceFolders,
        onPauseBackup = viewModel::pauseBackup,
        onResumeBackup = viewModel::resumeBackup,
        onRetryFailedBackups = viewModel::retryFailedBackups,
        onSetWifiOnly = viewModel::setWifiOnly,
        onSetChargingOnly = viewModel::setChargingOnly,
        onFreeUpSpace = viewModel::requestFreeUpAllSpace,
        modifier = modifier
    )
}

@Composable
public fun BackupScreen(
    uiState: GalleryUiState,
    onOpenAuth: () -> Unit,
    onRetryScan: () -> Unit,
    modifier: Modifier = Modifier,
    enabledFolderCount: Int = 0,
    totalFolderCount: Int = 0,
    onDiscoverCloudMedia: () -> Unit = {},
    onOpenDeviceFolders: () -> Unit = {},
    onPauseBackup: () -> Unit = {},
    onResumeBackup: () -> Unit = {},
    onRetryFailedBackups: () -> Unit = {},
    onSetWifiOnly: (Boolean) -> Unit = {},
    onSetChargingOnly: (Boolean) -> Unit = {},
    onFreeUpSpace: () -> Unit = {}
) {
    val spacing = PhotxTheme.spacing
    val summary = uiState.backupSummary
    val listState = rememberLazyListState()

    PhotxTitleScaffold(title = BACKUP_TITLE, scrolledPx = listState::scrolledPx, modifier = modifier) { barPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = barPadding.withMargins(horizontal = spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.md)
        ) {
            item(key = "large_title") { PhotxLargeTitle(title = BACKUP_TITLE, startPadding = 0.dp) }
            item {
                BackupAccountCard(
                    accountLabel = uiState.accountLabel,
                    totalCount = summary.totalCount,
                    onOpenAuth = onOpenAuth,
                    onDiscoverCloudMedia = onDiscoverCloudMedia
                )
            }
            (uiState.refreshErrorMessage ?: uiState.backupErrorMessage)?.let { err ->
                item { PhotxErrorState(title = "Sync status warning", message = err, onRetry = onRetryScan) }
            }
            uiState.backupFeedbackMessage?.let { feedback -> item { BackupFeedbackBanner(feedback = feedback) } }
            if (summary.totalCount == 0) {
                item {
                    PhotxEmptyState(
                        title = "No indexed media",
                        message = "Index local photos first, then select items in Photos to queue a backup."
                    )
                }
            } else {
                item { BackupCountsCard(summary = summary) }
            }
            item {
                DeviceFoldersEntryCard(enabledFolderCount, totalFolderCount, onOpenDeviceFolders)
            }
            backupControlItems(
                uiState = uiState,
                onPauseBackup = onPauseBackup,
                onResumeBackup = onResumeBackup,
                onRetryFailedBackups = onRetryFailedBackups,
                onSetWifiOnly = onSetWifiOnly,
                onSetChargingOnly = onSetChargingOnly,
                onFreeUpSpace = onFreeUpSpace
            )
            if (summary.totalCount > 0 && !summary.hasAnyBackupActivity) {
                item {
                    PhotxEmptyState(
                        title = "No backups queued yet",
                        message = "Open Photos, tap Select, choose local media, and tap Back Up to start."
                    )
                }
            }
        }
    }
}

@Composable
private fun BackupFeedbackBanner(feedback: String) {
    val colors = PhotxTheme.colorScheme
    Surface(shape = RoundedCornerShape(PhotxTheme.radii.banner), color = colors.surfaceVariant) {
        Text(
            text = feedback,
            style = PhotxTheme.typography.bodyMedium,
            color = colors.onSurface,
            modifier = Modifier.fillMaxWidth().padding(PhotxTheme.spacing.md)
        )
    }
}

@Composable
private fun BackupAccountCard(
    accountLabel: String?,
    totalCount: Int,
    onOpenAuth: () -> Unit,
    onDiscoverCloudMedia: () -> Unit
) {
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
    Surface(shape = RoundedCornerShape(PhotxTheme.radii.banner), color = colors.surface) {
        Column(modifier = Modifier.fillMaxWidth().padding(spacing.md)) {
            Text(
                text = accountLabel?.let { "Connected as $it" } ?: "Telegram Not Connected",
                style = PhotxTheme.typography.titleMedium,
                color = colors.onSurface
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            Text(
                text = "Total local & indexed media: $totalCount",
                style = PhotxTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(spacing.md))
            PhotxPillButton(
                text = if (accountLabel == null) "Sign In to Telegram" else "Sync Cloud Catalogue",
                onClick = if (accountLabel == null) onOpenAuth else onDiscoverCloudMedia
            )
        }
    }
}

@Composable
private fun DeviceFoldersEntryCard(enabledFolderCount: Int, totalFolderCount: Int, onOpenDeviceFolders: () -> Unit) {
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
    Surface(shape = RoundedCornerShape(PhotxTheme.radii.banner), color = colors.surface) {
        Column(modifier = Modifier.fillMaxWidth().padding(spacing.md)) {
            Text(
                text = "Device folders",
                style = PhotxTheme.typography.titleMedium,
                color = colors.onSurface
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            Text(
                text = when {
                    totalFolderCount == 0 -> "Choose device folders to back up automatically."
                    enabledFolderCount == 0 -> "$totalFolderCount folder(s) discovered • Auto-backup off"
                    else -> "$enabledFolderCount of $totalFolderCount folder(s) backing up automatically"
                },
                style = PhotxTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(spacing.md))
            PhotxPillButton(
                text = "Back up device folders",
                onClick = onOpenDeviceFolders
            )
        }
    }
}

@Composable
private fun BackupCountsCard(summary: BackupSummaryUiState) {
    val spacing = PhotxTheme.spacing
    val colors = PhotxTheme.colorScheme
    Surface(shape = RoundedCornerShape(PhotxTheme.radii.banner), color = colors.surface) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            SyncCountRow(state = SyncState.LOCAL_ONLY, count = summary.localOnlyCount)
            SyncCountRow(state = SyncState.QUEUED, count = summary.queuedCount)
            SyncCountRow(state = SyncState.UPLOADING, count = summary.uploadingCount)
            SyncCountRow(state = SyncState.SYNCED, count = summary.syncedCount)
            SyncCountRow(state = SyncState.CLOUD_ONLY, count = summary.cloudOnlyCount)
            SyncCountRow(state = SyncState.FAILED, count = summary.failedCount)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = "Pending Reconciliation",
                    style = PhotxTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                Text(
                    text = summary.waitingForReconciliationCount.toString(),
                    style = PhotxTheme.typography.titleMedium,
                    color = colors.onSurface
                )
            }
        }
    }
}

@Composable
private fun SyncCountRow(state: SyncState, count: Int) {
    val colors = PhotxTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        PhotxSyncStatusBadge(
            syncState = state,
            displayMode = PhotxBadgeDisplayMode.ALL,
            showLabel = true
        )
        Text(
            text = count.toString(),
            style = PhotxTheme.typography.titleMedium,
            color = colors.onSurface
        )
    }
}

/**
 * Search screen filtering Room-indexed local media by filename, MIME type, or sync state.
 */
@Composable
public fun SearchRoute(
    onOpenMedia: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: GalleryViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val results by viewModel.searchResults.collectAsStateWithLifecycle()

    SearchScreen(
        query = uiState.searchQuery,
        results = results,
        onQueryChange = viewModel::updateSearchQuery,
        onOpenMedia = onOpenMedia,
        modifier = modifier
    )
}

@Composable
public fun SearchScreen(
    query: String,
    results: List<GalleryMediaItem>,
    onQueryChange: (String) -> Unit,
    onOpenMedia: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = PhotxTheme.spacing
    val gridState = rememberLazyGridState()

    PhotxTitleScaffold(title = SEARCH_TITLE, scrolledPx = gridState::scrolledPx, modifier = modifier) { barPadding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(SEARCH_COLUMN_COUNT),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
            contentPadding = barPadding
        ) {
            item(key = "large_title", span = { GridItemSpan(maxLineSpan) }) { PhotxLargeTitle(title = SEARCH_TITLE) }
            item(key = "search_field", span = { GridItemSpan(maxLineSpan) }) {
                PhotxSearchField(
                    query = query,
                    onQueryChange = onQueryChange,
                    placeholder = "Search filename, video, cloud_only…",
                    modifier = Modifier.padding(start = spacing.md, end = spacing.md, bottom = spacing.md)
                )
            }
            if (results.isEmpty() || query.isBlank()) {
                item(key = "search_message", span = { GridItemSpan(maxLineSpan) }) { SearchMessage(query = query) }
            } else {
                items(results, key = { it.id }) { item ->
                    PhotxPhotoThumbnailTile(item = item.toTileUiModel(), onClick = { onOpenMedia(item.id) })
                }
            }
        }
    }
}

@Composable
private fun SearchMessage(query: String) {
    if (query.isBlank()) {
        PhotxEmptyState(
            title = "Search your library",
            message = "Filter local photos and videos by filename, type, or sync status.",
            icon = Icons.Rounded.Search
        )
    } else {
        PhotxEmptyState(
            title = "No matching items",
            message = "No indexed media matched \"$query\".",
            icon = Icons.Rounded.Search
        )
    }
}
