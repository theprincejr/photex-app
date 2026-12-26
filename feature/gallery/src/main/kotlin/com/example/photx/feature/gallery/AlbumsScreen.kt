package com.example.photx.feature.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.photx.core.designsystem.PhotxTheme
import com.example.photx.core.domain.gallery.DeviceFolderSummary
import com.example.photx.core.domain.gallery.GalleryMediaItem
import com.example.photx.core.ui.PHOTO_GRID_DEFAULT_COLUMNS
import com.example.photx.core.ui.PhotxAlbumCard
import com.example.photx.core.ui.PhotxAlbumCardUiModel
import com.example.photx.core.ui.PhotxBackAction
import com.example.photx.core.ui.PhotxEmptyState
import com.example.photx.core.ui.PhotxLargeTitle
import com.example.photx.core.ui.PhotxPhotoThumbnailTile
import com.example.photx.core.ui.PhotxSwitch
import com.example.photx.core.ui.PhotxTitleScaffold
import com.example.photx.core.ui.photxPinchColumns
import com.example.photx.core.ui.scrolledPx
import com.example.photx.core.ui.withMargins

private const val ALBUMS_COLUMN_COUNT = 2
private const val ALBUMS_TITLE = "Albums"

/**
 * Hilt-connected two-column Albums screen backed by live Room-indexed media.
 */
@Composable
public fun AlbumsRoute(
    onOpenAlbum: (GalleryAlbumId) -> Unit,
    modifier: Modifier = Modifier,
    onOpenFolder: (String) -> Unit = {},
    viewModel: GalleryViewModel = hiltViewModel()
) {
    val albumList by viewModel.albums.collectAsStateWithLifecycle()
    val deviceFolders by viewModel.deviceFolders.collectAsStateWithLifecycle()
    AlbumsScreen(
        albums = albumList,
        onOpenAlbum = onOpenAlbum,
        deviceFolders = deviceFolders,
        onOpenFolder = onOpenFolder,
        modifier = modifier
    )
}

@Composable
public fun AlbumsScreen(
    albums: List<Pair<GalleryAlbumId, PhotxAlbumCardUiModel>>,
    onOpenAlbum: (GalleryAlbumId) -> Unit,
    modifier: Modifier = Modifier,
    deviceFolders: List<DeviceFolderSummary> = emptyList(),
    onOpenFolder: (String) -> Unit = {}
) {
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing

    val gridState = rememberLazyGridState()

    PhotxTitleScaffold(title = ALBUMS_TITLE, scrolledPx = gridState::scrolledPx, modifier = modifier) { barPadding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(ALBUMS_COLUMN_COUNT),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = barPadding.withMargins(horizontal = spacing.md),
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.lg)
        ) {
            item(key = "large_title", span = { GridItemSpan(maxLineSpan) }) {
                PhotxLargeTitle(title = ALBUMS_TITLE, startPadding = 0.dp)
            }
            if (albums.isEmpty() && deviceFolders.isEmpty()) {
                item(key = "empty_state", span = { GridItemSpan(maxLineSpan) }) {
                    PhotxEmptyState(
                        title = "No albums yet",
                        message = "Grant photo access or index local photos to organize albums automatically."
                    )
                }
            }
            items(albums, key = { (id, _) -> id.name }) { (albumId, model) ->
                PhotxAlbumCard(album = model, onClick = { onOpenAlbum(albumId) })
            }
            if (deviceFolders.isNotEmpty()) {
                item(key = "device_folders_header", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "Device folders",
                        style = PhotxTheme.typography.headlineMedium,
                        color = colors.onBackground,
                        modifier = Modifier.semantics { heading() }
                    )
                }
                items(deviceFolders, key = { "folder_${it.folderId}" }) { folder ->
                    PhotxAlbumCard(
                        album = folder.toAlbumCardUiModel(),
                        onClick = { onOpenFolder(folder.folderId) }
                    )
                }
            }
        }
    }
}

private fun DeviceFolderSummary.toAlbumCardUiModel(): PhotxAlbumCardUiModel = PhotxAlbumCardUiModel(
    id = folderId,
    title = displayName,
    itemCount = totalCount,
    coverThumbPath = coverThumbPath
)

/**
 * Hilt-connected folder detail grid displaying all Room-indexed items in [folderId] alongside
 * the folder's auto-backup toggle.
 */
@Composable
public fun FolderDetailRoute(
    folderId: String,
    onBack: () -> Unit,
    onOpenMedia: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: GalleryViewModel = hiltViewModel()
) {
    val folderItems by remember(folderId) { viewModel.observeFolderMedia(folderId) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val deviceFolders by viewModel.deviceFolders.collectAsStateWithLifecycle()
    val folder = deviceFolders.firstOrNull { it.folderId == folderId }

    AlbumDetailScreen(
        title = folder?.displayName ?: "Folder",
        items = folderItems,
        onBack = onBack,
        onOpenMedia = onOpenMedia,
        backupFolder = folder,
        onToggleFolderBackup = viewModel::toggleFolderAutoBackup,
        modifier = modifier
    )
}

/**
 * Hilt-connected album detail grid displaying filtered local/cloud items for [albumId].
 */
@Composable
public fun AlbumDetailRoute(
    albumId: GalleryAlbumId,
    onBack: () -> Unit,
    onOpenMedia: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: GalleryViewModel = hiltViewModel()
) {
    val albumItems by remember(albumId) { viewModel.observeAlbumMedia(albumId) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val deviceFolders by viewModel.deviceFolders.collectAsStateWithLifecycle()
    val backupFolder = resolveFolderForAlbum(albumId, deviceFolders)

    AlbumDetailScreen(
        title = albumId.title,
        items = albumItems,
        onBack = onBack,
        onOpenMedia = onOpenMedia,
        backupFolder = backupFolder,
        onToggleFolderBackup = viewModel::toggleFolderAutoBackup,
        modifier = modifier
    )
}

@Composable
public fun AlbumDetailScreen(
    title: String,
    items: List<GalleryMediaItem>,
    onBack: () -> Unit,
    onOpenMedia: (String) -> Unit,
    modifier: Modifier = Modifier,
    backupFolder: DeviceFolderSummary? = null,
    onToggleFolderBackup: (folderId: String, enabled: Boolean) -> Unit = { _, _ -> }
) {
    val gridState = rememberLazyGridState()
    var pendingEnableFolder by remember { mutableStateOf<DeviceFolderSummary?>(null) }

    pendingEnableFolder?.let { folder ->
        EnableFolderBackupDialog(
            folder = folder,
            onConfirm = {
                onToggleFolderBackup(folder.folderId, true)
                pendingEnableFolder = null
            },
            onDismiss = { pendingEnableFolder = null }
        )
    }

    PhotxTitleScaffold(
        title = title,
        scrolledPx = gridState::scrolledPx,
        modifier = modifier,
        largeTitle = false,
        leading = { PhotxBackAction(contentDescription = "Back to albums", onClick = onBack) },
        actions = {
            if (backupFolder != null) {
                FolderBackupSwitch(
                    checked = backupFolder.autoBackupEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled) {
                            pendingEnableFolder = backupFolder
                        } else {
                            onToggleFolderBackup(backupFolder.folderId, false)
                        }
                    }
                )
            }
        }
    ) { contentPadding ->
        if (items.isEmpty()) {
            PhotxEmptyState(
                title = "Album is empty",
                message = "No indexed items currently match $title.",
                modifier = Modifier.padding(contentPadding)
            )
        } else {
            AlbumMediaGrid(
                items = items,
                gridState = gridState,
                contentPadding = contentPadding,
                onOpenMedia = onOpenMedia
            )
        }
    }
}

@Composable
private fun AlbumMediaGrid(
    items: List<GalleryMediaItem>,
    gridState: LazyGridState,
    contentPadding: PaddingValues,
    onOpenMedia: (String) -> Unit
) {
    val spacing = PhotxTheme.spacing
    var columns by rememberSaveable { mutableIntStateOf(PHOTO_GRID_DEFAULT_COLUMNS) }

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = gridState,
        modifier = Modifier.fillMaxSize().photxPinchColumns(columns) { columns = it },
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
        verticalArrangement = Arrangement.spacedBy(spacing.xxs)
    ) {
        items(items, key = { it.id }) { item ->
            PhotxPhotoThumbnailTile(
                item = item.toTileUiModel(),
                modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                onClick = { onOpenMedia(item.id) }
            )
        }
    }
}

@Composable
private fun FolderBackupSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val spacing = PhotxTheme.spacing
    Text(
        text = "Backup",
        style = PhotxTheme.typography.labelLarge,
        color = PhotxTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(end = spacing.xs)
    )
    PhotxSwitch(checked = checked, onCheckedChange = onCheckedChange, contentDescription = "Back up this folder")
}

internal fun resolveFolderForAlbum(albumId: GalleryAlbumId, folders: List<DeviceFolderSummary>): DeviceFolderSummary? =
    when (albumId) {
        GalleryAlbumId.CAMERA -> folders.firstOrNull {
            it.relativePath.equals("DCIM/Camera", ignoreCase = true) ||
                it.displayName.equals("Camera", ignoreCase = true)
        }

        else -> null
    }
