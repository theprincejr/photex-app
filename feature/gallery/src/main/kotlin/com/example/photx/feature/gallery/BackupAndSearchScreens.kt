package com.example.photx.feature.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.photx.core.designsystem.PhotxTheme
import com.example.photx.core.domain.gallery.GalleryMediaItem
import com.example.photx.core.model.SyncState
import com.example.photx.core.ui.PhotxEmptyState
import com.example.photx.core.ui.PhotxErrorState
import com.example.photx.core.ui.PhotxIconRowDividerInset
import com.example.photx.core.ui.PhotxLargeTitle
import com.example.photx.core.ui.PhotxListDivider
import com.example.photx.core.ui.PhotxListRow
import com.example.photx.core.ui.PhotxListSection
import com.example.photx.core.ui.PhotxPhotoThumbnailTile
import com.example.photx.core.ui.PhotxRowIcon
import com.example.photx.core.ui.PhotxSearchField
import com.example.photx.core.ui.PhotxTitleScaffold
import com.example.photx.core.ui.displayLabel
import com.example.photx.core.ui.icon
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
            verticalArrangement = Arrangement.spacedBy(spacing.lg)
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
    val syncColors = PhotxTheme.syncColors
    PhotxListSection {
        PhotxListRow(
            title = accountLabel?.let { "Connected as $it" } ?: "Telegram Not Connected",
            subtitle = "Total local & indexed media: $totalCount",
            icon = PhotxRowIcon(Icons.Rounded.AccountCircle, syncColors.ctaContainer, syncColors.onCtaContainer)
        )
        PhotxListDivider(startInset = PhotxIconRowDividerInset)
        PhotxListRow(
            title = if (accountLabel == null) "Sign In to Telegram" else "Sync Cloud Catalogue",
            titleColor = PhotxTheme.colorScheme.primary,
            onClick = if (accountLabel == null) onOpenAuth else onDiscoverCloudMedia
        )
    }
}

@Composable
private fun DeviceFoldersEntryCard(enabledFolderCount: Int, totalFolderCount: Int, onOpenDeviceFolders: () -> Unit) {
    val syncColors = PhotxTheme.syncColors
    PhotxListSection {
        PhotxListRow(
            title = "Device folders",
            subtitle = when {
                totalFolderCount == 0 -> "Choose device folders to back up automatically."
                enabledFolderCount == 0 -> "$totalFolderCount folder(s) discovered • Auto-backup off"
                else -> "$enabledFolderCount of $totalFolderCount folder(s) backing up automatically"
            },
            icon = PhotxRowIcon(Icons.Rounded.Folder, syncColors.ctaContainer, syncColors.onCtaContainer),
            showChevron = true,
            onClick = onOpenDeviceFolders
        )
    }
}

@Composable
private fun BackupCountsCard(summary: BackupSummaryUiState) {
    val counts = listOf(
        SyncState.LOCAL_ONLY to summary.localOnlyCount,
        SyncState.QUEUED to summary.queuedCount,
        SyncState.UPLOADING to summary.uploadingCount,
        SyncState.SYNCED to summary.syncedCount,
        SyncState.CLOUD_ONLY to summary.cloudOnlyCount,
        SyncState.FAILED to summary.failedCount
    )
    PhotxListSection(header = "Library") {
        counts.forEach { (state, count) ->
            val colorPair = PhotxTheme.syncColors.forState(state)
            PhotxListRow(
                title = state.displayLabel(),
                value = count.toString(),
                icon = PhotxRowIcon(state.icon(), colorPair.container, colorPair.onContainer)
            )
            PhotxListDivider(startInset = PhotxIconRowDividerInset)
        }
        PhotxListRow(
            title = "Pending Reconciliation",
            value = summary.waitingForReconciliationCount.toString(),
            icon = PhotxRowIcon(
                symbol = Icons.Rounded.Sync,
                container = PhotxTheme.colorScheme.surfaceContainerHigh,
                tint = PhotxTheme.colorScheme.onSurface
            )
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
