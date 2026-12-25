package com.example.photx.core.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.photx.core.designsystem.PhotxMotion
import com.example.photx.core.designsystem.PhotxTheme

private val ALERT_WIDTH = 290.dp
private val ACTION_HEIGHT = 48.dp
private val HAIRLINE = 0.5.dp
private const val ENTRY_SCALE = 1.12f

/**
 * Centred alert asking the person to confirm or cancel, with two side-by-side actions.
 */
@Composable
public fun PhotxAlert(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String = "Cancel"
) {
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
    val entry = remember { Animatable(0f) }
    LaunchedEffect(Unit) { entry.animateTo(1f, PhotxMotion.fade) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .graphicsLayer {
                    val scale = ENTRY_SCALE + (1f - ENTRY_SCALE) * entry.value
                    scaleX = scale
                    scaleY = scale
                    alpha = entry.value
                }
                .width(ALERT_WIDTH)
                .clip(RoundedCornerShape(PhotxTheme.radii.banner))
                .background(colors.surfaceContainerHigh)
        ) {
            Column(
                modifier = Modifier.padding(spacing.md),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = title,
                    style = PhotxTheme.typography.titleLarge,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = message,
                    style = PhotxTheme.typography.bodyMedium,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = spacing.xs)
                )
            }
            HorizontalDivider(thickness = HAIRLINE, color = colors.outline)
            Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                AlertAction(dismissLabel, onDismiss, FontWeight.Normal, Modifier.weight(1f))
                VerticalDivider(thickness = HAIRLINE, color = colors.outline)
                AlertAction(confirmLabel, onConfirm, FontWeight.SemiBold, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun AlertAction(label: String, onClick: () -> Unit, weight: FontWeight, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .heightIn(min = ACTION_HEIGHT)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(PhotxTheme.spacing.sm),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = PhotxTheme.typography.bodyLarge.copy(fontWeight = weight),
            color = PhotxTheme.colorScheme.primary,
            textAlign = TextAlign.Center
        )
    }
}
