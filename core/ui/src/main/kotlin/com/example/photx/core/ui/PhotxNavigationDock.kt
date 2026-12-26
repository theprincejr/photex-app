package com.example.photx.core.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.photx.core.designsystem.PhotxMotion
import com.example.photx.core.designsystem.PhotxTheme

private val DOCK_MAX_WIDTH = 348.dp
private val DOCK_BORDER_WIDTH = 0.5.dp
private val DOCK_SHADOW_ELEVATION = 10.dp
private val DOCK_INNER_PADDING = 5.dp
private val DOCK_TAB_VERTICAL_PADDING = 7.dp
private val DOCK_TAB_MIN_HEIGHT = 50.dp
private val DOCK_ICON_SIZE = 22.dp
private val DOCK_ICON_LABEL_GAP = 2.dp
private const val SELECTED_ICON_SCALE = 1.08f
private const val UNSELECTED_ALPHA = 0.8f

/**
 * Primary top-level destinations hosted inside the floating unified pill dock.
 */
public enum class PhotxDockDestination(public val label: String) {
    PHOTOS("Photos"),
    ALBUMS("Albums"),
    BACKUP("Backup"),
    SEARCH("Search")
}

/**
 * Floating frosted-glass tab bar (`Photos · Albums · Backup · Search`).
 *
 * One highlight slides between tabs as the selection changes. Pass the [backdrop] that captures the
 * screens behind the dock to blur them; without it the dock uses its nearly solid colour.
 */
@Composable
public fun PhotxNavigationDock(
    selectedDestination: PhotxDockDestination,
    onSelectDestination: (PhotxDockDestination) -> Unit,
    modifier: Modifier = Modifier,
    backdrop: PhotxBackdropState? = null
) {
    val glass = PhotxTheme.glass
    val spacing = PhotxTheme.spacing
    val haptics = LocalHapticFeedback.current
    val highlightIndex by animateFloatAsState(
        targetValue = selectedDestination.ordinal.toFloat(),
        animationSpec = PhotxMotion.snappy,
        label = "dockHighlight"
    )

    Row(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = spacing.md, vertical = spacing.md)
            .widthIn(max = DOCK_MAX_WIDTH)
            .fillMaxWidth()
            .shadow(elevation = DOCK_SHADOW_ELEVATION, shape = CircleShape)
            .photxBackdropBlur(
                state = backdrop,
                shape = CircleShape,
                tint = glass.dockBlurTint,
                fallback = glass.dockContainer
            )
            .border(width = DOCK_BORDER_WIDTH, color = glass.dockBorder, shape = CircleShape)
            .padding(DOCK_INNER_PADDING)
            .drawBehind {
                val tabSize = Size(size.width / PhotxDockDestination.entries.size, size.height)
                val slot = if (layoutDirection == LayoutDirection.Rtl) {
                    PhotxDockDestination.entries.lastIndex - highlightIndex
                } else {
                    highlightIndex
                }
                drawRoundRect(
                    color = glass.activeTabContainer,
                    topLeft = Offset(x = slot * tabSize.width, y = 0f),
                    size = tabSize,
                    cornerRadius = CornerRadius(tabSize.height / 2)
                )
            }
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PhotxDockDestination.entries.forEach { destination ->
            DockTabItem(
                destination = destination,
                isSelected = destination == selectedDestination,
                onClick = {
                    if (destination != selectedDestination) {
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    }
                    onSelectDestination(destination)
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun DockTabItem(
    destination: PhotxDockDestination,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PhotxTheme.colorScheme
    val unselectedColor = colors.onSurface.copy(alpha = UNSELECTED_ALPHA)
    val iconColor by animateColorAsState(
        targetValue = if (isSelected) colors.primary else unselectedColor,
        label = "dockIconColor"
    )
    val iconScale by animateFloatAsState(
        targetValue = if (isSelected) SELECTED_ICON_SCALE else 1f,
        animationSpec = PhotxMotion.snappy,
        label = "dockIconScale"
    )

    Column(
        modifier = modifier
            .defaultMinSize(minHeight = DOCK_TAB_MIN_HEIGHT)
            .semantics { selected = isSelected }
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(vertical = DOCK_TAB_VERTICAL_PADDING),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = destination.icon(),
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier
                .size(DOCK_ICON_SIZE)
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                }
        )
        Spacer(modifier = Modifier.height(DOCK_ICON_LABEL_GAP))
        Text(
            text = destination.label,
            style = PhotxTheme.typography.labelSmall,
            color = if (isSelected) colors.onSurface else unselectedColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun PhotxDockDestination.icon(): ImageVector = when (this) {
    PhotxDockDestination.PHOTOS -> Icons.Rounded.PhotoLibrary
    PhotxDockDestination.ALBUMS -> Icons.Rounded.Collections
    PhotxDockDestination.BACKUP -> Icons.Rounded.CloudUpload
    PhotxDockDestination.SEARCH -> Icons.Rounded.Search
}
