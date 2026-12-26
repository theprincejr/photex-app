package com.example.photx.feature.gallery

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import com.example.photx.core.designsystem.PhotxTheme
import com.example.photx.core.domain.gallery.GalleryMediaItem
import com.example.photx.core.domain.gallery.MediaPermissionState
import com.example.photx.core.model.SyncState
import com.example.photx.core.ui.PHOTO_GRID_DEFAULT_COLUMNS
import com.example.photx.core.ui.PhotxDateHeader
import com.example.photx.core.ui.PhotxEmptyState
import com.example.photx.core.ui.PhotxErrorState
import com.example.photx.core.ui.PhotxGalleryLoadingSkeleton
import com.example.photx.core.ui.PhotxLargeTitle
import com.example.photx.core.ui.PhotxPermissionBanner
import com.example.photx.core.ui.PhotxPhotoThumbnailTile
import com.example.photx.core.ui.PhotxTextAction
import com.example.photx.core.ui.PhotxTitleScaffold
import com.example.photx.core.ui.photxPinchColumns
import com.example.photx.core.ui.scrolledPx
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val STATUS_DOT_SIZE = 8.dp
private val ACCOUNT_LABEL_MAX_WIDTH = 84.dp
private const val PHOTOS_TITLE = "All Photos"

/**
 * Hilt-connected Photos timeline route with Android runtime permission handling and Paging 3 grid.
 */
@Composable
public fun PhotosRoute(
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onOpenAuth: () -> Unit,
    onOpenMedia: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: GalleryViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pagedItems = viewModel.pagedTimeline.collectAsLazyPagingItems()
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissionsAndMedia()
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissionsAndMedia()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    VerifiedDeleteRequestEffect(
        pendingDeleteUris = uiState.pendingDeleteUris,
        onResult = viewModel::onLocalDeletionResult
    )

    MediaLocationPermissionEffect(
        canScanMedia = uiState.permissionState.canScanDeviceMedia,
        onRequest = permissionLauncher::launch
    )

    BackHandler(enabled = uiState.isSelectionMode) {
        viewModel.clearSelection()
    }

    PhotosScreen(
        uiState = uiState,
        pagedItems = pagedItems,
        isDarkTheme = isDarkTheme,
        onToggleTheme = onToggleTheme,
        onOpenAuth = onOpenAuth,
        onRefresh = viewModel::refreshPermissionsAndMedia,
        onRequestFullAccess = { permissionLauncher.launch(fullMediaPermissions()) },
        onManageSelection = { permissionLauncher.launch(userSelectedMediaPermissions()) },
        onToggleSelection = viewModel::toggleSelection,
        onEnterSelectionMode = viewModel::enterSelectionMode,
        onSelectAll = viewModel::selectAllVisible,
        onClearSelection = viewModel::clearSelection,
        onBackupSelected = viewModel::queueSelectedForBackup,
        onFreeUpSelected = viewModel::requestVerifiedLocalDeletion,
        onEnsureCloudThumbnail = viewModel::ensureCloudThumbnail,
        onDismissBackupMessage = viewModel::clearBackupMessages,
        onOpenMedia = onOpenMedia,
        modifier = modifier
    )
}

/**
 * Stateless chronological Photos screen displaying a WebP grid that pinches between 3 and 7 columns, date headers,
 * permission guidance, multi-select controls, backup queueing, and loading/empty/error states.
 */
@Composable
public fun PhotosScreen(
    uiState: GalleryUiState,
    pagedItems: LazyPagingItems<GalleryTimelineUiModel>,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onOpenAuth: () -> Unit,
    onRefresh: () -> Unit,
    onRequestFullAccess: () -> Unit,
    onManageSelection: () -> Unit,
    onToggleSelection: (String) -> Unit,
    onEnterSelectionMode: () -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onOpenMedia: (String) -> Unit,
    modifier: Modifier = Modifier,
    onBackupSelected: () -> Unit = {},
    onFreeUpSelected: () -> Unit = {},
    onEnsureCloudThumbnail: (String) -> Unit = {},
    onDismissBackupMessage: () -> Unit = {}
) {
    val gridState = rememberLazyGridState()

    PhotxTitleScaffold(
        title = PHOTOS_TITLE,
        scrolledPx = gridState::scrolledPx,
        modifier = modifier,
        leading = { AccountStatusPill(label = uiState.accountLabel, onClick = onOpenAuth) },
        actions = {
            PhotosBarActions(
                isDarkTheme = isDarkTheme,
                onToggleTheme = onToggleTheme,
                onRefresh = onRefresh,
                onEnterSelectionMode = onEnterSelectionMode
            )
        },
        selectionBar = if (uiState.isSelectionMode) {
            {
                PhotosSelectionTopBar(
                    selectedCount = uiState.selectedIds.size,
                    onSelectAll = onSelectAll,
                    onBackupSelected = onBackupSelected,
                    onFreeUpSelected = onFreeUpSelected,
                    onClearSelection = onClearSelection
                )
            }
        } else {
            null
        },
        belowBar = {
            BackupFeedbackBanner(
                feedbackMessage = uiState.backupFeedbackMessage,
                errorMessage = uiState.backupErrorMessage,
                onDismiss = onDismissBackupMessage
            )
        }
    ) { contentPadding ->
        PhotosBody(
            uiState = uiState,
            pagedItems = pagedItems,
            gridState = gridState,
            contentPadding = contentPadding,
            onRefresh = onRefresh,
            onRequestFullAccess = onRequestFullAccess,
            onManageSelection = onManageSelection,
            onToggleSelection = onToggleSelection,
            onEnsureCloudThumbnail = onEnsureCloudThumbnail,
            onOpenMedia = onOpenMedia
        )
    }
}

@Composable
private fun PhotosSelectionTopBar(
    selectedCount: Int,
    onSelectAll: () -> Unit,
    onBackupSelected: () -> Unit,
    onFreeUpSelected: () -> Unit,
    onClearSelection: () -> Unit
) {
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.xs),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        PhotxTextAction(text = "Select All", onClick = onSelectAll)
        Text(
            text = "$selectedCount Selected",
            style = PhotxTheme.typography.titleMedium,
            color = colors.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            PhotxTextAction(text = "Back Up", onClick = onBackupSelected)
            PhotxTextAction(text = "Free Up", onClick = onFreeUpSelected)
            PhotxTextAction(text = "Cancel", onClick = onClearSelection, color = colors.onSurface)
        }
    }
}

@Composable
private fun BackupFeedbackBanner(feedbackMessage: String?, errorMessage: String?, onDismiss: () -> Unit) {
    val message = errorMessage ?: feedbackMessage ?: return
    val isError = errorMessage != null
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
    Surface(
        shape = RoundedCornerShape(PhotxTheme.radii.banner),
        color = if (isError) colors.errorContainer else colors.surfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.md, vertical = spacing.xs)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.md, vertical = spacing.sm),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = message,
                style = PhotxTheme.typography.bodyMedium,
                color = if (isError) colors.onErrorContainer else colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            PhotxTextAction(
                text = "Dismiss",
                onClick = onDismiss,
                color = if (isError) colors.onErrorContainer else colors.primary
            )
        }
    }
}

@Composable
private fun AccountStatusPill(label: String?, onClick: () -> Unit) {
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
    val dotColor = if (label != null) colors.tertiary else colors.onSurfaceVariant

    Surface(
        shape = CircleShape,
        color = colors.surface,
        modifier = Modifier
            .padding(start = spacing.xs)
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(STATUS_DOT_SIZE)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(modifier = Modifier.width(spacing.xs))
            Text(
                text = label ?: "Sign In",
                style = PhotxTheme.typography.labelSmall,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = spacing.xxs).widthIn(max = ACCOUNT_LABEL_MAX_WIDTH)
            )
        }
    }
}

@Composable
private fun PhotosBody(
    uiState: GalleryUiState,
    pagedItems: LazyPagingItems<GalleryTimelineUiModel>,
    gridState: LazyGridState,
    contentPadding: PaddingValues,
    onRefresh: () -> Unit,
    onRequestFullAccess: () -> Unit,
    onManageSelection: () -> Unit,
    onToggleSelection: (String) -> Unit,
    onEnsureCloudThumbnail: (String) -> Unit,
    onOpenMedia: (String) -> Unit
) {
    val spacing = PhotxTheme.spacing
    val isPagingLoading = pagedItems.loadState.refresh is LoadState.Loading
    val pagingError = (pagedItems.loadState.refresh as? LoadState.Error)?.error?.localizedMessage

    var columns by rememberSaveable { mutableIntStateOf(PHOTO_GRID_DEFAULT_COLUMNS) }

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = gridState,
        modifier = Modifier.fillMaxSize().photxPinchColumns(columns) { columns = it },
        horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
        verticalArrangement = Arrangement.spacedBy(spacing.xxs),
        contentPadding = contentPadding
    ) {
        item(key = "large_title", span = { GridItemSpan(maxLineSpan) }) {
            PhotxLargeTitle(title = PHOTOS_TITLE)
        }
        photosStatusItems(
            uiState = uiState,
            isPagingLoading = isPagingLoading,
            pagingError = pagingError,
            itemCount = pagedItems.itemCount,
            onRefresh = onRefresh,
            onRequestFullAccess = onRequestFullAccess,
            onManageSelection = onManageSelection
        )

        items(
            count = pagedItems.itemCount,
            key = pagedItems.itemKey { it.key },
            contentType = pagedItems.itemContentType { it.contentType },
            span = { index ->
                if (pagedItems.peek(index) is GalleryTimelineUiModel.DateHeader) {
                    GridItemSpan(maxLineSpan)
                } else {
                    GridItemSpan(1)
                }
            }
        ) { index ->
            when (val entry = pagedItems[index]) {
                is GalleryTimelineUiModel.DateHeader -> PhotxDateHeader(title = entry.title)

                is GalleryTimelineUiModel.MediaItem -> {
                    val itemId = entry.item.id
                    MissingThumbnailEffect(
                        item = entry.item,
                        isTdlibConnected = uiState.accountLabel != null,
                        onEnsureCloudThumbnail = onEnsureCloudThumbnail
                    )
                    PhotxPhotoThumbnailTile(
                        item = entry.tile,
                        modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                        isSelected = itemId in uiState.selectedIds,
                        selectionEnabled = uiState.isSelectionMode,
                        onClick = { if (uiState.isSelectionMode) onToggleSelection(itemId) else onOpenMedia(itemId) },
                        onLongClick = { onToggleSelection(itemId) }
                    )
                }

                null -> Unit
            }
        }
    }
}

/** Asks for a thumbnail when [item] has no usable one on disk, and again once Telegram connects. */
@Composable
private fun MissingThumbnailEffect(
    item: GalleryMediaItem,
    isTdlibConnected: Boolean,
    onEnsureCloudThumbnail: (String) -> Unit
) {
    if (item.syncState != SyncState.CLOUD_ONLY && item.localUri == null) return
    val thumbPath = item.localThumbPath
    LaunchedEffect(item.id, isTdlibConnected, thumbPath) {
        val hasThumb = !thumbPath.isNullOrBlank() && withContext(Dispatchers.IO) {
            File(thumbPath).let { it.isFile && it.length() > 0L }
        }
        if (!hasThumb) onEnsureCloudThumbnail(item.id)
    }
}

private fun androidx.compose.foundation.lazy.grid.LazyGridScope.photosStatusItems(
    uiState: GalleryUiState,
    isPagingLoading: Boolean,
    pagingError: String?,
    itemCount: Int,
    onRefresh: () -> Unit,
    onRequestFullAccess: () -> Unit,
    onManageSelection: () -> Unit
) {
    if (uiState.permissionState != MediaPermissionState.Full) {
        item(key = "permission_banner", span = { GridItemSpan(maxLineSpan) }) {
            PhotxPermissionBanner(
                permissionState = uiState.permissionState,
                onRequestFullAccess = onRequestFullAccess,
                onManageSelection = onManageSelection
            )
        }
    }
    val errorMsg = uiState.refreshErrorMessage ?: pagingError
    if (errorMsg != null) {
        item(key = "error_banner", span = { GridItemSpan(maxLineSpan) }) {
            PhotxErrorState(title = "Couldn't refresh gallery", message = errorMsg, onRetry = onRefresh)
        }
    }
    if ((isPagingLoading || uiState.isRefreshing) && itemCount == 0) {
        item(key = "loading_skeleton", span = { GridItemSpan(maxLineSpan) }) {
            PhotxGalleryLoadingSkeleton()
        }
    } else if (itemCount == 0 && uiState.permissionState.canScanDeviceMedia) {
        item(key = "empty_state", span = { GridItemSpan(maxLineSpan) }) {
            PhotxEmptyState(
                title = "No local photos yet",
                message = "Photos and videos in DCIM/Camera will appear here automatically.",
                primaryActionLabel = "Scan Again",
                onPrimaryAction = onRefresh
            )
        }
    }
}

private fun fullMediaPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.ACCESS_MEDIA_LOCATION
    )

    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.ACCESS_MEDIA_LOCATION
    )

    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

/** Asks once for the place photos were taken, which backups made before this permission existed lack. */
@Composable
private fun MediaLocationPermissionEffect(canScanMedia: Boolean, onRequest: (Array<String>) -> Unit) {
    val context = LocalContext.current
    var hasAsked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(canScanMedia) {
        val isMissing = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) != PackageManager.PERMISSION_GRANTED
        if (canScanMedia && isMissing && !hasAsked) {
            hasAsked = true
            onRequest(arrayOf(Manifest.permission.ACCESS_MEDIA_LOCATION))
        }
    }
}

private fun userSelectedMediaPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
    )

    else -> fullMediaPermissions()
}
