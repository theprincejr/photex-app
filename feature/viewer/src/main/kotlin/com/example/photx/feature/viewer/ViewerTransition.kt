package com.example.photx.feature.viewer

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.util.lerp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.example.photx.core.designsystem.PhotxMotion
import com.example.photx.core.ui.PhotxMediaOrigins
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.withTimeoutOrNull

private const val DRAG_BACKDROP_FADE_RANGE_PX = 700f
private const val DRAG_SCALE_DAMPING_PX = 2400f
private const val DRAG_HIDE_CONTROLS_THRESHOLD_PX = 12f
private const val MIN_DRAG_SCALE = 0.84f
private const val MIN_DRAG_BACKDROP_ALPHA = 0.35f
private const val NO_TILE_SCALE = 0.85f
private const val THUMBNAIL_WAIT_MS = 120L
private const val THUMBNAIL_SIZE_PX = 320

/**
 * Drives the viewer growing out of the tapped grid tile, following the finger while it is dragged
 * away, and shrinking back into the tile.
 *
 * Moving values are only read while drawing, so a frame of the animation never recomposes anything.
 */
@Stable
internal class ViewerTransition(private val origins: PhotxMediaOrigins?, startsOpen: Boolean) {
    /** 0 when the photo sits in its grid tile, 1 when it fills the screen. */
    private val progress = Animatable(if (startsOpen) 1f else 0f)
    private val drag = Animatable(0f)
    private var tile by mutableStateOf<Rect?>(null)
    private var aspectRatio by mutableStateOf(1f)

    /** True once the photo has arrived, which is when the pager and the bars are worth building. */
    var isOpen by mutableStateOf(startsOpen)
        private set

    var isClosing by mutableStateOf(false)
        private set

    val isDragging by derivedStateOf { abs(drag.value) > DRAG_HIDE_CONTROLS_THRESHOLD_PX }

    val dragDistance: Float get() = abs(drag.value)

    suspend fun open(mediaId: String, fallbackAspectRatio: Float?) {
        locate(mediaId, fallbackAspectRatio)
        origins?.hiddenMediaId = mediaId
        progress.animateTo(1f, PhotxMotion.zoom)
        isOpen = true
    }

    /** Animates back to the tile of [mediaId], or fades away if that tile is not on screen. */
    suspend fun close(mediaId: String?, fallbackAspectRatio: Float?) {
        isClosing = true
        if (origins == null) return
        if (mediaId != null) locate(mediaId, fallbackAspectRatio)
        progress.animateTo(0f, PhotxMotion.zoom)
        origins.hiddenMediaId = null
    }

    suspend fun dragBy(delta: Float) {
        if (!isClosing) drag.snapTo(drag.value + delta)
    }

    suspend fun cancelDrag() {
        drag.animateTo(0f, PhotxMotion.snappy)
    }

    fun hideTileOf(mediaId: String) {
        if (isOpen && !isClosing) origins?.hiddenMediaId = mediaId
    }

    fun showAllTiles() {
        origins?.hiddenMediaId = null
    }

    private fun locate(mediaId: String, fallbackAspectRatio: Float?) {
        tile = origins?.boundsOf(mediaId)
        aspectRatio = origins?.aspectRatioOf(mediaId) ?: fallbackAspectRatio ?: 1f
    }

    fun backdropAlpha(): Float =
        progress.value * (1f - dragDistance / DRAG_BACKDROP_FADE_RANGE_PX).coerceIn(MIN_DRAG_BACKDROP_ALPHA, 1f)

    /** Places a full-screen layer holding a fitted photo between its tile and the whole screen. */
    fun GraphicsLayerScope.applyPhotoTransform() {
        val fraction = progress.value
        val dragScale = (1f - dragDistance / DRAG_SCALE_DAMPING_PX).coerceIn(MIN_DRAG_SCALE, 1f)
        val target = tile
        if (target == null || size.minDimension <= 0f) {
            val scale = dragScale * lerp(NO_TILE_SCALE, 1f, fraction)
            scaleX = scale
            scaleY = scale
            translationY = drag.value
            alpha = fraction
            return
        }
        val photo = fittedPhotoSize(size, aspectRatio)
        // The tile crops the photo to fill it, so the shorter side is the one that lines up.
        val tileScale = maxOf(target.width / photo.width, target.height / photo.height)
        val scale = lerp(tileScale, dragScale, fraction)
        scaleX = scale
        scaleY = scale
        translationX = lerp(target.center.x - size.width / 2, 0f, fraction)
        translationY = lerp(target.center.y - size.height / 2, drag.value, fraction)
        if (fraction < 1f) {
            clip = true
            shape = CenteredRectShape(
                Size(
                    width = lerp(target.width / tileScale, size.width, fraction),
                    height = lerp(target.height / tileScale, size.height, fraction)
                )
            )
        }
    }
}

internal fun fittedPhotoSize(container: Size, aspectRatio: Float): Size =
    if (container.width / container.height > aspectRatio) {
        Size(container.height * aspectRatio, container.height)
    } else {
        Size(container.width, container.width / aspectRatio)
    }

private data class CenteredRectShape(private val visible: Size) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val left = (size.width - visible.width) / 2
        val top = (size.height - visible.height) / 2
        return Outline.Rectangle(Rect(left, top, left + visible.width, top + visible.height))
    }
}

@Composable
internal fun rememberViewerTransition(origins: PhotxMediaOrigins?): ViewerTransition {
    // After a rotation the viewer is already open and should not fly in again.
    var hasOpened by rememberSaveable { mutableStateOf(origins == null) }
    val transition = remember(origins) { ViewerTransition(origins, startsOpen = hasOpened) }
    LaunchedEffect(transition.isOpen) {
        if (transition.isOpen) hasOpened = true
    }
    return transition
}

internal fun Modifier.viewerBackdrop(transition: ViewerTransition): Modifier =
    drawBehind { drawRect(Color.Black, alpha = transition.backdropAlpha()) }

internal fun Modifier.viewerPhotoTransform(transition: ViewerTransition): Modifier =
    graphicsLayer { with(transition) { applyPhotoTransform() } }

/** The grid's own thumbnail, already in memory, standing in for the photo while the viewer opens. */
@Composable
internal fun ViewerHeroImage(thumbnailPath: String?, onReady: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val request = remember(context, thumbnailPath) {
        thumbnailPath?.let { ImageRequest.Builder(context).data(File(it)).size(THUMBNAIL_SIZE_PX).build() }
    }
    if (request == null) {
        LaunchedEffect(Unit) { onReady() }
        return
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Fit,
        onSuccess = { onReady() },
        onError = { onReady() },
        modifier = modifier.fillMaxSize()
    )
}

/** Opens the viewer as soon as its first image can be drawn, or shortly after if it never can. */
@Composable
internal fun OpenViewerEffect(transition: ViewerTransition, mediaId: String, isHeroReady: suspend () -> Unit) {
    LaunchedEffect(transition) {
        if (transition.isOpen) return@LaunchedEffect
        withTimeoutOrNull(THUMBNAIL_WAIT_MS) { isHeroReady() }
        transition.open(mediaId, fallbackAspectRatio = null)
    }
}
