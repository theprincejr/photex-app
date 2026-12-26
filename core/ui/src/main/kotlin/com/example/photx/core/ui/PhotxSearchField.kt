package com.example.photx.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.photx.core.designsystem.PhotxTheme

private val FIELD_MIN_HEIGHT = 48.dp
private val FIELD_CORNER_RADIUS = 12.dp
private val FIELD_ICON_SIZE = 20.dp

/**
 * Soft filled search field with a leading magnifier and a clear button once there is text.
 */
@Composable
public fun PhotxSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = PhotxTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = modifier.fillMaxWidth(),
        decorationBox = { textField ->
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(FIELD_CORNER_RADIUS))
                    .background(colors.surfaceContainer)
                    .heightIn(min = FIELD_MIN_HEIGHT)
                    .padding(start = spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.padding(end = spacing.sm).size(FIELD_ICON_SIZE)
                )
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = PhotxTheme.typography.bodyLarge,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    textField()
                }
                if (query.isNotEmpty()) {
                    PhotxIconAction(
                        icon = Icons.Rounded.Cancel,
                        contentDescription = "Clear search",
                        onClick = { onQueryChange("") },
                        tint = colors.onSurfaceVariant,
                        iconSize = FIELD_ICON_SIZE
                    )
                }
            }
        }
    )
}
