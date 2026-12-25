package com.example.photx.core.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.photx.core.designsystem.PhotxMotion
import com.example.photx.core.designsystem.PhotxTheme

private val BAR_HEIGHT = 48.dp
private val BAR_FADE_DISTANCE = 12.dp
private val INLINE_TITLE_THRESHOLD = 34.dp
private val HAIRLINE = 0.5.dp

/** Pixels scrolled past the first item, or a very large number once that item is gone. */
public fun LazyListState.scrolledPx(): Int =
    if (firstVisibleItemIndex > 0) Int.MAX_VALUE else firstVisibleItemScrollOffset

/** Pixels scrolled past the first item, or a very large number once that item is gone. */
public fun LazyGridState.scrolledPx(): Int =
    if (firstVisibleItemIndex > 0) Int.MAX_VALUE else firstVisibleItemScrollOffset

/** Adds side margins, and optionally a gap under the bar, to the padding a [PhotxTitleScaffold] provides. */
public fun PaddingValues.withMargins(horizontal: Dp, extraTop: Dp = 0.dp): PaddingValues = PaddingValues(
    start = horizontal,
    top = calculateTopPadding() + extraTop,
    end = horizontal,
    bottom = calculateBottomPadding()
)

/**
 * Screen frame whose content scrolls beneath a frosted top bar.
 *
 * With [largeTitle], the screen puts a [PhotxLargeTitle] at the top of its own scrolling content, and
 * the bar shows a small copy of [title] once the large one has scrolled away. Content must apply the
 * padding it is given as `contentPadding`, so that it can still scroll under the bar.
 *
 * @param scrolledPx how far the content has scrolled, usually from [scrolledPx] on its list state.
 * @param selectionBar replaces the title row while items are being selected.
 */
@Composable
public fun PhotxTitleScaffold(
    title: String,
    scrolledPx: () -> Int,
    modifier: Modifier = Modifier,
    largeTitle: Boolean = true,
    leading: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {},
    selectionBar: (@Composable () -> Unit)? = null,
    belowBar: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit
) {
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
    val backdrop = rememberPhotxBackdropState()
    val navigationInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomPadding = navigationInset + if (largeTitle) spacing.dockBottomClearance else spacing.md

    Scaffold(
        modifier = modifier,
        containerColor = colors.background,
        contentColor = colors.onBackground,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            Box {
                BarBackground(
                    backdrop = backdrop,
                    scrolledPx = scrolledPx,
                    alwaysVisible = selectionBar != null,
                    modifier = Modifier.matchParentSize()
                )
                Column(modifier = Modifier.fillMaxWidth().statusBarsPadding()) {
                    if (selectionBar != null) {
                        selectionBar()
                    } else {
                        TitleRow(
                            title = { InlineTitle(title, largeTitle, scrolledPx) },
                            leading = leading,
                            actions = actions
                        )
                    }
                    belowBar()
                }
            }
        }
    ) { barPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .photxBackdropSource(backdrop)
                .background(colors.background)
        ) {
            content(PaddingValues(top = barPadding.calculateTopPadding(), bottom = bottomPadding))
        }
    }
}

/**
 * Large screen title placed as the first item of a [PhotxTitleScaffold]'s scrolling content.
 */
@Composable
public fun PhotxLargeTitle(title: String, modifier: Modifier = Modifier, startPadding: Dp = PhotxTheme.spacing.md) {
    Text(
        text = title,
        style = PhotxTheme.typography.displaySmall,
        color = PhotxTheme.colorScheme.onBackground,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = startPadding, bottom = PhotxTheme.spacing.sm)
            .semantics { heading() }
    )
}

@Composable
private fun BarBackground(
    backdrop: PhotxBackdropState,
    scrolledPx: () -> Int,
    alwaysVisible: Boolean,
    modifier: Modifier = Modifier
) {
    val glass = PhotxTheme.glass
    Box(
        modifier = modifier
            .graphicsLayer {
                alpha = if (alwaysVisible) 1f else (scrolledPx() / BAR_FADE_DISTANCE.toPx()).coerceIn(0f, 1f)
            }
            .photxBackdropBlur(
                state = backdrop,
                shape = RectangleShape,
                tint = glass.barBlurTint,
                fallback = glass.barSolid
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        HorizontalDivider(thickness = HAIRLINE, color = PhotxTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun InlineTitle(title: String, largeTitle: Boolean, scrolledPx: () -> Int) {
    val thresholdPx = with(LocalDensity.current) { INLINE_TITLE_THRESHOLD.toPx() }
    val currentScroll by rememberUpdatedState(scrolledPx)
    val isShown by remember(largeTitle, thresholdPx) {
        derivedStateOf { !largeTitle || currentScroll() > thresholdPx }
    }
    val titleAlpha by animateFloatAsState(if (isShown) 1f else 0f, PhotxMotion.fade, label = "inlineTitle")
    Text(
        text = title,
        style = PhotxTheme.typography.titleLarge,
        color = PhotxTheme.colorScheme.onBackground,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .graphicsLayer { alpha = titleAlpha }
            // The large title already announces the screen, so its small copy stays silent.
            .then(if (largeTitle) Modifier.clearAndSetSemantics {} else Modifier.semantics { heading() })
    )
}

/** Lays out the bar with the title centred on the screen, or between its neighbours if that is too tight. */
@Composable
private fun TitleRow(title: @Composable () -> Unit, leading: @Composable () -> Unit, actions: @Composable () -> Unit) {
    Layout(
        contents = listOf(
            title,
            { Row(verticalAlignment = Alignment.CenterVertically) { leading() } },
            { Row(verticalAlignment = Alignment.CenterVertically) { actions() } }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .height(BAR_HEIGHT)
            .padding(horizontal = PhotxTheme.spacing.sm)
    ) { (titles, leadings, trailings), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val trailing = trailings.first().measure(loose)
        val start = leadings.first().measure(loose.copy(maxWidth = (loose.maxWidth - trailing.width).coerceAtLeast(0)))
        val free = (constraints.maxWidth - start.width - trailing.width).coerceAtLeast(0)
        val label = titles.first().measure(Constraints(maxWidth = free, maxHeight = constraints.maxHeight))
        val height = constraints.maxHeight
        layout(constraints.maxWidth, height) {
            start.placeRelative(0, (height - start.height) / 2)
            trailing.placeRelative(constraints.maxWidth - trailing.width, (height - trailing.height) / 2)
            val centred = (constraints.maxWidth - label.width) / 2
            val x = centred.coerceIn(start.width, start.width + free - label.width)
            label.placeRelative(x, (height - label.height) / 2)
        }
    }
}
