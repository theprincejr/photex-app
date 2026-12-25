package com.example.photx.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.photx.core.designsystem.PhotxTheme

private val ROW_MIN_HEIGHT = 48.dp
private val ROW_VERTICAL_PADDING = 6.dp
private val ICON_TILE_SIZE = 30.dp
private val ICON_TILE_RADIUS = 8.dp
private val ICON_SIZE = 18.dp
private val CHEVRON_SIZE = 22.dp
private val HAIRLINE = 0.5.dp

/** Where a divider starts so that it lines up with the text of a row that has a [PhotxRowIcon]. */
public val PhotxIconRowDividerInset: Dp = 58.dp

/** Small coloured square with a symbol, shown at the start of a [PhotxListRow]. */
@Immutable
public data class PhotxRowIcon(public val symbol: ImageVector, public val container: Color, public val tint: Color)

/**
 * Rounded group of related rows, with an optional [header] above and [footer] note below.
 */
@Composable
public fun PhotxListSection(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    containerColor: Color = PhotxTheme.colorScheme.surface,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
    Column(modifier = modifier.fillMaxWidth()) {
        if (header != null) {
            Text(
                text = header,
                style = PhotxTheme.typography.titleMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier
                    .padding(start = spacing.md, end = spacing.md, bottom = spacing.sm)
                    .semantics { heading() }
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(PhotxTheme.radii.banner))
                .background(containerColor),
            content = content
        )
        if (footer != null) {
            Text(
                text = footer,
                style = PhotxTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(start = spacing.md, end = spacing.md, top = spacing.sm)
            )
        }
    }
}

/**
 * One row of a [PhotxListSection]. With [onClick] the whole row is a button, and [showChevron] marks
 * rows that open another screen.
 */
@Composable
public fun PhotxListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: PhotxRowIcon? = null,
    value: String? = null,
    titleColor: Color = PhotxTheme.colorScheme.onSurface,
    subtitleColor: Color = PhotxTheme.colorScheme.onSurfaceVariant,
    showChevron: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {}
) {
    val spacing = PhotxTheme.spacing
    val secondary = PhotxTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = ROW_MIN_HEIGHT)
            .padding(horizontal = spacing.md, vertical = ROW_VERTICAL_PADDING),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) RowIconTile(icon)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = PhotxTheme.typography.bodyLarge, color = titleColor)
            if (subtitle != null) {
                Text(text = subtitle, style = PhotxTheme.typography.bodyMedium, color = subtitleColor)
            }
        }
        if (value != null) {
            Text(
                text = value,
                style = PhotxTheme.typography.bodyLarge,
                color = secondary,
                modifier = Modifier.padding(start = spacing.sm)
            )
        }
        trailing()
        if (showChevron) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = secondary,
                modifier = Modifier.size(CHEVRON_SIZE)
            )
        }
    }
}

@Composable
private fun RowIconTile(icon: PhotxRowIcon) {
    Box(
        modifier = Modifier
            .padding(end = PhotxTheme.spacing.sm + PhotxTheme.spacing.xs)
            .size(ICON_TILE_SIZE)
            .clip(RoundedCornerShape(ICON_TILE_RADIUS))
            .background(icon.container),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon.symbol,
            contentDescription = null,
            tint = icon.tint,
            modifier = Modifier.size(ICON_SIZE)
        )
    }
}

/** Hairline between two rows, starting at [startInset]. */
@Composable
public fun PhotxListDivider(modifier: Modifier = Modifier, startInset: Dp = PhotxTheme.spacing.md) {
    HorizontalDivider(
        modifier = modifier.padding(start = startInset),
        thickness = HAIRLINE,
        color = PhotxTheme.colorScheme.outlineVariant
    )
}

/** Shape for row [index] of a lazy list, so that rows drawn separately still look like one group. */
public fun groupedRowShape(index: Int, lastIndex: Int, radius: Dp): Shape {
    val top = if (index == 0) radius else 0.dp
    val bottom = if (index == lastIndex) radius else 0.dp
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}
