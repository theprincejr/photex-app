package com.example.photx.core.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed

/**
 * Provides the active [SharedTransitionScope] for hero media transitions when hosted inside a
 * `SharedTransitionLayout`.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
public val LocalPhotxSharedTransitionScope: ProvidableCompositionLocal<SharedTransitionScope?> =
    compositionLocalOf { null }

/**
 * Provides the active [AnimatedVisibilityScope] (for example a Navigation `NavBackStackEntry` scope)
 * paired with [LocalPhotxSharedTransitionScope].
 */
public val LocalPhotxAnimatedVisibilityScope: ProvidableCompositionLocal<AnimatedVisibilityScope?> =
    compositionLocalOf { null }

/**
 * Attaches an iOS Photos-style spring hero shared-element transition for [mediaId] when both
 * [LocalPhotxSharedTransitionScope] and [LocalPhotxAnimatedVisibilityScope] are present.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
public fun Modifier.photxSharedMediaElement(mediaId: String): Modifier = composed {
    val sharedScope = LocalPhotxSharedTransitionScope.current
    val animatedScope = LocalPhotxAnimatedVisibilityScope.current
    if (sharedScope != null && animatedScope != null) {
        with(sharedScope) {
            sharedElement(
                sharedContentState = rememberSharedContentState(key = "photx_media_$mediaId"),
                animatedVisibilityScope = animatedScope,
                boundsTransform = { _, _ ->
                    spring(
                        dampingRatio = 0.85f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                }
            )
        }
    } else {
        this
    }
}
