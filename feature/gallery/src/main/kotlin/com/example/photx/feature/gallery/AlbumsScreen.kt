package com.example.photx.feature.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.photx.core.designsystem.PhotxTheme
import com.example.photx.core.domain.gallery.DeviceFolderSummary
import com.example.photx.core.domain.gallery.GalleryMediaItem
import com.example.photx.core.ui.PhotxAlbumCard
import com.example.photx.core.ui.PhotxAlbumCardUiModel
import com.example.photx.core.ui.PhotxEmptyState
import com.example.photx.core.ui.PhotxPhotoThumbnailTile

private const val ALBUMS_COLUMN_COUNT = 2
private const val ALBUM_DETAIL_COLUMN_COUNT = 4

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

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
    ) {
        Text(
            text = "Albums",
            style = PhotxTheme.typography.headlineMedium,
            color = colors.onBackground,
            modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.md)
        )
        if (albums.isEmpty() && deviceFolders.isEmpty()) {
            PhotxEmptyState(
                title = "No albums yet",
                message = "Grant photo access or index local photos to organize albums automatically."
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(ALBUMS_COLUMN_COUNT),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = spacing.md,
                    end = spacing.md,
                    top = spacing.xs,
                    bottom = spacing.dockBottomClearance
                ),
                horizontalArrangement = Arrangement.spacedBy(spacing.md),
                verticalArrangement = Arrangement.spacedBy(spacing.lg)
            ) {
                items(albums, key = { (id, _) -> id.name }) { (albumId, model) ->
                    PhotxAlbumCard(album = model, onClick = { onOpenAlbum(albumId) })
                }
                if (deviceFolders.isNotEmpty()) {
                    item(span = { GridItemSpan(ALBUMS_COLUMN_COUNT) }) {
                        Text(
                            text = "Device folders",
                            style = PhotxTheme.typography.titleMedium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(top = spacing.sm)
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
    val recentItems by viewModel.recentItems.collectAsStateWithLifecycle()
    val deviceFolders by viewModel.deviceFolders.collectAsStateWithLifecycle()
    val filtered = filterItemsForAlbum(recentItems, albumId)
    val backupFolder = resolveFolderForAlbum(albumId, deviceFolders)

    AlbumDetailScreen(
        title = albumId.title,
        items = filtered,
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
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
    ) {
        AlbumDetailTopBar(
            title = title,
            backupFolder = backupFolder,
            onBack = onBack,
            onToggleBackup = { enabled ->
                backupFolder?.let { folder ->
                    if (enabled) pendingEnableFolder = folder else onToggleFolderBackup(folder.folderId, false)
                }
            }
        )

        if (items.isEmpty()) {
            PhotxEmptyState(
                title = "Album is empty",
                message = "No indexed items currently match $title."
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(ALBUM_DETAIL_COLUMN_COUNT),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                verticalArrangement = Arrangement.spacedBy(spacing.xxs)
            ) {
                items(items, key = { it.id }) { item ->
                    PhotxPhotoThumbnailTile(
                        item = item.toTileUiModel(),
                        onClick = { onOpenMedia(item.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun AlbumDetailTopBar(
    title: String,
    backupFolder: DeviceFolderSummary?,
    onBack: () -> Unit,
    onToggleBackup: (Boolean) -> Unit
) {
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.xs, vertical = spacing.xs),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back to albums",
                    tint = colors.onBackground
                )
            }
            Text(
                text = title,
                style = PhotxTheme.typography.titleLarge,
                color = colors.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (backupFolder != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                modifier = Modifier.padding(end = spacing.sm)
            ) {
                Text(
                    text = "Backup",
                    style = PhotxTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant
                )
                Switch(
                    checked = backupFolder.autoBackupEnabled,
                    onCheckedChange = onToggleBackup
                )
            }
        }
    }
}

internal fun resolveFolderForAlbum(albumId: GalleryAlbumId, folders: List<DeviceFolderSummary>): DeviceFolderSummary? =
    when (albumId) {
        GalleryAlbumId.CAMERA -> folders.firstOrNull {
            it.relativePath.equals("DCIM/Camera", ignoreCase = true) ||
                it.displayName.equals("Camera", ignoreCase = true)
        }

        else -> null
    }
