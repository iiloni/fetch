package org.iloni.fetch.ui.tabs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.HoldTooltipState
import org.iloni.fetch.ui.bar.PillIconButton
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons

/**
 * Choosing the tab that goes beside the page on screen (spec: Split view). The page goes to its half, and the
 * [TabSwitcherHost] shows the other tabs' cards around it, as if they had been lying under it.
 *
 * Nothing of this is among the tabs until one is chosen, so whatever else becomes of the page simply ends it
 * ([drop]). How far the page has made room ([madeRoom]) goes by the switcher's own way in and out, so the two are one
 * motion, under a Back gesture too.
 */
@Stable
class TabPicker internal constructor() {
    /** What was chosen. */
    internal sealed interface Choice {
        data class Tab(
            val id: String,
        ) : Choice

        data object NewTab : Choice
    }

    /** The tab on screen, whose page is in its half, or on its way there or back. */
    internal var pageTabId: String? by mutableStateOf(null)
        private set

    /** There is still a tab to choose. */
    var isPicking by mutableStateOf(false)
        private set

    /** Set once one is, until the two pages are in place. */
    internal var choice: Choice? by mutableStateOf(null)
        private set

    /** From when the page sets off to when it fills the screen again, or has the other one beside it. */
    val isShown: Boolean get() = pageTabId != null

    /** Counts up each time it is over at once: the switcher that showed it goes with it. */
    internal var drops by mutableIntStateOf(0)
        private set

    /** How far in the switcher is. */
    internal var fraction: () -> Float = { 0f }

    /** With reduced motion the page is in its half, or fills the screen, and nothing in between. */
    internal var isAtOnce by mutableStateOf(false)

    /** Where the page shows when it has made this much room, in the switcher's pixels. */
    internal var pageAt: (madeRoom: Float) -> RoundRect = { RoundRect.Zero }

    /** Whether its half is the upper one, rather than the left one. */
    internal var isAbove by mutableStateOf(true)

    /** How much of its way to its half the page has gone. Read it while laying out or drawing. */
    val madeRoom: Float
        get() =
            when {
                choice != null -> 1f
                isAtOnce -> if (isPicking) 1f else 0f
                else -> fraction().coerceIn(0f, 1f)
            }

    fun begin(tabId: String) {
        pageTabId = tabId
        choice = null
        isPicking = true
    }

    internal fun choose(choice: Choice) {
        if (!isPicking) return
        this.choice = choice
        isPicking = false
    }

    /** The page fills the screen again. */
    fun callOff() {
        isPicking = false
    }

    /** The page is where it was going. */
    internal fun end() {
        pageTabId = null
        choice = null
        isPicking = false
    }

    /** Over at once: the page is no longer the one on screen, or there is no room for another. */
    fun drop() {
        if (!isShown) return
        end()
        drops++
    }
}

@Composable
internal fun rememberTabPicker(): TabPicker {
    val picker = remember { TabPicker() }
    picker.isAtOnce = FetchTheme.motion.reducedMotion
    return picker
}

/** What the [TabSwitcher] shows while a tab is chosen to go beside [page], whose own card is not among them. */
@Immutable
data class TabPick(
    val page: TabCard,
    /** The tab the grid opens on: one that stands next to the page's. */
    val near: String?,
)

/** What the page takes of the grid, in pixels: down from its top, or in from its left. */
@Immutable
internal data class PageRoom(
    val top: Int = 0,
    val left: Int = 0,
)

/** Leaves the page out of what is drawn over it, wherever it is by now. */
internal fun Modifier.aroundPage(transition: TabSwitcherTransition?): Modifier {
    if (transition == null || !transition.picks) return this
    val path = Path()
    return drawWithContent {
        val page = transition.pageInSight()
        if (page == null) {
            drawContent()
        } else {
            path.rewind()
            path.addRoundRect(page)
            clipPath(path, ClipOp.Difference) { this@drawWithContent.drawContent() }
        }
    }
}

/** What to do, a new tab, and the way back, on the glass the dock turns into ([DockMorph]) and at its [height]. */
@Composable
internal fun PickBar(
    isPrivate: Boolean,
    actions: TabSwitcherActions,
    height: Dp,
    tooltips: HoldTooltipState,
    transition: TabSwitcherTransition?,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val shape = FetchTheme.shapes.pillInner
    Row(
        modifier
            .fillMaxWidth()
            .consumeTaps()
            .heightIn(min = height)
            .padding(spacing.pillInset)
            .testTag(TAB_PICK_BAR_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.split_pick_title),
            style = FetchTheme.typography.label,
            color = colors.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = spacing.lg, end = spacing.sm),
        )
        PillIconButton(
            icon = FetchIcons.Plus,
            label = stringResource(if (isPrivate) R.string.menu_new_private_tab else R.string.menu_new_tab),
            onClick = actions.onNewTab,
            modifier =
                Modifier
                    .onGloballyPositioned { transition?.pickNewTabButton = it.boundsInRoot() }
                    .clip(shape)
                    .background(if (isPrivate) colors.privateAccent else colors.accent)
                    .testTag(TAB_PICK_NEW_TAG),
            shape = shape,
            tint = if (isPrivate) colors.onPrivateAccent else colors.onAccent,
            tooltips = tooltips,
        )
        PillIconButton(
            icon = FetchIcons.Close,
            label = stringResource(R.string.split_pick_cancel),
            onClick = actions.onDismiss,
            modifier = Modifier.padding(start = spacing.xs).testTag(TAB_PICK_CANCEL_TAG),
            shape = shape,
            tooltips = tooltips,
        )
    }
}

const val TAB_PICK_BAR_TAG = "tab_pick_bar"
const val TAB_PICK_NEW_TAG = "tab_pick_new"
const val TAB_PICK_CANCEL_TAG = "tab_pick_cancel"
const val TAB_PICK_PAGE_TAG = "tab_pick_page"
