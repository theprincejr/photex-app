package com.example.photx.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.photx.core.designsystem.PhotxTheme

private val GRABBER_WIDTH = 36.dp
private val GRABBER_HEIGHT = 5.dp

/**
 * Sheet that slides up from the bottom with a small grabber and can be dragged down to close.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun PhotxBottomSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
    val radius = PhotxTheme.radii.sheet
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = radius, topEnd = radius),
        containerColor = colors.background,
        contentColor = colors.onBackground,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = spacing.sm)
                    .size(width = GRABBER_WIDTH, height = GRABBER_HEIGHT)
                    .background(colors.outline, CircleShape)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = spacing.md, end = spacing.md, bottom = spacing.lg),
            content = content
        )
    }
}
