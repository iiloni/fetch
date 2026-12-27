package org.iloni.fetch.ui.tabs

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import org.iloni.fetch.R
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.consumeTaps

/** Where the tab goes that is chosen for the page on screen. */
enum class TabPickPlace {
    /** Into the other pane of a split view, beside the page. */
    Pane,

    /** Over the whole screen, behind the page, which floats in its window from then on. */
    Behind,
}

@get:StringRes
internal val TabPickPlace.title: Int
    get() = if (this == TabPickPlace.Pane) R.string.split_pick_title else R.string.floating_pick_title

/** What choosing a card does, for assistive technology. */
@get:StringRes
internal val TabPickPlace.choice: Int
    get() = if (this == TabPickPlace.Pane) R.string.split_pick_tab else R.string.floating_pick_tab

@get:StringRes
internal val TabPickPlace.cancel: Int
    get() = if (this == TabPickPlace.Pane) R.string.split_pick_cancel else R.string.floating_pick_cancel

/**
 * Choosing the tab that goes beside the page on screen (spec: Split view), or behind it as it is to float (spec: Floating
 * tabs). The page goes to its half, or to where its window will be, and the [TabSwitcherHost] shows the other tabs' cards
 * around it, as if they had been lying under it.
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

    /** Where the tab goes. Stays as it was once that is over. */
    var place by mutableStateOf(TabPickPlace.Pane)
        private set

    /** The side of the screen that the page goes to where it doesn't go to the top. */
    var side by mutableStateOf(ScreenSide.Left)
        private set

    /** The pane the page goes to; the tab that is chosen has the other one. A phone turned upright meanwhile has it above. */
    val slot: SplitSlot get() = if (side == ScreenSide.Right && !isAbove) SplitSlot.Second else SplitSlot.First

    /** The user is not asked: it is the tab shown last, as soon as the page is let go of. */
    internal var takesLast by mutableStateOf(false)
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

    /** Where the page shows on its way to a side when it has made this much room for a tab in a place, in the switcher's pixels. */
    internal var pageFor: (place: TabPickPlace, side: ScreenSide, madeRoom: Float) -> RoundRect =
        { _, _, _ -> RoundRect.Zero }

    internal fun pageAt(madeRoom: Float): RoundRect = pageFor(place, side, madeRoom)

    /** Whether the page goes to the top, rather than to a [side]. */
    internal var isAbove by mutableStateOf(true)

    /** How much of its way there the page has gone. Read it while laying out or drawing. */
    val madeRoom: Float
        get() =
            when {
                choice != null -> 1f
                isAtOnce -> if (isPicking) 1f else 0f
                else -> fraction().coerceIn(0f, 1f)
            }

    fun begin(
        tabId: String,
        place: TabPickPlace = TabPickPlace.Pane,
        takesLast: Boolean = false,
        side: ScreenSide = ScreenSide.Left,
    ) {
        pageTabId = tabId
        this.place = place
        this.side = side
        this.takesLast = takesLast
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

/** What the [TabSwitcher] shows while a tab is chosen to go beside or behind [page], whose own card is not among them. */
@Immutable
data class TabPick(
    val page: TabCard,
    /** The tab the grid opens on: one that stands next to the page's. */
    val near: String?,
    val place: TabPickPlace = TabPickPlace.Pane,
)

/** What the page takes of the grid, in pixels: down from its top, or in from its left or right. */
@Immutable
internal data class PageRoom(
    val top: Int = 0,
    val left: Int = 0,
    val right: Int = 0,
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

/**
 * How far the [Dock] is from the switcher's own faces (0) to those for choosing a tab (1): on the toggle's glass what to
 * do, and × for the caret. Its pieces stay as they are.
 */
@Stable
internal class PickFaces(
    private val fraction: State<Float>,
) {
    val own: Float get() = leavingFace(fraction.value)
    val pick: Float get() = comingFace(fraction.value)

    /** Whether each still shows, or already does. */
    val hasOwn by derivedStateOf { fraction.value < 1f }
    val hasPick by derivedStateOf { fraction.value > 0f }
}

@Composable
internal fun rememberPickFaces(picks: Boolean): PickFaces {
    val fraction =
        animateFloatAsState(
            targetValue = if (picks) 1f else 0f,
            animationSpec = FetchTheme.motion.quick(),
            label = "pickFaces",
        )
    return remember(fraction) { PickFaces(fraction) }
}

/** What to do, on the glass of the dock's toggle. */
@Composable
internal fun PickTitle(
    place: TabPickPlace,
    modifier: Modifier = Modifier,
) {
    Box(modifier.consumeTaps(), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(place.title),
            style = FetchTheme.typography.label,
            color = FetchTheme.colors.content,
            textAlign = TextAlign.Center,
            // There is less room for it than the words need on a narrow phone or with large text.
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = FetchTheme.spacing.sm),
        )
    }
}

const val TAB_PICK_BAR_TAG = "tab_pick_bar"
const val TAB_PICK_CANCEL_TAG = "tab_pick_cancel"
const val TAB_PICK_PAGE_TAG = "tab_pick_page"
