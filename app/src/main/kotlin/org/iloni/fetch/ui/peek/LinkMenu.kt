package org.iloni.fetch.ui.peek

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.browser.LinkMenuRequest
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.design.fetchPopover
import org.iloni.fetch.core.design.rememberFetchPopover
import org.iloni.fetch.core.engine.PageLink
import org.iloni.fetch.ui.BackPreviewSurface
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.browser.MenuRow
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.displayUrl
import org.iloni.fetch.ui.rememberBackPreview
import kotlin.math.roundToInt

internal class LinkMenuActions(
    val onPeek: (PageLink) -> Unit,
    val onOpenTab: (PageLink) -> Unit,
    /** Null outside the Expanded tier, which has no split view. */
    val onOpenSplit: ((PageLink) -> Unit)?,
    val onCopy: (PageLink) -> Unit,
    val onShare: (PageLink) -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * What to do with a link held in the page: a thick glass menu that grows out of the finger, above it
 * where there is room, under the link's own address. A link that is not a web page (`mailto:`) can
 * only be copied or shared.
 */
@Composable
internal fun LinkMenu(
    request: LinkMenuRequest?,
    actions: LinkMenuActions,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    val colors = FetchTheme.colors
    val back = rememberBackPreview()
    val popover = rememberFetchPopover(request != null, back = { back.progress })
    // What it last showed, for its way out.
    var shown by remember { mutableStateOf(request) }
    if (request != null && shown != request) shown = request
    BackStepHandler(BackStep(back, actions.onDismiss).takeIf { request != null })
    val link = shown?.link
    if (link == null || !popover.isPresent) return
    val open = popover.isOpen
    BackPreviewSurface(back, open)
    val insets = WindowInsets.safeDrawing
    val title = stringResource(R.string.link_menu)
    var origin by remember { mutableStateOf(Offset.Zero) }
    var pivot by remember { mutableStateOf(TransformOrigin.Center) }
    Box(modifier.fillMaxSize().onPlaced { origin = it.positionInWindow() }) {
        if (open) DismissScrim(actions.onDismiss, Modifier.testTag(LINK_MENU_SCRIM_TAG))
        Column(
            Modifier
                .layout { measurable, constraints ->
                    val gutter = spacing.gutter.roundToPx()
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
                    val finger = Offset(link.x, link.y) - origin
                    val clear = FINGER_CLEARANCE.roundToPx()
                    val x = (finger.x - menu.width / 2).roundToInt().coerceIn(left, maxOf(left, right - menu.width))
                    val above = finger.y.roundToInt() - clear - menu.height
                    val y =
                        (if (above >= top) above else finger.y.roundToInt() + clear)
                            .coerceIn(top, maxOf(top, bottom - menu.height))
                    if (menu.width > 0 && menu.height > 0) {
                        pivot =
                            TransformOrigin(
                                ((finger.x - x) / menu.width).coerceIn(0f, 1f),
                                ((finger.y - y) / menu.height).coerceIn(0f, 1f),
                            )
                    }
                    layout(constraints.maxWidth, constraints.maxHeight) { menu.place(x, y) }
                }.fetchPopover(popover) { pivot }
                .width(MENU_WIDTH)
                .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.sheet)
                .consumeTaps()
                .testTag(LINK_MENU_TAG)
                .then(if (open) Modifier.semantics { paneTitle = title } else Modifier.clearAndSetSemantics {}),
        ) {
            Column(Modifier.padding(horizontal = spacing.lg, vertical = spacing.md)) {
                if (link.text.isNotEmpty()) {
                    Text(
                        text = link.text,
                        style = FetchTheme.typography.label,
                        color = colors.content,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // The address is the part the page cannot dress up: it always shows, from its host on.
                Text(
                    text = displayUrl(link.url),
                    style = FetchTheme.typography.caption,
                    color = colors.contentMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag(LINK_MENU_URL_TAG),
                )
            }
            HorizontalDivider(color = colors.glassBorder)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = spacing.xs)) {
                linkMenuItems(link, actions).forEach { MenuRow(it, live = open) }
            }
        }
    }
}

@Composable
private fun linkMenuItems(
    link: PageLink,
    actions: LinkMenuActions,
): List<MenuItem> {
    fun item(
        label: String,
        icon: ImageVector,
        tag: String,
        run: (PageLink) -> Unit,
    ) = MenuItem(
        label = label,
        icon = icon,
        onClick = {
            actions.onDismiss()
            run(link)
        },
        tag = tag,
    )

    val peek = stringResource(R.string.link_peek)
    val newTab = stringResource(R.string.link_open_tab)
    val split = stringResource(R.string.link_open_split)
    val copy = stringResource(R.string.link_copy)
    val share = stringResource(R.string.link_share)
    return buildList {
        if (link.isWeb) {
            add(item(peek, FetchIcons.Peek, LINK_PEEK_TAG, actions.onPeek))
            add(item(newTab, FetchIcons.Plus, LINK_NEW_TAB_TAG, actions.onOpenTab))
            actions.onOpenSplit?.let { add(item(split, FetchIcons.SplitView, LINK_SPLIT_TAG, it)) }
        }
        add(item(copy, FetchIcons.Copy, LINK_COPY_TAG, actions.onCopy))
        add(item(share, FetchIcons.Share, LINK_SHARE_TAG, actions.onShare))
    }
}

/** Puts [url] on the clipboard. One from a private tab is marked sensitive, so previews leave it out. */
internal fun copyLink(
    context: Context,
    url: String,
    isPrivate: Boolean,
) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    val clip = ClipData.newPlainText(context.getString(R.string.link_clip_label), url)
    if (isPrivate) {
        clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
    }
    clipboard.setPrimaryClip(clip)
    // From Android 13 on, the system says so itself.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.link_copied, Toast.LENGTH_SHORT).show()
    }
}

/** `ClipDescription.EXTRA_IS_SENSITIVE`, which keyboards know on earlier versions too. */
private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

private val MENU_WIDTH = 280.dp
private val FINGER_CLEARANCE = 24.dp

const val LINK_MENU_TAG = "link_menu"
const val LINK_MENU_SCRIM_TAG = "link_menu_scrim"
const val LINK_MENU_URL_TAG = "link_menu_url"
const val LINK_PEEK_TAG = "link_peek"
const val LINK_NEW_TAB_TAG = "link_new_tab"
const val LINK_SPLIT_TAG = "link_split"
const val LINK_COPY_TAG = "link_copy"
const val LINK_SHARE_TAG = "link_share"
