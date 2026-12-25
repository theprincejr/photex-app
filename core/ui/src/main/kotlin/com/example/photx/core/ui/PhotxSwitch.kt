package com.example.photx.core.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.photx.core.designsystem.PhotxMotion
import com.example.photx.core.designsystem.PhotxTheme
import kotlin.math.roundToInt

private val TRACK_WIDTH = 51.dp
private val TRACK_HEIGHT = 31.dp
private val THUMB_MARGIN = 2.dp
private val THUMB_SIZE = 27.dp
private val THUMB_SHADOW = 2.dp
private const val OFF_TRACK_ALPHA = 0.45f

/**
 * On/off switch with a white knob that springs across a filled track.
 *
 * @param contentDescription what the switch controls, read out by screen readers.
 */
@Composable
public fun PhotxSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val offTrack = PhotxTheme.colorScheme.outline.copy(alpha = OFF_TRACK_ALPHA)
    val trackColor by animateColorAsState(
        targetValue = if (checked) PhotxTheme.syncColors.ctaContainer else offTrack,
        label = "switchTrack"
    )
    val position by animateFloatAsState(if (checked) 1f else 0f, PhotxMotion.snappy, label = "switchThumb")

    Box(
        modifier = modifier
            .toggleable(
                value = checked,
                role = Role.Switch,
                interactionSource = null,
                indication = null,
                onValueChange = {
                    haptics.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                    onCheckedChange(it)
                }
            )
            .semantics { this.contentDescription = contentDescription }
            .minimumInteractiveComponentSize()
            .size(width = TRACK_WIDTH, height = TRACK_HEIGHT)
            .background(trackColor, CircleShape)
            .padding(THUMB_MARGIN),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset {
                    val travel = TRACK_WIDTH - THUMB_SIZE - THUMB_MARGIN * 2
                    IntOffset(x = (travel.toPx() * position).roundToInt(), y = 0)
                }
                .size(THUMB_SIZE)
                .shadow(THUMB_SHADOW, CircleShape)
                .background(Color.White, CircleShape)
        )
    }
}
