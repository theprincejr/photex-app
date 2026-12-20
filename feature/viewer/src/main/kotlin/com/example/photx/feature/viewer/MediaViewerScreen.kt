@file:Suppress("TooManyFunctions")

package com.example.photx.feature.viewer

import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Precision
import com.example.photx.core.designsystem.PhotxTheme
import com.example.photx.core.domain.gallery.GalleryMediaItem
import com.example.photx.core.model.MediaType
import com.example.photx.core.model.SyncState
import com.example.photx.core.ui.PhotxBadgeDisplayMode
import com.example.photx.core.ui.PhotxEmptyState
import com.example.photx.core.ui.PhotxSyncStatusBadge
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.launch

private const val MIN_ZOOM_SCALE = 1f
private const val DOUBLE_TAP_ZOOM_SCALE = 2.5f
private const val MAX_ZOOM_SCALE = 4f
private const val MAX_VIEWER_BITMAP_DIMENSION = 2048
private const val PREVIEW_DIM_ALPHA = 0.25f
private const val DRAG_DISMISS_THRESHOLD_DP = 140
private const val DRAG_BACKDROP_FADE_RANGE_PX = 700f
private const val DRAG_SCALE_DAMPING_PX = 2400f
private const val DRAG_HIDE_CONTROLS_THRESHOLD_PX = 12f
private const val SHA256_PREVIEW_CHARS = 16
private const val BYTES_PER_KB = 1024.0
private const val BYTES_PER_MB = BYTES_PER_KB * BYTES_PER_KB
private val VIEWER_DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern(
    "MMM d, yyyy · h:mm a",
    Locale.getDefault()
)

/**
 * Full-screen Hilt-connected media viewer with swipe, zoom, video playback, and metadata sheet.
 */
@Composable
public fun MediaViewerRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MediaViewerViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pendingApi29RetryUri by remember { mutableStateOf<String?>(null) }
    val deleteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val api29Uri = pendingApi29RetryUri
        pendingApi29RetryUri = null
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
                    pendingApi29RetryUri = uriStr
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
                val intentSender = MediaStore.createDeleteRequest(
                    context.contentResolver,
                    uris.map(Uri::parse)
                ).intentSender
                onLaunchIntentSender(intentSender)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun MediaViewerScreen(
    uiState: MediaViewerUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onEnsureCloudThumbnail: (String) -> Unit = {},
    onEnsureCloudOriginal: (String) -> Unit = {},
    onRetryCloudOriginal: (String) -> Unit = {},
    onRestoreToDevice: (String) -> Unit = {},
    onBackupItem: (String) -> Unit = {},
    onFreeUpItem: (String) -> Unit = {}
) {
    var showControls by remember { mutableStateOf(true) }
    var showInfoSheet by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        when {
            uiState.isLoading -> Box(
                modifier = Modifier.fillMaxSize().background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = PhotxTheme.colorScheme.primary)
            }

            uiState.items.isEmpty() -> PhotxEmptyState(
                title = "Media unavailable",
                message = "The selected item could not be found in the local gallery index.",
                primaryActionLabel = "Back",
                onPrimaryAction = onBack,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .align(Alignment.Center)
            )

            else -> ViewerPagerContent(
                uiState = uiState,
                showControls = showControls,
                showInfoSheet = showInfoSheet,
                onToggleControls = { showControls = !showControls },
                onShowInfoChange = { showInfoSheet = it },
                onEnsureCloudThumbnail = onEnsureCloudThumbnail,
                onEnsureCloudOriginal = onEnsureCloudOriginal,
                onRetryCloudOriginal = onRetryCloudOriginal,
                onRestoreToDevice = onRestoreToDevice,
                onBackupItem = onBackupItem,
                onFreeUpItem = onFreeUpItem,
                onBack = onBack
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ViewerPagerContent(
    uiState: MediaViewerUiState,
    showControls: Boolean,
    showInfoSheet: Boolean,
    onToggleControls: () -> Unit,
    onShowInfoChange: (Boolean) -> Unit,
    onEnsureCloudThumbnail: (String) -> Unit,
    onEnsureCloudOriginal: (String) -> Unit,
    onRetryCloudOriginal: (String) -> Unit,
    onRestoreToDevice: (String) -> Unit,
    onBackupItem: (String) -> Unit,
    onFreeUpItem: (String) -> Unit,
    onBack: () -> Unit
) {
    val items = uiState.items
    val pagerState = rememberPagerState(
        initialPage = uiState.initialIndex.coerceIn(0, items.lastIndex),
        pageCount = { items.size }
    )
    val currentItem = items[pagerState.currentPage]
    val dragOffsetY = remember { Animatable(0f) }
    val dragScope = rememberCoroutineScope()
    val dismissThresholdPx = with(LocalDensity.current) { DRAG_DISMISS_THRESHOLD_DP.dp.toPx() }
    val backdropAlpha = (1f - (abs(dragOffsetY.value) / DRAG_BACKDROP_FADE_RANGE_PX)).coerceIn(0.35f, 1f)
    val dragScale = (1f - (abs(dragOffsetY.value) / DRAG_SCALE_DAMPING_PX)).coerceIn(0.84f, 1f)
    val controlsVisible = showControls && abs(dragOffsetY.value) <= DRAG_HIDE_CONTROLS_THRESHOLD_PX

    LaunchedEffect(currentItem.id, currentItem.syncState, currentItem.mediaType, currentItem.localThumbPath) {
        if (currentItem.syncState == SyncState.CLOUD_ONLY &&
            currentItem.mediaType == MediaType.IMAGE &&
            currentItem.localThumbPath.isNullOrBlank()
        ) {
            onEnsureCloudThumbnail(currentItem.id)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = backdropAlpha))) {
        ViewerDismissiblePager(
            pagerState = pagerState,
            items = items,
            cloudOriginalStates = uiState.cloudOriginalStates,
            dragOffsetY = dragOffsetY.value,
            dragScale = dragScale,
            onDragDelta = { delta -> dragScope.launch { dragOffsetY.snapTo(dragOffsetY.value + delta) } },
            onDragRelease = {
                if (abs(dragOffsetY.value) >= dismissThresholdPx) {
                    onBack()
                } else {
                    dragScope.launch {
                        dragOffsetY.animateTo(
                            0f,
                            spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)
                        )
                    }
                }
            },
            onTap = onToggleControls,
            onRetryCloudOriginal = onRetryCloudOriginal
        )
        ViewerOverlayBars(
            uiState = uiState,
            currentItem = currentItem,
            controlsVisible = controlsVisible,
            showInfoSheet = showInfoSheet,
            onShowInfoChange = onShowInfoChange,
            onBackupItem = onBackupItem,
            onFreeUpItem = onFreeUpItem,
            onEnsureCloudOriginal = onEnsureCloudOriginal,
            onRestoreToDevice = onRestoreToDevice,
            onBack = onBack
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BoxScope.ViewerOverlayBars(
    uiState: MediaViewerUiState,
    currentItem: GalleryMediaItem,
    controlsVisible: Boolean,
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
    AnimatedVisibility(
        visible = controlsVisible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.TopCenter)
    ) { ViewerTopBar(item = currentItem, onBack = onBack, onOpenInfo = { onShowInfoChange(true) }) }
    AnimatedVisibility(
        visible = controlsVisible,
        enter = fadeIn(),
        exit = fadeOut(),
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
            onRestoreToDevice = { onRestoreToDevice(currentItem.id) }
        )
    }
    if (showInfoSheet) {
        ModalBottomSheet(
            onDismissRequest = { onShowInfoChange(false) },
            containerColor = PhotxTheme.colorScheme.surface
        ) { MetadataInfoSheet(item = currentItem) }
    }
}

@Composable
private fun ViewerDismissiblePager(
    pagerState: androidx.compose.foundation.pager.PagerState,
    items: List<GalleryMediaItem>,
    cloudOriginalStates: Map<String, CloudOriginalUiState>,
    dragOffsetY: Float,
    dragScale: Float,
    onDragDelta: (Float) -> Unit,
    onDragRelease: () -> Unit,
    onTap: () -> Unit,
    onRetryCloudOriginal: (String) -> Unit
) {
    val currentId = items[pagerState.currentPage].id
    val dragModifier = if (dragOffsetY != 0f) {
        Modifier.graphicsLayer {
            translationY = dragOffsetY
            scaleX = dragScale
            scaleY = dragScale
        }
    } else {
        Modifier
    }
    HorizontalPager(
        state = pagerState,
        beyondViewportPageCount = 1,
        modifier = Modifier
            .fillMaxSize()
            .then(dragModifier)
            .verticalDragToDismiss(key = currentId, onDelta = onDragDelta, onRelease = onDragRelease)
    ) { page ->
        val pageItem = items[page]
        val pageCloudState = cloudOriginalStates[pageItem.id] ?: CloudOriginalUiState.Idle
        when (pageItem.mediaType) {
            MediaType.IMAGE -> ZoomableImagePage(
                item = pageItem,
                cloudOriginalState = pageCloudState,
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
private fun ZoomableImagePage(
    item: GalleryMediaItem,
    cloudOriginalState: CloudOriginalUiState,
    onTap: () -> Unit,
    onRetry: () -> Unit
) {
    var scale by remember(item.id) { mutableFloatStateOf(MIN_ZOOM_SCALE) }
    var offset by remember(item.id) { mutableStateOf(Offset.Zero) }
    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val updatedScale = (scale * zoomChange).coerceIn(MIN_ZOOM_SCALE, MAX_ZOOM_SCALE)
        scale = updatedScale
        offset = if (updatedScale > MIN_ZOOM_SCALE) offset + panChange else Offset.Zero
    }
    val verifiedOriginalModel = resolveVerifiedViewerModel(item, cloudOriginalState)
    var decodeState by remember(item.id, verifiedOriginalModel) {
        mutableStateOf<ImageDecodeState>(
            if (verifiedOriginalModel != null) ImageDecodeState.Loading else ImageDecodeState.Idle
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(item.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        if (verifiedOriginalModel != null && decodeState is ImageDecodeState.Success) {
                            scale = if (scale > MIN_ZOOM_SCALE) MIN_ZOOM_SCALE else DOUBLE_TAP_ZOOM_SCALE
                            if (scale == MIN_ZOOM_SCALE) offset = Offset.Zero
                        }
                    }
                )
            }
            .transformable(state = transformState, canPan = { scale > MIN_ZOOM_SCALE }),
        contentAlignment = Alignment.Center
    ) {
        ZoomableImageContent(
            item = item,
            verifiedOriginalModel = verifiedOriginalModel,
            cloudOriginalState = cloudOriginalState,
            decodeState = decodeState,
            scale = scale,
            offset = offset,
            onDecodeStateChange = { decodeState = it },
            onRetry = onRetry
        )
    }
}

private fun resolveVerifiedViewerModel(item: GalleryMediaItem, cloudOriginalState: CloudOriginalUiState): Any? {
    val localUriModel = item.localUri?.let(Uri::parse)
    return when {
        localUriModel != null -> localUriModel

        item.syncState != SyncState.CLOUD_ONLY ->
            item.localThumbPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }

        cloudOriginalState is CloudOriginalUiState.Ready ->
            File(cloudOriginalState.cachedFilePath).takeIf { it.isFile && it.length() > 0L }

        else -> null
    }
}

@Composable
private fun ZoomableImageContent(
    item: GalleryMediaItem,
    verifiedOriginalModel: Any?,
    cloudOriginalState: CloudOriginalUiState,
    decodeState: ImageDecodeState,
    scale: Float,
    offset: Offset,
    onDecodeStateChange: (ImageDecodeState) -> Unit,
    onRetry: () -> Unit
) {
    val thumbFile = item.localThumbPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
    if (verifiedOriginalModel == null) {
        if (cloudOriginalState is CloudOriginalUiState.Idle && thumbFile != null) {
            ZoomableAsyncImage(
                model = thumbFile,
                contentDescription = item.fileName,
                scale = scale,
                offset = offset,
                onLoading = {},
                onSuccess = { onDecodeStateChange(ImageDecodeState.Success) },
                onError = {}
            )
            return
        }
        val effectiveState = if (cloudOriginalState is CloudOriginalUiState.Ready) {
            CloudOriginalUiState.Failed("Cached original file is unavailable.", isIntegrityError = false)
        } else {
            cloudOriginalState
        }
        CloudPreviewPlaceholder(item.localThumbPath, effectiveState, onRetry)
        return
    }
    if (decodeState is ImageDecodeState.Loading && thumbFile != null) {
        ZoomableAsyncImage(
            model = thumbFile,
            contentDescription = item.fileName,
            scale = scale,
            offset = offset,
            onLoading = {},
            onSuccess = {},
            onError = {}
        )
    }
    ZoomableAsyncImage(
        model = verifiedOriginalModel,
        contentDescription = item.fileName,
        scale = scale,
        offset = offset,
        onLoading = { onDecodeStateChange(ImageDecodeState.Loading) },
        onSuccess = { onDecodeStateChange(ImageDecodeState.Success) },
        onError = { msg -> onDecodeStateChange(ImageDecodeState.Failed(msg)) }
    )
    if (decodeState is ImageDecodeState.Failed) {
        DecodeErrorOverlay(message = decodeState.message, onRetry = onRetry)
    }
}

private sealed interface ImageDecodeState {
    data object Idle : ImageDecodeState
    data object Loading : ImageDecodeState
    data object Success : ImageDecodeState
    data class Failed(val message: String) : ImageDecodeState
}

@Composable
private fun ZoomableAsyncImage(
    model: Any,
    contentDescription: String,
    scale: Float,
    offset: Offset,
    onLoading: () -> Unit,
    onSuccess: () -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val request = remember(context, model) {
        ImageRequest.Builder(context)
            .data(model)
            .size(MAX_VIEWER_BITMAP_DIMENSION)
            .precision(Precision.INEXACT)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        onLoading = { onLoading() },
        onSuccess = { onSuccess() },
        onError = { result ->
            onError(result.result.throwable.message ?: "Unable to decode image.")
        },
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer(
                scaleX = scale,
                scaleY = scale,
                translationX = offset.x,
                translationY = offset.y
            )
    )
}

@Composable
private fun DecodeErrorOverlay(message: String, onRetry: () -> Unit) {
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
            Button(onClick = onRetry, shape = CircleShape) {
                Text(text = "Retry")
            }
        }
    }
}

@Composable
private fun CloudPreviewPlaceholder(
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
                    Button(onClick = onRetry, shape = CircleShape) {
                        Text(text = "Retry")
                    }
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
private fun ViewerTopBar(item: GalleryMediaItem, onBack: () -> Unit, onOpenInfo: () -> Unit) {
    val glass = PhotxTheme.glass
    val spacing = PhotxTheme.spacing
    val formattedDate = remember(item.takenAt) {
        VIEWER_DATE_FORMATTER.format(Instant.ofEpochMilli(item.takenAt).atZone(ZoneId.systemDefault()))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(glass.scrimContainer)
            .statusBarsPadding()
            .padding(horizontal = spacing.xs, vertical = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                tint = glass.onScrim
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
            Text(text = formattedDate, style = PhotxTheme.typography.titleSmall, color = glass.onScrim)
            Spacer(modifier = Modifier.height(spacing.xxs))
            PhotxSyncStatusBadge(
                syncState = item.syncState,
                displayMode = PhotxBadgeDisplayMode.ALL,
                showLabel = true
            )
        }
        IconButton(onClick = onOpenInfo) {
            Icon(
                imageVector = Icons.Rounded.Info,
                contentDescription = "Media info",
                tint = glass.onScrim
            )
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
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.lg, vertical = spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm)
    ) {
        Text(text = item.fileName, style = PhotxTheme.typography.titleLarge, color = colors.onSurface)
        MetadataRow(label = "Type", value = item.mimeType)
        MetadataRow(label = "Resolution", value = "${item.width} × ${item.height}")
        MetadataRow(label = "Size", value = formatBytes(item.sizeBytes))
        MetadataRow(label = "Sync State", value = item.syncState.name)
        MetadataRow(
            label = "SHA-256",
            value = item.sha256?.take(SHA256_PREVIEW_CHARS)?.plus("…") ?: "Pending Phase 3"
        )
        Spacer(modifier = Modifier.height(spacing.md))
    }
}

@Composable
private fun MetadataRow(label: String, value: String) {
    val colors = PhotxTheme.colorScheme
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(text = label, style = PhotxTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        Text(text = value, style = PhotxTheme.typography.bodyMedium, color = colors.onSurface)
    }
}

internal fun formatBytes(bytes: Long): String = when {
    bytes >= BYTES_PER_MB -> String.format(Locale.US, "%.2f MB", bytes / BYTES_PER_MB)
    bytes >= BYTES_PER_KB -> String.format(Locale.US, "%.1f KB", bytes / BYTES_PER_KB)
    else -> "$bytes B"
}
