package com.example.photx.feature.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.photx.core.designsystem.PhotxTheme
import com.example.photx.core.ui.PhotxIconAction
import com.example.photx.core.ui.PhotxTextAction

/** Buttons at the right of the Photos bar: selecting, and a menu for refreshing and the theme. */
@Composable
internal fun PhotosBarActions(
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onRefresh: () -> Unit,
    onEnterSelectionMode: () -> Unit
) {
    var isMenuOpen by remember { mutableStateOf(false) }
    PhotxTextAction(text = "Select", onClick = onEnterSelectionMode)
    Box {
        PhotxIconAction(
            icon = Icons.Rounded.MoreHoriz,
            contentDescription = "More options",
            onClick = { isMenuOpen = true }
        )
        DropdownMenu(
            expanded = isMenuOpen,
            onDismissRequest = { isMenuOpen = false },
            shape = RoundedCornerShape(PhotxTheme.radii.banner),
            containerColor = PhotxTheme.colorScheme.surfaceContainerHigh
        ) {
            PhotosMenuItem(
                label = "Refresh Photos",
                icon = Icons.Rounded.Refresh,
                onClick = {
                    isMenuOpen = false
                    onRefresh()
                }
            )
            PhotosMenuItem(
                label = if (isDarkTheme) "Switch to Light Theme" else "Switch to Dark Theme",
                icon = if (isDarkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                onClick = {
                    isMenuOpen = false
                    onToggleTheme()
                }
            )
        }
    }
}

@Composable
private fun PhotosMenuItem(label: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text = label, style = PhotxTheme.typography.bodyLarge) },
        trailingIcon = { Icon(imageVector = icon, contentDescription = null) },
        onClick = onClick
    )
}
