package com.example.photx.core.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback

private const val ZOOM_IN_STEP = 1.25f
private const val ZOOM_OUT_STEP = 0.8f

/** Columns a photo grid starts with. */
public const val PHOTO_GRID_DEFAULT_COLUMNS: Int = 4

/** Fewest and most columns a photo grid can be pinched to. */
public val PhotoGridColumnRange: IntRange = 3..7

/** Column count after pinching by [zoom] since the last change: spreading fingers shows fewer, larger photos. */
internal fun columnsAfterPinch(columns: Int, zoom: Float): Int = when {
    zoom >= ZOOM_IN_STEP -> columns - 1
    zoom <= ZOOM_OUT_STEP -> columns + 1
    else -> columns
}.coerceIn(PhotoGridColumnRange)

/**
 * Lets two fingers change a photo grid's column count. One-finger scrolling and taps are untouched.
 */
public fun Modifier.photxPinchColumns(columns: Int, onColumnsChange: (Int) -> Unit): Modifier = composed {
    val currentColumns by rememberUpdatedState(columns)
    val currentOnChange by rememberUpdatedState(onColumnsChange)
    val haptics = LocalHapticFeedback.current
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var zoom = 1f
            var isPinching = false
            do {
                // The initial pass sees the pinch before the grid can treat it as a scroll or a tap.
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val hasTwoFingers = event.changes.count { it.pressed } > 1
                isPinching = isPinching || hasTwoFingers
                // Once pinching, the last finger lifting must not scroll the grid or open a photo.
                if (isPinching) event.changes.forEach { it.consume() }
                if (hasTwoFingers) {
                    zoom *= event.calculateZoom()
                    val updated = columnsAfterPinch(currentColumns, zoom)
                    if (updated != currentColumns) {
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        currentOnChange(updated)
                        zoom = 1f
                    }
                }
            } while (event.changes.any { it.pressed })
        }
    }
}
