package com.example.photx.core.designsystem

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.ui.unit.IntOffset
import kotlin.math.PI

private const val PUSH_RESPONSE_SECONDS = 0.38f
private const val SNAPPY_RESPONSE_SECONDS = 0.32f
private const val SNAPPY_DAMPING = 0.82f
private const val ZOOM_RESPONSE_SECONDS = 0.36f
private const val ZOOM_VISIBILITY_THRESHOLD = 0.002f
private const val FADE_RESPONSE_SECONDS = 0.28f

/**
 * Shared spring motion for PhotX, so every screen, tab, and control moves the same way.
 *
 * Springs are described by how long they take to respond, in seconds, and how much they bounce,
 * which is easier to reason about than raw stiffness values.
 */
public object PhotxMotion {
    /** Sliding a screen in or out. Never overshoots, so no gap shows at the screen edge. */
    public val push: FiniteAnimationSpec<IntOffset> = spring(
        dampingRatio = 1f,
        stiffness = stiffnessFor(PUSH_RESPONSE_SECONDS),
        visibilityThreshold = IntOffset.VisibilityThreshold
    )

    /** Fading between tabs, titles, and overlays. */
    public val fade: FiniteAnimationSpec<Float> = spring(
        dampingRatio = 1f,
        stiffness = stiffnessFor(FADE_RESPONSE_SECONDS)
    )

    /** Growing a photo out of the grid, from 0 to 1, and back again. Never overshoots. */
    public val zoom: FiniteAnimationSpec<Float> = spring(
        dampingRatio = 1f,
        stiffness = stiffnessFor(ZOOM_RESPONSE_SECONDS),
        visibilityThreshold = ZOOM_VISIBILITY_THRESHOLD
    )

    /** Moving or resizing a control in response to a touch, with a slight overshoot. */
    public val snappy: FiniteAnimationSpec<Float> = spring(
        dampingRatio = SNAPPY_DAMPING,
        stiffness = stiffnessFor(SNAPPY_RESPONSE_SECONDS)
    )
}

/** Converts a spring's response time into the stiffness Compose expects for a unit mass. */
internal fun stiffnessFor(responseSeconds: Float): Float {
    val angularFrequency = 2 * PI.toFloat() / responseSeconds
    return angularFrequency * angularFrequency
}
