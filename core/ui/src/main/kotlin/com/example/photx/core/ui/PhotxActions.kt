package com.example.photx.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.photx.core.designsystem.PhotxTheme

private const val DISABLED_ALPHA = 0.4f
private val MIN_TOUCH_SIZE = 48.dp
private val ACTION_ICON_SIZE = 22.dp
private val BACK_ICON_SIZE = 34.dp
private val PILL_BUTTON_HORIZONTAL_PADDING = 20.dp
private val PILL_BUTTON_VERTICAL_PADDING = 12.dp

/**
 * Borderless text button for top bars and banners.
 */
@Composable
public fun PhotxTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = PhotxTheme.colorScheme.primary
) {
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = MIN_TOUCH_SIZE, minHeight = MIN_TOUCH_SIZE)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = PhotxTheme.spacing.sm),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, style = PhotxTheme.typography.labelLarge, color = color, maxLines = 1)
    }
}

/**
 * Icon-only button for top bars.
 */
@Composable
public fun PhotxIconAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = PhotxTheme.colorScheme.primary,
    iconSize: Dp = ACTION_ICON_SIZE
) {
    Box(
        modifier = modifier
            .size(MIN_TOUCH_SIZE)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
    }
}

/**
 * Chevron that returns to the previous screen.
 */
@Composable
public fun PhotxBackAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "Back",
    tint: Color = PhotxTheme.colorScheme.primary
) {
    PhotxIconAction(
        icon = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
        contentDescription = contentDescription,
        onClick = onClick,
        modifier = modifier,
        tint = tint,
        iconSize = BACK_ICON_SIZE
    )
}

/**
 * Filled pill button for a card's main action.
 */
@Composable
public fun PhotxPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = PhotxTheme.syncColors.ctaContainer,
    contentColor: Color = PhotxTheme.syncColors.onCtaContainer
) {
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = MIN_TOUCH_SIZE)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .clip(CircleShape)
            .background(containerColor)
            .padding(horizontal = PILL_BUTTON_HORIZONTAL_PADDING, vertical = PILL_BUTTON_VERTICAL_PADDING),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, style = PhotxTheme.typography.labelLarge, color = contentColor)
    }
}
