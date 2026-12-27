package org.iloni.fetch.ui.tabs

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toRect
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import org.iloni.fetch.browser.TabGroup
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.animateFractionAsState
import org.iloni.fetch.ui.HoldTooltipState
import kotlin.math.roundToInt
import kotlin.math.sign

/** Where one set's cards are, for the controls over it, which only need glass with cards under them. */
@Stable
internal class SwitcherCover {
    /** How far down the switcher the first of them starts, or null without any. */
    var top: () -> Float? by mutableStateOf({ null })

    /** How far from the switcher's sides they start. */
    var side by mutableFloatStateOf(0f)
}

/**
 * The tabs' cards, and their groups', laid out by [switcherPlan] and anchored to the bottom, in a list
 * that scrolls up from there. Compose's own grids cannot hold a group as one card whose tabs still move by themselves
 * (ADR 0007). Only what is near the screen is composed. When the plan changes, everything moves to its new
 * place on the bar spring, what is new fades in and what is gone fades out where it was.
 *
 * Holding a card or a header selects it, and dragging on from there everything up to the finger, the
 * grid scrolling by itself near its ends.
 */
@Composable
internal fun TabGrid(
    tabs: List<TabCard>,
    groups: List<TabGroup>,
    shownTabs: Set<String>,
    isPrivate: Boolean,
    pictures: TabPictures?,
    actions: TabSwitcherActions,
    selection: TabSelection,
    tooltips: HoldTooltipState,
    cover: SwitcherCover,
    bottomPadding: Dp,
    undo: UndoRoom,
    transition: TabSwitcherTransition?,
    leaving: Boolean,
    /** The tab to open on while one is chosen to go beside the page, which leaves the grid the rest of its [room]. */
    pick: TabPick? = null,
    room: PageRoom? = null,
) {
    // A new tab is all there is to choose.
    if (tabs.isEmpty() && pick != null) return
    if (tabs.isEmpty()) {
        EmptyState(
            isPrivate = isPrivate,
            bottomPadding = bottomPadding,
            modifier = Modifier.offset { IntOffset(0, -undo.roomPx().roundToInt()) },
        )
        return
    }
    val spacing = FetchTheme.spacing
    BoxWithConstraints(
        Modifier
            .fillMaxHeight()
            .besidePage(room)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            // Wide windows add columns, up to four, rather than stretching the cards. The
            // switcher hands the grid an exact width, which only a wrap lets the cap narrow.
            .wrapContentWidth()
            .widthIn(max = GRID_MAX_WIDTH)
            .fillMaxWidth(),
    ) {
        val density = LocalDensity.current
        val labelHeight =
            with(density) {
                FetchTheme.typography.label.lineHeight
                    .toDp()
            } + spacing.xs * 2
        val width = maxWidth - spacing.gutter * 2
        val metrics =
            with(density) {
                SwitcherMetrics(
                    width = width.roundToPx(),
                    columns = switcherColumns(width, spacing.md),
                    gap = spacing.md.roundToPx(),
                    inset = GROUP_INSET.roundToPx(),
                    header = maxOf(spacing.touchTarget, labelHeight + spacing.sm).roundToPx(),
                )
            }
        val cards = remember(tabs) { tabs.inGridOrder() }
        val plan =
            remember(cards, groups, shownTabs, metrics) {
                switcherPlan(switcherEntries(cards, groups, shownTabs), metrics)
            }
        PlannedGrid(
            plan = plan,
            metrics = metrics,
            order = cards.map { it.id },
            viewport = constraints.maxHeight,
            isPrivate = isPrivate,
            pictures = pictures,
            actions = actions,
            selection = selection,
            tooltips = tooltips,
            cover = cover,
            bottomPadding = bottomPadding,
            undo = undo,
            transition = transition,
            leaving = leaving,
            pick = pick,
            room = room,
        )
    }
}

/** Next to a page at its left or right, whichever way the layout is read, and clear of the system's bars there by that. */
internal fun Modifier.besidePage(room: PageRoom?): Modifier =
    if (room == null || room.left + room.right == 0) {
        this
    } else {
        layout { measurable, constraints ->
            val width = (constraints.maxWidth - room.left - room.right).coerceAtLeast(0)
            val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = width))
            layout(constraints.maxWidth, placeable.height) {
                placeable.place(room.left + (width - placeable.width) / 2, 0)
            }
        }.consumeWindowInsets(WindowInsets(left = room.left, right = room.right))
    }

@Composable
private fun PlannedGrid(
    plan: SwitcherPlan,
    metrics: SwitcherMetrics,
    /** Every tab of the set in the order the grid fills up, those folded away too. */
    order: List<String>,
    viewport: Int,
    isPrivate: Boolean,
    pictures: TabPictures?,
    actions: TabSwitcherActions,
    selection: TabSelection,
    tooltips: HoldTooltipState,
    cover: SwitcherCover,
    bottomPadding: Dp,
    undo: UndoRoom,
    transition: TabSwitcherTransition?,
    leaving: Boolean,
    pick: TabPick?,
    room: PageRoom?,
) {
    val spacing = FetchTheme.spacing
    val density = LocalDensity.current
    val motion = FetchTheme.motion
    val haptics = FetchTheme.haptics
    val changes = remember { GridChanges() }
    val topInset = WindowInsets.safeDrawing.getTop(density)
    val topPadding =
        when {
            // Clear of the controls in the top corners.
            room == null -> topInset + with(density) { (spacing.touchTarget + spacing.sm * 2).roundToPx() }

            // Of the page above, or else of the status bar alone.
            room.top > 0 -> room.top + with(density) { spacing.md.roundToPx() }

            else -> topInset + with(density) { spacing.sm.roundToPx() }
        }
    val bottom = with(density) { bottomPadding.roundToPx() }
    val height = remember(metrics) { Animatable(plan.height.toFloat()) }

    // Scrolled from the bottom, where the grid lies: 0 has it rest on the dock, as a short set always does. A long one
    // opens there too, or as far up as it takes to have the active tab in sight. In a window of another width the
    // cards are laid out anew, and what was at the bottom stays there. All of them stay as the page takes the upper
    // half: the list only ends further down.
    val state =
        remember(metrics, room) {
            ScrollState(
                changes.scroll?.value?.takeIf { changes.isFor(metrics) }
                    ?: changes.keptAtBottom(plan)
                    ?: (plan.openingOn(pick?.near) - (viewport - topPadding - bottom)).coerceAtLeast(0),
            )
        }
    changes.scroll = state
    changes.update(plan, metrics)
    LaunchedEffect(height, plan) { height.animateTo(plan.height.toFloat(), motion.bar()) }
    LaunchedEffect(plan) {
        Animatable(0f).animateTo(1f, motion.bar(FetchMotion.FRACTION_THRESHOLD))
        changes.settled()
    }
    // On the spring everything else moves on, so that the header stands still.
    LaunchedEffect(state, plan) {
        val way = changes.toScroll
        if (way == 0f) return@LaunchedEffect
        try {
            state.scroll {
                Animatable(0f).animateTo(way, motion.bar()) {
                    scrollBy(value - (way - changes.toScroll))
                    changes.toScroll = way - value
                }
            }
        } finally {
            // Another change goes on with what is left of it, but a finger that takes the grid has it.
            if (currentCoroutineContext().isActive) changes.toScroll = 0f
        }
    }
    val padding = topPadding + bottom
    // A spring dipping below the height it lands on would pull a scrolled list off its top.
    val contentHeight by rememberUpdatedState({
        maxOf(viewport, padding + maxOf(height.value.roundToInt(), plan.height))
    })

    // Only cards resting on the dock make room for the undo bar. A longer list scrolled up from
    // there keeps its place under the finger, and rises once scrolled back. As the bar leaves,
    // the cards follow it down whatever else changed (a tab brought back may reach below the dock).
    val rests by remember(state) { derivedStateOf { !state.canScrollBackward } }
    val makesRoom = remember(state) { booleanArrayOf(true) }
    if (undo.shown || !undo.isPresent) makesRoom[0] = rests
    val share by animateFractionAsState(if (makesRoom[0]) 1f else 0f, motion.bar, label = "undo room")

    /** How far above the list's end the plan's bottom is: on the dock, or on the undo bar. */
    val rest by rememberUpdatedState({ bottom + (undo.roomPx() * share).roundToInt() })

    /** Where the plan's bottom shows, from the top of the screen. */
    val planBottom by rememberUpdatedState({ viewport - rest() + state.value })
    val latestPlan by rememberUpdatedState(plan)
    val latestOrder by rememberUpdatedState(order)

    val window = LocalWindowInfo.current.containerSize.width
    DisposableEffect(cover, state, metrics, window) {
        val top = { planBottom() - height.value }
        cover.top = top
        cover.side = (window - metrics.width) / 2f
        onDispose { if (cover.top === top) cover.top = { null } }
    }

    val finger = remember { SelectingFinger() }
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    if (transition != null) {
        DisposableEffect(transition, plan, isRtl) {
            val cards = PlannedCards(plan, isRtl)
            transition.planned(cards)
            onDispose { transition.unplanned(cards) }
        }
    }

    fun hold(tabIds: List<String>) {
        if (leaving || pick != null) return
        haptics.holdArm()
        selection.hold(tabIds)
        // Assistive technology holds without a finger, which has nowhere to go on to.
        if (!finger.isDown) selection.drop()
    }

    fun choose(tabIds: List<String>) {
        haptics.tabSwitch()
        selection.toggle(tabIds)
    }

    /** The finger that selects is at [position] over the grid, or the grid has moved under it. */
    fun follow(position: Offset) {
        finger.position = position
        val zone = with(density) { SCROLL_ZONE.toPx() }
        val up = ((topPadding + zone - position.y) / zone).coerceIn(0f, 1f)
        val down = ((position.y - (viewport - bottom - zone)) / zone).coerceIn(0f, 1f)
        finger.pull = down - up
        // The plan is measured from the side the tabs are read from, and the finger from the left.
        val gutter = with(density) { spacing.gutter.toPx() }
        val x = if (isRtl) metrics.width + gutter - position.x else position.x - gutter
        val over = latestPlan.tabsAt(x, position.y - planBottom())
        if (over.isNotEmpty() && selection.dragTo(over, latestOrder)) haptics.tabSwitch()
    }
    val latestFollow by rememberUpdatedState(::follow)
    // Which way, not only whether: it can turn about without a moment of neither, after one end was reached.
    val pulls by remember { derivedStateOf { sign(finger.pull) } }
    LaunchedEffect(state, pulls) {
        val speed = with(density) { SCROLL_SPEED.toPx() }
        var last = if (pulls != 0f) withFrameNanos { it } else return@LaunchedEffect
        do {
            val now = withFrameNanos { it }
            val moved = state.scrollBy(-finger.pull * speed * (now - last) / NANOS_PER_SECOND)
            if (moved != 0f) latestFollow(finger.position)
            last = now
        } while (if (finger.pull > 0f) state.canScrollBackward else finger.pull < 0f && state.canScrollForward)
    }

    val shown by remember(plan, state, viewport) {
        derivedStateOf {
            val top = -planBottom()
            val near = top - viewport / 2..top + viewport * 3 / 2

            fun isNear(place: SwitcherPlace): Boolean =
                place.bounds.bottom >= near.first && place.bounds.top <= near.last
            val here = plan.places.filter { isNear(it) || changes.before(it.key)?.let(::isNear) == true }
            val gone = changes.leaving.values.filter(::isNear)
            // Groups first, under every card.
            (gone + here).sortedBy { it is SwitcherPlace.Card }
        }
    }
    val arrived = rememberArrivals(plan, transition)
    // Picked out before the loop: with a `continue` ahead of `key`, Compose keeps a group for each turn of the
    // loop, and an item that changes its turn, as all do when a card leaves or scrolls in, is composed anew.
    val composed = if (arrived == null) shown else shown.filter { it.key in arrived }
    Box(
        Modifier
            .fillMaxSize()
            // Ahead of the scrolling and the cards, which must not take the drag that selects.
            .pointerInput(selection) {
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    finger.isDown = true
                    // Where it was as the hold took, which it must first move away from.
                    var from: Offset? = null
                    var moves = false
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == first.id } ?: break
                            if (selection.isDragging) {
                                val start = from ?: change.previousPosition.also { from = it }
                                val away = (change.position - start).getDistance()
                                moves = moves || away > viewConfiguration.touchSlop
                                if (moves) latestFollow(change.position)
                                event.changes.forEach { it.consume() }
                            }
                        } while (change.pressed)
                    } finally {
                        finger.lift()
                        selection.drop()
                    }
                }
            }.verticalScroll(state, reverseScrolling = true)
            .testTag(if (isPrivate) PRIVATE_TAB_GRID_TAG else TAB_GRID_TAG),
    ) {
        Box(
            Modifier
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, contentHeight()))
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }.semantics { isTraversalGroup = true },
        ) {
            Box(
                Modifier.offset { IntOffset(spacing.gutter.roundToPx(), contentHeight() - rest()) },
            ) {
                val spots = plan.places.withIndex().associate { (index, place) -> place.key to index }
                for (item in composed) {
                    val spot = spots[item.key]
                    key(item.key, changes.generation(item.key)) {
                        PlacedItem(
                            bounds = item.bounds,
                            from = changes.before(item.key)?.bounds,
                            isNew = changes.isNew(item.key),
                            isGone = spot == null,
                            index = spot ?: 0,
                            metrics = metrics,
                        ) {
                            when (item) {
                                is SwitcherPlace.Group -> {
                                    TabGroupCard(
                                        group = item.group,
                                        count = item.tabIds.size,
                                        isPrivate = isPrivate,
                                        selecting = selection.isActive,
                                        selected = item.tabIds.count { it in selection },
                                        tooltips = tooltips,
                                        headerHeight = with(density) { metrics.header.toDp() },
                                        onToggle = {
                                            changes.hold(item.key)
                                            actions.onToggleGroup(item.group.id)
                                        },
                                        onEdit = { actions.onEditGroup(item.group.id) }.takeIf { pick == null },
                                        onSelect = { choose(item.tabIds) },
                                        onHold = { hold(item.tabIds) }.takeIf { pick == null },
                                    )
                                }

                                is SwitcherPlace.Card -> {
                                    val id = item.card.id
                                    TabCardView(
                                        card = item.card,
                                        inGroup = item.groupId != null,
                                        isPrivate = isPrivate,
                                        pictures = pictures,
                                        selected = if (selection.isActive) id in selection else null,
                                        tooltips = tooltips,
                                        onClick = {
                                            if (selection.isActive) choose(listOf(id)) else actions.onSelect(id)
                                        },
                                        onHold = { hold(listOf(id)) }.takeIf { pick == null },
                                        onClose = actions.onClose.takeIf { pick == null },
                                        transition = transition,
                                        onFloat = actions.onFloat.takeIf { pick == null },
                                        pickPlace = pick?.place ?: TabPickPlace.Pane,
                                        onPin = actions.onPin.takeIf { pick == null },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * What of [plan] is composed yet, or null for all of it. A finger that pulls the page in is waiting for
 * the first frame, which has only the card the page goes to, or both pages' in split view. The others come over the next ones, the
 * nearest first, before the page has shrunk enough to show them.
 */
@Composable
private fun rememberArrivals(
    plan: SwitcherPlan,
    transition: TabSwitcherTransition?,
): Set<String>? {
    val first = remember { transition?.onScreen.orEmpty() }
    val order =
        remember {
            if (transition?.pull?.isHeld != true) return@remember null
            val held = plan.places.firstOrNull { it is SwitcherPlace.Card && it.card.isActive }?.bounds
            held?.let {
                plan.places.sortedWith(
                    compareBy(
                        { place -> place.key !in first },
                        { place -> (place.bounds.center - it.center).toOffset().getDistanceSquared() },
                    ),
                )
            }
        }
    // Only as the grid comes in: a plan that changes meanwhile has places this never heard of.
    var count by remember {
        mutableIntStateOf(order?.count { it.key in first }?.coerceAtLeast(1) ?: Int.MAX_VALUE)
    }
    LaunchedEffect(order) {
        while (count < (order?.size ?: 0)) {
            withFrameNanos { }
            count += ARRIVALS_PER_FRAME
        }
        count = Int.MAX_VALUE
    }
    return remember(count) { order?.takeIf { count < it.size }?.take(count)?.mapTo(HashSet()) { it.key } }
}

/**
 * One card or group at [bounds], moving there [from] where it was, if anywhere. One that [isNew] fades
 * in, and one that [isGone] fades out, past touching and reading out.
 */
@Composable
private fun PlacedItem(
    bounds: IntRect,
    from: IntRect?,
    isNew: Boolean,
    isGone: Boolean,
    index: Int,
    metrics: SwitcherMetrics,
    content: @Composable () -> Unit,
) {
    val motion = FetchTheme.motion
    val place = remember(metrics) { Animatable((from ?: bounds).toRect(), Rect.VectorConverter) }
    LaunchedEffect(place, bounds) {
        // The spring the undo bar moves on, as a close moves both.
        if (place.targetValue != bounds.toRect()) place.animateTo(bounds.toRect(), motion.bar(Rect.VisibilityThreshold))
    }
    val alpha = remember { Animatable(if (isNew) 0f else 1f) }
    LaunchedEffect(isGone) { alpha.animateTo(if (isGone) 0f else 1f, motion.quick()) }
    Box(
        Modifier
            .offset { IntOffset(place.value.left.roundToInt(), place.value.top.roundToInt()) }
            .layout { measurable, _ ->
                val size = place.value
                val placeable =
                    measurable.measure(
                        Constraints.fixed(
                            size.width.roundToInt().coerceAtLeast(0),
                            size.height.roundToInt().coerceAtLeast(0),
                        ),
                    )
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }.graphicsLayer { this.alpha = alpha.value.coerceIn(0f, 1f) }
            .then(
                if (isGone) {
                    Modifier
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                do {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    event.changes.forEach { it.consume() }
                                } while (event.changes.any { it.pressed })
                            }
                        }.clearAndSetSemantics {}
                } else {
                    // Read out in the plan's order, a group's header before its cards.
                    Modifier.semantics {
                        isTraversalGroup = true
                        traversalIndex = index.toFloat()
                    }
                },
            ),
        propagateMinConstraints = true,
    ) { content() }
}

/** The finger over the grid, which chooses tabs as it moves on from the one it held. */
@Stable
private class SelectingFinger {
    var isDown = false
    var position = Offset.Zero

    /** How hard it pulls the grid along, from -1 up to 1 down. */
    var pull by mutableFloatStateOf(0f)

    fun lift() {
        isDown = false
        pull = 0f
    }
}

/** What a change of plan leaves to animate: where everything was, and what is on its way out. */
@Stable
private class GridChanges {
    private var plan: SwitcherPlan? = null
    private var metrics: SwitcherMetrics? = null
    private var before: Map<String, SwitcherPlace>? = null
    private val generations = HashMap<String, Int>()

    /** What is gone from the plan and still fading, where it was. */
    val leaving = mutableStateMapOf<String, SwitcherPlace>()

    var scroll: ScrollState? = null

    /** How much further the list has to scroll to keep the header that was tapped under the finger. */
    var toScroll = 0f
    private var held: String? = null

    fun isFor(metrics: SwitcherMetrics): Boolean = metrics == this.metrics

    /** Where [key] was before the change under way. */
    fun before(key: String): SwitcherPlace? = before?.get(key)

    /** The next change is by a tap on [key], which should stay where it is as far as the list can scroll. */
    fun hold(key: String) {
        held = key
    }

    /** Came with the change under way, rather than being scrolled to. */
    fun isNew(key: String): Boolean = before?.containsKey(key) == false

    /** Counts up as something gone comes back, which starts afresh rather than from where it was swiped to. */
    fun generation(key: String): Int = generations[key] ?: 0

    /** While composing, before anything reads it. */
    fun update(
        plan: SwitcherPlan,
        metrics: SwitcherMetrics,
    ) {
        val old = this.plan
        if (old === plan) return
        val resized = metrics != this.metrics
        this.plan = plan
        this.metrics = metrics
        val tapped = held
        held = null
        if (old == null || resized) {
            toScroll = 0f
            settled()
            return
        }
        if (tapped != null) toScroll += old.topOf(tapped) - plan.topOf(tapped)
        val now = plan.places.mapTo(HashSet()) { it.key }
        before = old.places.associateBy { it.key }
        old.places.forEach { if (it.key !in now) leaving[it.key] = it }
        now.forEach { key -> if (leaving.remove(key) != null) generations[key] = generation(key) + 1 }
    }

    fun settled() {
        before = null
        leaving.clear()
    }

    /** How far up [next], for a window of another width, has what the last plan showed lowest, or null without one. */
    fun keptAtBottom(next: SwitcherPlan): Int? {
        val scrolled = scroll?.value ?: return null
        val last = plan?.places?.filter { -it.bounds.bottom >= scrolled }?.maxByOrNull { it.bounds.bottom }
        return next.places
            .firstOrNull { it.key == last?.key }
            ?.let { -it.bounds.bottom }
    }

    private fun SwitcherPlan.topOf(key: String): Int = places.firstOrNull { it.key == key }?.bounds?.top ?: 0
}

/** Four cards of about 240 dp across, with their gaps and the gutters. */
private val GRID_MAX_WIDTH = 1040.dp

/** Two cards take little enough of a frame, and a full screen of them has come before the page is far in. */
private const val ARRIVALS_PER_FRAME = 2

/** This near the controls above or the dock, a finger that selects scrolls the grid, faster the nearer. */
private val SCROLL_ZONE = 72.dp

/** A second, at the fastest. */
private val SCROLL_SPEED = 900.dp
private const val NANOS_PER_SECOND = 1_000_000_000f
