package org.iloni.fetch.ui.floating

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.iloni.fetch.browser.FloatingTab
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.data.settings.FloatingSide
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.tier.LayoutTierPolicy
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.BackPreview
import org.iloni.fetch.ui.rememberBackPreview
import org.iloni.fetch.ui.split.PageStand
import org.iloni.fetch.ui.split.PaneArea
import org.iloni.fetch.ui.split.PanePose
import org.iloni.fetch.ui.split.SplitAxis
import org.iloni.fetch.ui.window.EdgeWindowPlan
import org.iloni.fetch.ui.window.EdgeWindowSizes
import org.iloni.fetch.ui.window.EdgeWindowSizing
import org.iloni.fetch.ui.window.EdgeWindowState
import org.iloni.fetch.ui.window.ScreenEdge
import org.iloni.fetch.ui.window.isUpright
import org.iloni.fetch.ui.window.rememberEdgeWindowPlan
import org.iloni.fetch.ui.window.rememberEdgeWindowState
import org.iloni.fetch.ui.window.resizableSideSizes
import kotlin.math.roundToInt

/**
 * The window of a floating tab (ADR 0008), in two parts that meet at every frame: its page is one of the page area's
 * ([floatingPage]), so that it keeps its view wherever the tab goes, and its row of controls is glass over that
 * ([FloatingTabHost]). Both go by [edge], where the window stands and is parked.
 */
@Stable
internal class FloatingTabWindow(
    val edge: EdgeWindowState,
    val back: BackPreview,
) {
    lateinit var plan: EdgeWindowPlan
        internal set

    /** Its page has the whole screen, over everything: a video in fullscreen, or picture-in-picture. */
    var isMaximized by mutableStateOf(false)
        internal set

    /**
     * Something over the pages is bringing its page in, such as the preview it was until now. The window waits out of
     * sight for that, its page live and drawn, and is then there at once.
     */
    var isCarried by mutableStateOf(false)
        internal set

    /** Its page was brought to where it is over the row ([pageAt]), rather than to all of the window's place. */
    internal var comesOverRow by mutableStateOf(false)

    /** How much of its foot the row takes, in pixels. */
    var rowHeight by mutableFloatStateOf(0f)
        internal set

    /** How round its corners are, in pixels. */
    var corner by mutableFloatStateOf(0f)
        internal set

    /** Where it would stand at [edge] of the page [area], for a page on its way into it. */
    fun standAt(
        edge: ScreenEdge,
        area: PaneArea,
    ): PageStand =
        PageStand(plan.restAt(edge, IntSize(area.width.roundToInt(), area.height.roundToInt()), keyboard = 0), corner)

    /** What a [keyboard] that high, in pixels, takes of the page's foot. */
    fun coveredBy(keyboard: Int): Int =
        if (keyboard == 0 || isMaximized) {
            0
        } else {
            (plan.settledSize().height - plan.settledSize(keyboard).height).roundToInt().coerceAtLeast(0)
        }

    /** Whether it is open and in sight. */
    val isInFront: Boolean get() = edge.presence.targetState && !edge.park.parked && !isMaximized

    /** Whether its page is one to use, wherever it is on the screen. */
    val isLive: Boolean get() = isInFront || isMaximized || isCarried

    /** Whether any of its page is to be seen: it is there, or on its way in or out, or a finger is pulling it in. */
    val showsPage: Boolean by derivedStateOf { isMaximized || (edge.isThere && edge.park.drawnOut < 1f) }

    fun isInFrontAt(edge: ScreenEdge): Boolean = isInFront && this.edge.edge == edge

    /** How far down it covers the page from the top, in pixels. */
    val coversFromTop: Float get() = if (isInFrontAt(ScreenEdge.Top)) edge.bounds.bottom else 0f

    /** Where its page would be, without the row, were the window at [edge] of a [screen] that large ([EdgeWindowPlan.restAt]). */
    fun pageAt(
        edge: ScreenEdge,
        screen: IntSize,
    ): Rect = plan.restAt(edge, screen).let { it.copy(bottom = maxOf(it.top, it.bottom - rowHeight)) }

    /** The pane that takes its place best, when its tab goes into split view. */
    val slot: SplitSlot get() = if (edge.edge == ScreenEdge.Right) SplitSlot.Second else SplitSlot.First

    /** Its place as a pane's of [area], for its page to set off from on its way to the stage; null where it was not in sight. */
    fun poseIn(area: PaneArea): PanePose? {
        val rest = edge.rest
        if (rest.isEmpty || !edge.isThere || edge.park.out > 0f || isMaximized) return null
        val isAlong = edge.edge.isSide == (area.axis == SplitAxis.Across)
        return when (edge.edge) {
            ScreenEdge.Top -> PanePose.pane(slot, area.shareOf(rest.bottom))
            ScreenEdge.Left -> PanePose.pane(slot, area.shareOf(rest.right))
            ScreenEdge.Right -> PanePose.pane(slot, area.shareOf(rest.left))
        }.takeIf { isAlong }
    }
}

/**
 * The window of [floating], the floating tab of the set showing, or of none while that is null. It gives way to
 * something else for a moment while [aside], and [ducks] as if parked, with its handle in sight, for the keyboard of
 * the page under it. A page that had a pane of the [split] view on screen stays in sight as it becomes the window's, as
 * does one that is where the window opens already ([inPlace]). For as long as the tab is [carried] in by something else
 * the window waits for that ([FloatingTabWindow.isCarried]).
 * [onPark] is told as the user parks it or brings it out.
 */
@Composable
internal fun rememberFloatingTabWindow(
    floating: FloatingTab?,
    split: SplitPair?,
    window: WindowGeometry,
    barRoom: Dp,
    overKeyboard: Dp,
    aside: Boolean,
    ducks: Boolean,
    hasRoom: Boolean,
    maximized: Boolean,
    showsRow: Boolean,
    inPlace: Boolean,
    onPark: (Boolean) -> Unit,
    carried: String? = null,
): FloatingTabWindow {
    // It goes out over the edge it stood at.
    var side by remember { mutableStateOf(ScreenSide.Left) }
    if (floating != null && floating.side != side) side = floating.side
    val back = rememberBackPreview()
    val parked = floating != null && (floating.isParked || ducks || !hasRoom)
    val isCarried = floating != null && floating.tabId == carried
    val edge =
        rememberEdgeWindowState(
            edge = floatingEdge(window, side),
            open = floating != null,
            parked = parked,
            aside = aside || maximized || isCarried,
            onPark = onPark,
            back = back,
        )
    val before = remember { ShownBefore() }
    val state = remember(edge) { FloatingTabWindow(edge, back) }
    if (floating != null && !isCarried) {
        val wasCarried = floating.tabId == before.floating && before.isCarried
        val wasPane = floating.tabId != before.floating && before.split?.contains(floating.tabId) == true
        if (wasCarried || wasPane) {
            edge.opensInPlace = !parked && !aside && !maximized
            state.comesOverRow = wasCarried
        }
    }
    if (inPlace && floating != null && !parked && !aside && !maximized) {
        if (!edge.presence.currentState && !edge.presence.targetState) {
            edge.opensInPlace = true
            state.comesOverRow = false
        }
    }
    SideEffect {
        before.floating = floating?.tabId
        before.split = split
        before.isCarried = isCarried
    }
    val tier = LayoutTierPolicy.tier(window)
    // Not once it is applied: whether its page is one to use is asked for the same frame.
    state.isCarried = isCarried
    state.plan = rememberEdgeWindowPlan(edge, floatingSizing(tier), barRoom, overKeyboard)
    val row = with(LocalDensity.current) { if (showsRow) FLOATING_ROW.toPx() else 0f }
    val corner =
        with(LocalDensity.current) {
            FetchTheme.shapes.radii.dockedSheet
                .toPx()
        }
    if (state.corner != corner) state.corner = corner
    SideEffect {
        state.isMaximized = maximized
        state.rowHeight = row
        // The console's handle hangs from this one's glass where both are parked at the top.
        edge.hasShelf = true
    }
    return state
}

/** What was on the screen until now. A plain holder, not state: it only follows. */
private class ShownBefore {
    var floating: String? = null
    var split: SplitPair? = null
    var isCarried = false
}

/** Where a floating tab's window stands: at the top of an upright phone, else at its [side]. */
internal fun floatingEdge(
    window: WindowGeometry,
    side: ScreenSide,
): ScreenEdge =
    when {
        window.isUpright -> ScreenEdge.Top
        side == ScreenSide.Left -> ScreenEdge.Left
        else -> ScreenEdge.Right
    }

/**
 * The side of a window that is opened without naming one: where one last stood ([remembered]), or else away from the
 * bar's pill and the library's windows, which are at [pill] on a large screen.
 */
internal fun sideToOpenAt(
    remembered: FloatingSide?,
    tier: LayoutTier,
    pill: UrlPillSide,
): ScreenSide =
    when (remembered) {
        FloatingSide.Left -> ScreenSide.Left
        FloatingSide.Right -> ScreenSide.Right
        null -> if (tier == LayoutTier.Expanded && pill == UrlPillSide.Left) ScreenSide.Right else ScreenSide.Left
    }

/** The side to remember of [floating], parked or not: none on an upright phone, where its window is at the top. */
internal fun sideToRemember(
    floating: FloatingTab?,
    window: WindowGeometry,
): FloatingSide? =
    when (floating?.side.takeUnless { window.isUpright }) {
        ScreenSide.Left -> FloatingSide.Left
        ScreenSide.Right -> FloatingSide.Right
        null -> null
    }

/** The sizes of the window in [tier]. Only a phone on its side has it narrower than the library's. */
internal fun floatingSizing(tier: LayoutTier): EdgeWindowSizing =
    if (tier ==
        LayoutTier.Expanded
    ) {
        LargeSizing
    } else {
        PhoneSizing
    }

private val LargeSizing: EdgeWindowSizing = { edge, clear ->
    if (edge.isSide) resizableSideSizes(clear) else topSizes(clear.height)
}

private val PhoneSizing: EdgeWindowSizing = { edge, clear ->
    if (edge.isSide) resizableSideSizes(clear, firstLeast = PHONE_SIDE_LEAST) else topSizes(clear.height)
}

private fun topSizes(clear: Dp) =
    EdgeWindowSizes(least = TOP_LEAST, first = maxOf(clear * TOP_FIRST_SHARE, TOP_LEAST), most = clear * TOP_MOST_SHARE)

/**
 * Whether the app's [window] has room for a floating tab over the stage: in a very small one, as in Android's own split
 * screen, it would leave too little of either.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun hasRoomToFloat(
    window: WindowGeometry,
    barRoom: Dp,
): Boolean {
    val spacing = FetchTheme.spacing
    val insets = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    val taken = with(LocalDensity.current) { (insets.getTop(this) + insets.getBottom(this)).toDp() }
    if (!window.isUpright) return window.widthDp.dp - PHONE_SIDE_LEAST - spacing.gutter >= STAGE_LEAST
    val clear = window.heightDp.dp - taken - barRoom - spacing.sm * 2
    return clear * TOP_MOST_SHARE >= TOP_LEAST
}

/** The row of controls, at the window's foot. */
internal val FLOATING_ROW = 48.dp

private val TOP_LEAST = 180.dp
private const val TOP_FIRST_SHARE = 0.48f
private const val TOP_MOST_SHARE = 0.72f
private val PHONE_SIDE_LEAST = 320.dp

/** The least that is to be seen of the page under a window at a side. */
private val STAGE_LEAST = 160.dp
