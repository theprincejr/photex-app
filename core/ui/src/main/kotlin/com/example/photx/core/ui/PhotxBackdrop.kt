package com.example.photx.core.ui

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

private val BACKDROP_BLUR_RADIUS = 24.dp

/**
 * Live blur needs `RenderEffect` (API 31). API 31 itself is left out because there a blurred layer
 * is not redrawn when the content under it scrolls, which would leave a frozen image in the bar.
 */
internal val isBackdropBlurSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2

/**
 * Holds the content drawn by a [photxBackdropSource] so that a bar floating above it can show it blurred.
 */
@Stable
public class PhotxBackdropState internal constructor(internal val layer: GraphicsLayer) {
    internal var sourcePosition by mutableStateOf(Offset.Zero)
}

@Composable
public fun rememberPhotxBackdropState(): PhotxBackdropState {
    val layer = rememberGraphicsLayer()
    return remember(layer) { PhotxBackdropState(layer) }
}

/**
 * Marks the content that bars using [photxBackdropBlur] with the same [state] will blur.
 */
public fun Modifier.photxBackdropSource(state: PhotxBackdropState, enabled: Boolean = true): Modifier =
    if (!enabled || !isBackdropBlurSupported) {
        this
    } else {
        this
            .onGloballyPositioned { state.sourcePosition = it.positionInRoot() }
            .drawWithContent {
                state.layer.record { this@drawWithContent.drawContent() }
                drawLayer(state.layer)
            }
    }

/**
 * Fills [shape] with a frosted-glass view of [state]'s content, covered by [tint] for legibility.
 * Devices that cannot blur get the flat [fallback] colour instead.
 */
public fun Modifier.photxBackdropBlur(
    state: PhotxBackdropState?,
    shape: Shape,
    tint: Color,
    fallback: Color
): Modifier = composed {
    if (state == null || !isBackdropBlurSupported) {
        return@composed clip(shape).drawBehind { drawRect(fallback) }
    }
    val blurLayer = rememberGraphicsLayer()
    val radiusPx = with(LocalDensity.current) { BACKDROP_BLUR_RADIUS.toPx() }
    remember(blurLayer, radiusPx) {
        blurLayer.renderEffect = BlurEffect(radiusPx, radiusPx, TileMode.Clamp)
        blurLayer.clip = true
        blurLayer
    }
    var position by remember { mutableStateOf(Offset.Zero) }
    this
        .onGloballyPositioned { position = it.positionInRoot() }
        .clip(shape)
        .drawBehind {
            if (state.layer.size != IntSize.Zero) {
                val offset = state.sourcePosition - position
                blurLayer.record {
                    translate(offset.x, offset.y) { drawLayer(state.layer) }
                }
                drawLayer(blurLayer)
            }
            drawRect(tint)
        }
}
