@file:Suppress("TooManyFunctions")

package com.example.photx.feature.viewer

import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.imageLoader
import coil3.request.ImageRequest
import com.example.photx.core.designsystem.PhotxMotion
import com.example.photx.core.designsystem.PhotxTheme
import com.example.photx.core.domain.gallery.GalleryMediaItem
import com.example.photx.core.model.MediaType
import com.example.photx.core.model.SyncState
import com.example.photx.core.ui.LocalPhotxMediaOrigins
import com.example.photx.core.ui.PhotxBackAction
import com.example.photx.core.ui.PhotxBackdropState
import com.example.photx.core.ui.PhotxBadgeDisplayMode
import com.example.photx.core.ui.PhotxBottomSheet
import com.example.photx.core.ui.PhotxEmptyState
import com.example.photx.core.ui.PhotxListDivider
import com.example.photx.core.ui.PhotxListRow
import com.example.photx.core.ui.PhotxListSection
import com.example.photx.core.ui.PhotxPillButton
import com.example.photx.core.ui.PhotxSyncStatusBadge
import com.example.photx.core.ui.createTrashIntentSender
import com.example.photx.core.ui.photxBackdropSource
import com.example.photx.core.ui.rememberPhotxBackdropState
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

private const val PREVIEW_DIM_ALPHA = 0.25f
private const val BARS_CLOSING_FADE_MS = 90
private const val DRAG_DISMISS_THRESHOLD_DP = 140
private const val SHA256_PREVIEW_CHARS = 16
private const val BYTES_PER_KB = 1024.0
private const val BYTES_PER_MB = BYTES_PER_KB * BYTES_PER_KB
private val VIEWER_DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())
private val VIEWER_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())

/**
 * Full-screen Hilt-connected media viewer with swipe, zoom, video playback, and metadata sheet.
 */
@Composable
public fun MediaViewerRoute(
    initialMediaId: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MediaViewerViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val deleteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val api29Uri = viewModel.consumeApi29RetryUri()
        if (api29Uri != null) {
            handleApi29ConsentResult(
                context = context,
                confirmed = result.resultCode == Activity.RESULT_OK,
                uriString = api29Uri,
                onResult = viewModel::onLocalDeletionResult,
                onFailed = viewModel::onDeleteLaunchFailed
            )
        } else {
            viewModel.onLocalDeletionResult(result.resultCode == Activity.RESULT_OK)
        }
    }
    LaunchedEffect(uiState.pendingDeleteUris, uiState.pendingDeleteLaunched) {
        val uris = uiState.pendingDeleteUris
        if (uris.isNotEmpty() && !uiState.pendingDeleteLaunched) {
            viewModel.markDeleteRequestLaunched()
            launchPlatformDeleteRequest(
                context = context,
                uris = uris,
                onLaunchIntentSender = { sender ->
                    deleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
                },
                onApi29Recoverable = { uriStr, sender ->
                    viewModel.markApi29ConsentPending(uriStr)
                    deleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
                },
                onDirectDeleted = { deleted -> viewModel.onLocalDeletionResult(deleted) },
                onFailed = viewModel::onDeleteLaunchFailed
            )
        }
    }

    MediaViewerScreen(
        uiState = uiState,
        onBack = onBack,
        initialMediaId = initialMediaId,
        onEnsureCloudThumbnail = viewModel::ensureCloudThumbnail,
        onEnsureCloudOriginal = { id -> viewModel.ensureCloudOriginalLoaded(id) },
        onRetryCloudOriginal = { id -> viewModel.ensureCloudOriginalLoaded(id, forceRetry = true) },
        onRestoreToDevice = viewModel::restoreToDevice,
        onBackupItem = viewModel::backupItem,
        onFreeUpItem = viewModel::requestFreeUpItem,
        modifier = modifier
    )
}

private fun launchPlatformDeleteRequest(
    context: Context,
    uris: List<String>,
    onLaunchIntentSender: (IntentSender) -> Unit,
    onApi29Recoverable: (String, IntentSender) -> Unit,
    onDirectDeleted: (Boolean) -> Unit,
    onFailed: (String) -> Unit
) {
    try {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                onLaunchIntentSender(createTrashIntentSender(context, uris))
            }

            Build.VERSION.SDK_INT == Build.VERSION_CODES.Q -> {
                val uriStr = uris.first()
                try {
                    val deleted = context.contentResolver.delete(Uri.parse(uriStr), null, null)
                    onDirectDeleted(deleted > 0)
                } catch (rse: RecoverableSecurityException) {
                    onApi29Recoverable(uriStr, rse.userAction.actionIntent.intentSender)
                }
            }

            else -> {
                val uriStr = uris.first()
                val deleted = context.contentResolver.delete(Uri.parse(uriStr), null, null)
                onDirectDeleted(deleted > 0)
            }
        }
    } catch (error: SecurityException) {
        onFailed(error.message ?: "Permission denied removing local copy.")
    } catch (error: IllegalArgumentException) {
        onFailed(error.message ?: "Invalid local media URI.")
    } catch (error: IntentSender.SendIntentException) {
        onFailed(error.message ?: "Unable to launch system delete dialog.")
    }
}

private fun handleApi29ConsentResult(
    context: Context,
    confirmed: Boolean,
    uriString: String,
    onResult: (Boolean) -> Unit,
    onFailed: (String) -> Unit
) {
    if (!confirmed) {
        onResult(false)
        return
    }
    try {
        val deleted = context.contentResolver.delete(Uri.parse(uriString), null, null)
        onResult(deleted > 0)
    } catch (error: SecurityException) {
        onFailed(error.message ?: "Permission denied after consent.")
    } catch (error: IllegalArgumentException) {
        onFailed(error.message ?: "Invalid local media URI.")
    }
}

/**
 * @param initialMediaId the tapped photo, used to grow the viewer out of its grid tile before
 * [uiState] has loaded. Without it, or outside the app shell, the viewer simply appears.
 */
@Composable
public fun MediaViewerScreen(
    uiState: MediaViewerUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    initialMediaId: String = "",
    onEnsureCloudThumbnail: (String) -> Unit = {},
    onEnsureCloudOriginal: (String) -> Unit = {},
    onRetryCloudOriginal: (String) -> Unit = {},
    onRestoreToDevice: (String) -> Unit = {},
    onBackupItem: (String) -> Unit = {},
    onFreeUpItem: (String) -> Unit = {}
) {
    val origins = LocalPhotxMediaOrigins.current
    val transition = rememberViewerTransition(origins)
    val scope = rememberCoroutineScope()
    var currentItem by remember { mutableStateOf<GalleryMediaItem?>(null) }
    var isPagerDrawn by remember { mutableStateOf(false) }
    val close: () -> Unit = {
        if (!transition.isClosing) {
            scope.launch {
                transition.close(currentItem?.id ?: initialMediaId, currentItem?.displayAspectRatio())
                onBack()
            }
        }
    }
    val heroReady = remember { CompletableDeferred<Unit>() }
    OpenViewerEffect(transition, initialMediaId, isHeroReady = heroReady::await)
    PreloadOriginalEffect(uiState.items.getOrNull(uiState.initialIndex))
    DisposableEffect(transition) { onDispose { transition.showAllTiles() } }
    BackHandler(onBack = close)

    Box(
        modifier = modifier
            .fillMaxSize()
            .viewerBackdrop(transition)
            // Keeps touches from reaching the grid underneath.
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        // Video surfaces cannot be resized smoothly, so the thumbnail takes their place on the way out.
        val isVideoClosing = transition.isClosing && currentItem?.mediaType == MediaType.VIDEO
        if (!isPagerDrawn || isVideoClosing) {
            ViewerHeroImage(
                thumbnailPath = currentItem?.localThumbPath ?: origins?.thumbnailPathOf(initialMediaId),
                onReady = { heroReady.complete(Unit) },
                modifier = Modifier.viewerPhotoTransform(transition)
            )
        }
        when {
            !transition.isOpen || isVideoClosing -> Unit

            uiState.isLoading -> CircularProgressIndicator(
                color = PhotxTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.Center)
            )

            uiState.items.isEmpty() -> MissingMediaMessage(onClose = close)

            else -> ViewerPagerContent(
                uiState = uiState,
                transition = transition,
                onDrawn = { isPagerDrawn = true },
                onCurrentItemChange = { currentItem = it },
                onEnsureCloudThumbnail = onEnsureCloudThumbnail,
                onEnsureCloudOriginal = onEnsureCloudOriginal,
                onRetryCloudOriginal = onRetryCloudOriginal,
                onRestoreToDevice = onRestoreToDevice,
                onBackupItem = onBackupItem,
                onFreeUpItem = onFreeUpItem,
                onClose = close
            )
        }
    }
}

@Composable
private fun MissingMediaMessage(onClose: () -> Unit) {
    PhotxEmptyState(
        title = "Media unavailable",
        message = "The selected item could not be found in the local gallery index.",
        primaryActionLabel = "Back",
        onPrimaryAction = onClose,
        modifier = Modifier.fillMaxSize()
    )
}

private fun GalleryMediaItem.displayAspectRatio(): Float? =
    if (width > 0 && height > 0) width.toFloat() / height else null

/** Decodes the full photo while the viewer is still opening, so it is sharp almost at once. */
@Composable
private fun PreloadOriginalEffect(item: GalleryMediaItem?) {
    val context = LocalContext.current
    val uri = item?.localUri?.takeIf { item.mediaType == MediaType.IMAGE }
    LaunchedEffect(uri) {
        if (uri != null) context.imageLoader.enqueue(viewerImageRequest(context, Uri.parse(uri)))
    }
}

@Composable
private fun ViewerPagerContent(
    uiState: MediaViewerUiState,
    transition: ViewerTransition,
    onDrawn: () -> Unit,
    onCurrentItemChange: (GalleryMediaItem) -> Unit,
    onEnsureCloudThumbnail: (String) -> Unit,
    onEnsureCloudOriginal: (String) -> Unit,
    onRetryCloudOriginal: (String) -> Unit,
    onRestoreToDevice: (String) -> Unit,
    onBackupItem: (String) -> Unit,
    onFreeUpItem: (String) -> Unit,
    onClose: () -> Unit
) {
    val items = uiState.items
    var showControls by remember { mutableStateOf(true) }
    var showInfoSheet by remember { mutableStateOf(false) }
    val pagerState = rememberPagerState(
        initialPage = uiState.initialIndex.coerceIn(0, items.lastIndex),
        pageCount = { items.size }
    )
    val currentItem = items[pagerState.currentPage.coerceIn(0, items.lastIndex)]
    CurrentItemEffects(currentItem, transition, onCurrentItemChange, onEnsureCloudThumbnail)
    LaunchedEffect(Unit) {
        // Two frames: one to build the pager, one to be sure it has been drawn.
        withFrameNanos { }
        withFrameNanos { }
        onDrawn()
    }

    val barBackdrop = rememberPhotxBackdropState()
    // Video plays on its own surface, which the blur cannot capture.
    val canBlur = currentItem.mediaType == MediaType.IMAGE

    Box(modifier = Modifier.fillMaxSize()) {
        ViewerDismissiblePager(
            pagerState = pagerState,
            items = items,
            cloudOriginalStates = uiState.cloudOriginalStates,
            transition = transition,
            modifier = Modifier.photxBackdropSource(barBackdrop, enabled = canBlur && !transition.isClosing),
            onClose = onClose,
            onTap = { showControls = !showControls },
            onRetryCloudOriginal = onRetryCloudOriginal
        )
        ViewerOverlayBars(
            uiState = uiState,
            currentItem = currentItem,
            controlsVisible = showControls && !transition.isDragging && !transition.isClosing,
            isClosing = transition.isClosing,
            backdrop = barBackdrop.takeIf { canBlur },
            showInfoSheet = showInfoSheet,
            onShowInfoChange = { showInfoSheet = it },
            onBackupItem = onBackupItem,
            onFreeUpItem = onFreeUpItem,
            onEnsureCloudOriginal = onEnsureCloudOriginal,
            onRestoreToDevice = onRestoreToDevice,
            onBack = onClose
        )
    }
}

@Composable
private fun CurrentItemEffects(
    currentItem: GalleryMediaItem,
    transition: ViewerTransition,
    onCurrentItemChange: (GalleryMediaItem) -> Unit,
    onEnsureCloudThumbnail: (String) -> Unit
) {
    LaunchedEffect(currentItem) {
        onCurrentItemChange(currentItem)
        transition.hideTileOf(currentItem.id)
    }
    LaunchedEffect(currentItem.id, currentItem.syncState, currentItem.mediaType, currentItem.localThumbPath) {
        if (currentItem.syncState == SyncState.CLOUD_ONLY &&
            currentItem.mediaType == MediaType.IMAGE &&
            currentItem.localThumbPath.isNullOrBlank()
        ) {
            onEnsureCloudThumbnail(currentItem.id)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BoxScope.ViewerOverlayBars(
    uiState: MediaViewerUiState,
    currentItem: GalleryMediaItem,
    controlsVisible: Boolean,
    isClosing: Boolean,
    backdrop: PhotxBackdropState?,
    showInfoSheet: Boolean,
    onShowInfoChange: (Boolean) -> Unit,
    onBackupItem: (String) -> Unit,
    onFreeUpItem: (String) -> Unit,
    onEnsureCloudOriginal: (String) -> Unit,
    onRestoreToDevice: (String) -> Unit,
    onBack: () -> Unit
) {
    val currentCloudState = uiState.cloudOriginalStates[currentItem.id] ?: CloudOriginalUiState.Idle
    val currentRestoreState = uiState.restoreStates[currentItem.id] ?: CloudRestoreUiState.Idle
    // On the way out the bars get clear of the shrinking photo quickly.
    val barsExitSpec = if (isClosing) tween<Float>(BARS_CLOSING_FADE_MS) else PhotxMotion.fade
    AnimatedVisibility(
        visible = controlsVisible,
        enter = fadeIn(PhotxMotion.fade),
        exit = fadeOut(barsExitSpec),
        modifier = Modifier.align(Alignment.TopCenter)
    ) { ViewerTopBar(item = currentItem, backdrop = backdrop, onBack = onBack) }
    AnimatedVisibility(
        visible = controlsVisible,
        enter = fadeIn(PhotxMotion.fade),
        exit = fadeOut(barsExitSpec),
        modifier = Modifier.align(Alignment.BottomCenter)
    ) {
        ViewerBottomActionBar(
            item = currentItem,
            cloudOriginalState = currentCloudState,
            restoreState = currentRestoreState,
            isVerifyingFreeUp = uiState.isVerifyingFreeUp,
            feedbackMessage = uiState.actionFeedbackMessage,
            errorMessage = uiState.actionErrorMessage,
            onBackupItem = { onBackupItem(currentItem.id) },
            onFreeUpItem = { onFreeUpItem(currentItem.id) },
            onLoadFullRes = { onEnsureCloudOriginal(currentItem.id) },
            onRestoreToDevice = { onRestoreToDevice(currentItem.id) },
            onOpenInfo = { onShowInfoChange(true) },
            backdrop = backdrop
        )
    }
    if (showInfoSheet) {
        PhotxBottomSheet(onDismiss = { onShowInfoChange(false) }) { MetadataInfoSheet(item = currentItem) }
    }
}

@Composable
private fun ViewerDismissiblePager(
    pagerState: PagerState,
    items: List<GalleryMediaItem>,
    cloudOriginalStates: Map<String, CloudOriginalUiState>,
    transition: ViewerTransition,
    onClose: () -> Unit,
    onTap: () -> Unit,
    onRetryCloudOriginal: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val dismissThresholdPx = with(LocalDensity.current) { DRAG_DISMISS_THRESHOLD_DP.dp.toPx() }
    HorizontalPager(
        state = pagerState,
        beyondViewportPageCount = 1,
        key = { page -> items[page].id },
        modifier = modifier
            .fillMaxSize()
            .viewerPhotoTransform(transition)
            .verticalDragToDismiss(
                key = pagerState.currentPage,
                onDelta = { delta -> scope.launch { transition.dragBy(delta) } },
                onRelease = {
                    if (transition.dragDistance >= dismissThresholdPx) {
                        onClose()
                    } else {
                        scope.launch { transition.cancelDrag() }
                    }
                }
            )
    ) { page ->
        val pageItem = items[page]
        when (pageItem.mediaType) {
            MediaType.IMAGE -> ZoomableImagePage(
                item = pageItem,
                cloudOriginalState = cloudOriginalStates[pageItem.id] ?: CloudOriginalUiState.Idle,
                isClosing = transition.isClosing,
                onTap = onTap,
                onRetry = { onRetryCloudOriginal(pageItem.id) }
            )

            MediaType.VIDEO -> VideoPlayerPage(item = pageItem, isCurrentPage = page == pagerState.currentPage)
        }
    }
}

private fun Modifier.verticalDragToDismiss(key: Any, onDelta: (Float) -> Unit, onRelease: () -> Unit): Modifier =
    pointerInput(key) {
        detectVerticalDragGestures(
            onVerticalDrag = { _, dragAmount -> onDelta(dragAmount) },
            onDragCancel = onRelease,
            onDragEnd = onRelease
        )
    }

@Composable
internal fun DecodeErrorOverlay(message: String, onRetry: () -> Unit) {
    val spacing = PhotxTheme.spacing
    val glass = PhotxTheme.glass
    Surface(
        shape = PhotxTheme.shapes.large,
        color = glass.scrimContainer,
        modifier = Modifier.padding(spacing.lg)
    ) {
        Column(
            modifier = Modifier.padding(spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.sm)
        ) {
            Text(text = "Image decoding failed", style = PhotxTheme.typography.titleSmall, color = glass.onScrim)
            Text(text = message, style = PhotxTheme.typography.bodySmall, color = glass.onScrim)
            PhotxPillButton(text = "Retry", onClick = onRetry)
        }
    }
}

@Composable
internal fun CloudPreviewPlaceholder(
    localThumbPath: String?,
    cloudOriginalState: CloudOriginalUiState,
    onRetry: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val previewThumb = localThumbPath?.let(::File)
        if (previewThumb != null) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(previewThumb).build(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                alpha = PREVIEW_DIM_ALPHA,
                modifier = Modifier.fillMaxSize()
            )
        }
        CloudOriginalStatusOverlay(cloudOriginalState = cloudOriginalState, onRetry = onRetry)
    }
}

@Composable
private fun CloudOriginalStatusOverlay(cloudOriginalState: CloudOriginalUiState, onRetry: () -> Unit) {
    val spacing = PhotxTheme.spacing
    val glass = PhotxTheme.glass
    Surface(
        shape = PhotxTheme.shapes.large,
        color = glass.scrimContainer,
        modifier = Modifier.padding(spacing.lg)
    ) {
        Column(
            modifier = Modifier.padding(spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.sm)
        ) {
            when (cloudOriginalState) {
                is CloudOriginalUiState.Idle,
                is CloudOriginalUiState.Downloading -> {
                    CircularProgressIndicator(color = PhotxTheme.colorScheme.primary)
                    Text(
                        text = "Downloading full-resolution original…",
                        style = PhotxTheme.typography.titleSmall,
                        color = glass.onScrim
                    )
                    if (cloudOriginalState is CloudOriginalUiState.Downloading && cloudOriginalState.totalBytes > 0L) {
                        Text(
                            text = "${formatBytes(cloudOriginalState.downloadedBytes)} / " +
                                formatBytes(cloudOriginalState.totalBytes),
                            style = PhotxTheme.typography.bodySmall,
                            color = glass.onScrim
                        )
                    }
                }

                is CloudOriginalUiState.Failed -> {
                    val heading = if (cloudOriginalState.isIntegrityError) {
                        "Integrity verification failed"
                    } else {
                        "Download failed"
                    }
                    Text(text = heading, style = PhotxTheme.typography.titleSmall, color = glass.onScrim)
                    Text(
                        text = cloudOriginalState.message,
                        style = PhotxTheme.typography.bodySmall,
                        color = glass.onScrim
                    )
                    PhotxPillButton(text = "Retry", onClick = onRetry)
                }

                is CloudOriginalUiState.Ready -> Unit
            }
        }
    }
}

@Composable
private fun VideoPlayerPage(item: GalleryMediaItem, isCurrentPage: Boolean) {
    val uri = item.localUri?.let(Uri::parse)
    if (uri == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = "Original video is cloud-only",
                style = PhotxTheme.typography.bodyLarge,
                color = PhotxTheme.glass.onScrim
            )
        }
        return
    }

    var videoViewRef by remember(item.id) { mutableStateOf<VideoView?>(null) }
    LaunchedEffect(isCurrentPage, videoViewRef) {
        val view = videoViewRef ?: return@LaunchedEffect
        if (isCurrentPage) {
            view.start()
        } else if (view.isPlaying) {
            view.pause()
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            VideoView(context).apply {
                val controller = MediaController(context)
                controller.setAnchorView(this)
                setMediaController(controller)
                setVideoURI(uri)
                setOnPreparedListener { mp ->
                    mp.isLooping = false
                    if (isCurrentPage) start()
                }
                videoViewRef = this
            }
        },
        update = { view ->
            if (!isCurrentPage && view.isPlaying) {
                view.pause()
            }
        }
    )
}

@Composable
private fun ViewerTopBar(item: GalleryMediaItem, backdrop: PhotxBackdropState?, onBack: () -> Unit) {
    val glass = PhotxTheme.glass
    val spacing = PhotxTheme.spacing
    val (date, time) = remember(item.takenAt) {
        val takenAt = Instant.ofEpochMilli(item.takenAt).atZone(ZoneId.systemDefault())
        VIEWER_DATE_FORMATTER.format(takenAt) to VIEWER_TIME_FORMATTER.format(takenAt)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .viewerBarBackground(backdrop)
            .statusBarsPadding()
            .padding(horizontal = spacing.xs, vertical = spacing.xxs)
    ) {
        PhotxBackAction(onClick = onBack, tint = glass.onScrim, modifier = Modifier.align(Alignment.CenterStart))
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.align(Alignment.Center)) {
            Text(text = date, style = PhotxTheme.typography.titleMedium, color = glass.onScrim)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.sm)
            ) {
                Text(text = time, style = PhotxTheme.typography.bodySmall, color = glass.onScrim)
                PhotxSyncStatusBadge(
                    syncState = item.syncState,
                    displayMode = PhotxBadgeDisplayMode.ALL,
                    showLabel = true
                )
            }
        }
    }
}

internal fun buildRestoreNotice(cloudOriginalState: CloudOriginalUiState, restoreState: CloudRestoreUiState): String? =
    when (restoreState) {
        is CloudRestoreUiState.Restoring -> if (restoreState.totalBytes > 0L) {
            "Restoring to device… ${formatBytes(restoreState.downloadedBytes)} / " +
                formatBytes(restoreState.totalBytes)
        } else {
            "Restoring to device…"
        }

        is CloudRestoreUiState.Completed -> "Restored to device: ${restoreState.fileName}"

        is CloudRestoreUiState.Failed -> "Restore failed: ${restoreState.message}"

        CloudRestoreUiState.Idle -> (cloudOriginalState as? CloudOriginalUiState.Ready)?.let {
            if (it.fromCache) "Verified original (cached)" else "Verified original ready"
        }
    }

@Composable
private fun MetadataInfoSheet(item: GalleryMediaItem) {
    val spacing = PhotxTheme.spacing

    Text(
        text = item.fileName,
        style = PhotxTheme.typography.titleLarge,
        color = PhotxTheme.colorScheme.onBackground,
        modifier = Modifier.padding(start = spacing.md, bottom = spacing.md)
    )
    PhotxListSection {
        MetadataRow(label = "Type", value = item.mimeType, showDivider = false)
        MetadataRow(label = "Resolution", value = "${item.width} × ${item.height}")
        MetadataRow(label = "Size", value = if (item.sizeBytes > 0L) formatBytes(item.sizeBytes) else "Unknown")
        MetadataRow(label = "Sync State", value = item.syncState.name)
        MetadataRow(
            label = "SHA-256",
            value = item.sha256?.take(SHA256_PREVIEW_CHARS)?.plus("…") ?: "Pending Phase 3"
        )
    }
}

@Composable
private fun MetadataRow(label: String, value: String, showDivider: Boolean = true) {
    if (showDivider) PhotxListDivider()
    PhotxListRow(title = label, value = value)
}

internal fun formatBytes(bytes: Long): String = when {
    bytes >= BYTES_PER_MB -> String.format(Locale.US, "%.2f MB", bytes / BYTES_PER_MB)
    bytes >= BYTES_PER_KB -> String.format(Locale.US, "%.1f KB", bytes / BYTES_PER_KB)
    else -> "$bytes B"
}
