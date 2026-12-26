package com.example.photx.feature.viewer

import android.content.Context
import android.net.Uri
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Precision
import com.example.photx.core.designsystem.PhotxMotion
import com.example.photx.core.domain.gallery.GalleryMediaItem
import com.example.photx.core.model.SyncState
import java.io.File
import kotlinx.coroutines.launch

private const val MIN_ZOOM_SCALE = 1f
private const val DOUBLE_TAP_ZOOM_SCALE = 2.5f
private const val MAX_ZOOM_SCALE = 4f
private const val MAX_VIEWER_BITMAP_DIMENSION = 2048

/** How far a photo is zoomed in and moved. Read only while drawing, so pinching never recomposes. */
@Stable
internal class PhotoZoomState {
    private var scale by mutableFloatStateOf(MIN_ZOOM_SCALE)
    private var offset by mutableStateOf(Offset.Zero)
    var viewport: Size = Size.Zero

    val isZoomed: Boolean get() = scale > MIN_ZOOM_SCALE

    fun transformBy(zoomChange: Float, panChange: Offset) {
        scale = (scale * zoomChange).coerceIn(MIN_ZOOM_SCALE, MAX_ZOOM_SCALE)
        offset = (offset + panChange).keptInside(scale)
    }

    /** Zooms in on [position], or back out if already zoomed. */
    suspend fun toggle(position: Offset) {
        val center = Offset(viewport.width / 2, viewport.height / 2)
        if (isZoomed) {
            reset()
        } else {
            animateTo(DOUBLE_TAP_ZOOM_SCALE, (center - position) * (DOUBLE_TAP_ZOOM_SCALE - 1f))
        }
    }

    suspend fun reset() {
        if (isZoomed) animateTo(MIN_ZOOM_SCALE, Offset.Zero)
    }

    private suspend fun animateTo(targetScale: Float, targetOffset: Offset) {
        val startScale = scale
        val startOffset = offset
        val endOffset = targetOffset.keptInside(targetScale)
        animate(initialValue = 0f, targetValue = 1f, animationSpec = PhotxMotion.zoom) { fraction, _ ->
            scale = lerp(startScale, targetScale, fraction)
            offset = lerp(startOffset, endOffset, fraction)
        }
    }

    /** Stops the photo being dragged off the screen. */
    private fun Offset.keptInside(atScale: Float): Offset {
        val maxX = viewport.width * (atScale - 1f) / 2
        val maxY = viewport.height * (atScale - 1f) / 2
        return Offset(x.coerceIn(-maxX, maxX), y.coerceIn(-maxY, maxY))
    }

    fun GraphicsLayerScope.applyZoom() {
        scaleX = scale
        scaleY = scale
        translationX = offset.x
        translationY = offset.y
    }
}

@Composable
internal fun ZoomableImagePage(
    item: GalleryMediaItem,
    cloudOriginalState: CloudOriginalUiState,
    isClosing: Boolean,
    onTap: () -> Unit,
    onRetry: () -> Unit
) {
    val zoom = remember(item.id) { PhotoZoomState() }
    val scope = rememberCoroutineScope()
    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        zoom.transformBy(zoomChange, panChange)
    }
    val verifiedOriginalModel = remember(item, cloudOriginalState) {
        resolveVerifiedViewerModel(item, cloudOriginalState)
    }
    var decodeState by remember(item.id, verifiedOriginalModel) {
        mutableStateOf<ImageDecodeState>(
            if (verifiedOriginalModel != null) ImageDecodeState.Loading else ImageDecodeState.Idle
        )
    }
    LaunchedEffect(isClosing) {
        if (isClosing) zoom.reset()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { zoom.viewport = it.toSize() }
            .pointerInput(item.id, verifiedOriginalModel) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { position ->
                        if (verifiedOriginalModel != null && decodeState is ImageDecodeState.Success) {
                            scope.launch { zoom.toggle(position) }
                        }
                    }
                )
            }
            .transformable(state = transformState, canPan = { zoom.isZoomed }),
        contentAlignment = Alignment.Center
    ) {
        ZoomableImageContent(
            item = item,
            verifiedOriginalModel = verifiedOriginalModel,
            cloudOriginalState = cloudOriginalState,
            decodeState = decodeState,
            zoom = zoom,
            onDecodeStateChange = { decodeState = it },
            onRetry = onRetry
        )
    }
}

/** The sharpest copy kept in the app itself: the preview saved by Free Up, else the grid thumbnail. */
private fun GalleryMediaItem.bestPreviewFile(): File? =
    listOfNotNull(localPreviewPath, localThumbPath).map(::File).firstOrNull { it.isFile && it.length() > 0L }

internal fun viewerImageRequest(context: Context, model: Any): ImageRequest = ImageRequest.Builder(context)
    .data(model)
    .size(MAX_VIEWER_BITMAP_DIMENSION)
    .precision(Precision.INEXACT)
    .build()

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
    zoom: PhotoZoomState,
    onDecodeStateChange: (ImageDecodeState) -> Unit,
    onRetry: () -> Unit
) {
    val thumbFile = remember(item.localPreviewPath, item.localThumbPath) { item.bestPreviewFile() }
    if (verifiedOriginalModel == null) {
        if (cloudOriginalState is CloudOriginalUiState.Idle && thumbFile != null) {
            ZoomableAsyncImage(
                model = thumbFile,
                contentDescription = item.fileName,
                zoom = zoom,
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
            zoom = zoom,
            onLoading = {},
            onSuccess = {},
            onError = {}
        )
    }
    ZoomableAsyncImage(
        model = verifiedOriginalModel,
        contentDescription = item.fileName,
        zoom = zoom,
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
    zoom: PhotoZoomState,
    onLoading: () -> Unit,
    onSuccess: () -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val request = remember(context, model) { viewerImageRequest(context, model) }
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
            .graphicsLayer { with(zoom) { applyZoom() } }
    )
}
