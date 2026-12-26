package com.example.photx.core.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val PRESS_IN_MS = 90
private const val MAX_SHRINK_FRACTION = 0.08f
private val SHRINK_DISTANCE = 10.dp
private val FOCUS_OVERLAY = Color.Gray.copy(alpha = 0.2f)

/**
 * Touch feedback that shrinks the pressed element slightly and springs it back, replacing the
 * Material ripple. Keyboard focus is shown with a soft overlay so it stays visible.
 */
public object PhotxPressIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressNode(interactionSource)

    override fun hashCode(): Int = -1

    override fun equals(other: Any?): Boolean = other === this
}

/** Scale for an element [widthPx] wide, so large cards and small buttons shrink by a similar distance. */
internal fun pressedScale(widthPx: Float, shrinkPx: Float): Float =
    if (widthPx <= 0f) 1f else 1f - (shrinkPx / widthPx).coerceAtMost(MAX_SHRINK_FRACTION)

private class PressNode(private val interactionSource: InteractionSource) :
    Modifier.Node(),
    DrawModifierNode {
    private val pressProgress = Animatable(0f)
    private var isFocused = false

    override fun onAttach() {
        coroutineScope.launch {
            var pressIn: Job? = null
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press ->
                        pressIn = launch { pressProgress.animateTo(1f, tween(PRESS_IN_MS)) }

                    is PressInteraction.Release -> {
                        // Let a quick tap finish shrinking first, otherwise it shows no feedback.
                        val pending = pressIn
                        launch {
                            pending?.join()
                            pressProgress.animateTo(0f, PhotxMotion.snappy)
                        }
                    }

                    is PressInteraction.Cancel -> launch { pressProgress.animateTo(0f, PhotxMotion.snappy) }

                    is FocusInteraction.Focus -> updateFocus(true)

                    is FocusInteraction.Unfocus -> updateFocus(false)
                }
            }
        }
    }

    private fun updateFocus(focused: Boolean) {
        isFocused = focused
        invalidateDraw()
    }

    override fun ContentDrawScope.draw() {
        val pressed = pressedScale(widthPx = size.width, shrinkPx = SHRINK_DISTANCE.toPx())
        scale(1f - (1f - pressed) * pressProgress.value) {
            this@draw.drawContent()
        }
        if (isFocused) {
            drawRect(FOCUS_OVERLAY)
        }
    }
}
