package org.iloni.fetch.ui.peek

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LocalFetchGlassBlurEnabled
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.design.fetchPopover
import org.iloni.fetch.core.design.rememberFetchPopover
import org.iloni.fetch.ui.BackPreviewSurface
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.browser.MenuRow
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.library.displayUrl
import org.iloni.fetch.ui.rememberBackPreview
import kotlin.math.roundToInt

/**
 * What to do with the address of a preview's page: a menu that rises out of the site in the preview's controls, under the
 * whole [url]. Lay it over the window and its controls. It is in their window rather than one of its own, which
 * would take the keyboard from the page. A parked preview's pill has one like it ([ParkedPeekMenu]),
 * and so has a closed tab's. Back and Forward have one of pages.
 */
@Composable
internal fun PeekMenu(
    open: Boolean,
    url: String,
    items: List<MenuItem>,
    /** Where the site is, in the pixels of what holds this. Read while laying out. */
    anchor: () -> Rect,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = stringResource(R.string.link_menu),
    /** Whether what it lies on is what its glass would blur: the page, and not a preview over that. */
    isOverPage: Boolean = false,
) = PeekMenuFrame(open, anchor, onDismiss, title, isOverPage, modifier) {
    val spacing = FetchTheme.spacing
    Text(
        text = displayUrl(url),
        style = FetchTheme.typography.caption,
        color = FetchTheme.colors.contentMuted,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier =
            Modifier
                .padding(horizontal = spacing.lg, vertical = spacing.md)
                .testTag(PEEK_MENU_URL_TAG),
    )
    HorizontalDivider(color = FetchTheme.colors.glassBorder)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = spacing.xs)) {
        items.forEach { MenuRow(it, live = open) }
    }
}

/** The glass of a [PeekMenu] over its [anchor], and how it comes and goes, with any [content]. */
@Composable
internal fun PeekMenuFrame(
    open: Boolean,
    anchor: () -> Rect,
    onDismiss: () -> Unit,
    title: String,
    isOverPage: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val back = rememberBackPreview()
    val popover = rememberFetchPopover(open, back = { back.progress })
    if (!popover.isPresent) return
    BackPreviewSurface(back, open)
    // Only there while it is open, so that it has Back before the preview, whose own step was there first.
    if (open) BackStepHandler(BackStep(back, onDismiss))
    val spacing = FetchTheme.spacing
    val insets = WindowInsets.safeDrawing
    var pivot by remember { mutableStateOf(TransformOrigin(0.5f, 1f)) }
    Box(modifier.fillMaxSize()) {
        if (open) DismissScrim(onDismiss, Modifier.testTag(PEEK_MENU_SCRIM_TAG))
        // A live blur would be of the page under the preview, which is not what this lies on.
        CompositionLocalProvider(
            LocalFetchGlassBlurEnabled provides (isOverPage && LocalFetchGlassBlurEnabled.current),
        ) {
            Column(
                Modifier
                    .layout { measurable, constraints ->
                        val gutter = spacing.pillMargin.roundToPx()
                        val left = insets.getLeft(this, layoutDirection) + gutter
                        val top = insets.getTop(this) + gutter
                        val right = constraints.maxWidth - insets.getRight(this, layoutDirection) - gutter
                        val bottom = constraints.maxHeight - insets.getBottom(this) - gutter
                        val menu =
                            measurable.measure(
                                Constraints(
                                    maxWidth = (right - left).coerceAtLeast(0),
                                    maxHeight = (bottom - top).coerceAtLeast(0),
                                ),
                            )
                        val site = anchor()
                        val x =
                            (site.center.x - menu.width / 2f)
                                .roundToInt()
                                .coerceIn(left, maxOf(left, right - menu.width))
                        val y = maxOf(top, site.top.roundToInt() - spacing.sm.roundToPx() - menu.height)
                        if (menu.width > 0) {
                            pivot = TransformOrigin(((site.center.x - x) / menu.width).coerceIn(0f, 1f), 1f)
                        }
                        layout(constraints.maxWidth, constraints.maxHeight) { menu.place(x, y) }
                    }.fetchPopover(popover) { pivot }
                    .width(MENU_WIDTH)
                    .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.sheet)
                    .consumeTaps()
                    .testTag(PEEK_MENU_TAG)
                    .then(if (open) Modifier.semantics { paneTitle = title } else Modifier.clearAndSetSemantics {}),
                content = content,
            )
        }
    }
}

private val MENU_WIDTH = 264.dp

const val PEEK_MENU_TAG = "peek_menu"
const val PEEK_MENU_SCRIM_TAG = "peek_menu_scrim"
const val PEEK_MENU_URL_TAG = "peek_menu_url"
const val PEEK_MENU_SHARE_TAG = "peek_menu_share"
const val PEEK_MENU_COPY_TAG = "peek_menu_copy"
