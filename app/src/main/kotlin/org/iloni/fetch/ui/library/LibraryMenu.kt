package org.iloni.fetch.ui.library

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.design.fetchPopover
import org.iloni.fetch.core.design.rememberFetchPopover
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.browser.MenuRow
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.settings.DropdownPosition

/**
 * The More button of a sheet's header, or of a row, and the [items] it opens, over everything in a window of their own.
 * One that is for something in particular has an [icon] of its own.
 */
@Composable
internal fun LibraryMenuButton(
    items: List<MenuItem>,
    modifier: Modifier = Modifier,
    contentDescription: String = stringResource(R.string.bookmarks_more),
    tint: Color = FetchTheme.colors.content,
    icon: ImageVector = FetchIcons.More,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        LibraryIconButton(
            icon = icon,
            contentDescription = contentDescription,
            onClick = { open = true },
            tint = tint,
        )
        LibraryMenu(
            open = open,
            items =
                items.map { item ->
                    item.copy(
                        onClick = {
                            open = false
                            item.onClick()
                        },
                    )
                },
            onDismiss = { open = false },
        )
    }
}

/** [items] in a window of their own by what they are for, with their ends in line, or [centered] on it and [gap] away. */
@Composable
internal fun LibraryMenu(
    open: Boolean,
    items: List<MenuItem>,
    onDismiss: () -> Unit,
    gap: Dp = 0.dp,
    centered: Boolean = false,
) {
    val popover = rememberFetchPopover(open)
    if (!popover.isPresent) return
    val density = LocalDensity.current
    val windowHeight =
        with(density) {
            LocalWindowInfo.current.containerSize.height
                .toDp()
        }
    val position =
        remember(density, gap, centered) {
            with(density) { DropdownPosition(SHADOW_MARGIN.roundToPx(), gap.roundToPx(), centered) }
        }
    Popup(
        popupPositionProvider = position,
        onDismissRequest = onDismiss,
        // The margin for the shadow may hang over the window's edge.
        properties = PopupProperties(focusable = open, clippingEnabled = false),
    ) {
        Column(
            Modifier
                .padding(SHADOW_MARGIN)
                .heightIn(max = windowHeight)
                .fetchPopover(popover) { TransformOrigin(position.originX, if (position.above) 1f else 0f) }
                .width(MENU_WIDTH)
                .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.card)
                .verticalScroll(rememberScrollState())
                .padding(FetchTheme.spacing.pillInset)
                .testTag(LIBRARY_MENU_TAG),
        ) {
            // The menu's own, whatever shows a press around its button.
            CompositionLocalProvider(LocalIndication provides ripple()) {
                items.forEach { MenuRow(it, live = open) }
            }
        }
    }
}

private val MENU_WIDTH = 260.dp
private val SHADOW_MARGIN = 24.dp

internal const val LIBRARY_MENU_TAG = "library_menu"
