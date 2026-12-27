package org.iloni.fetch.ui.split

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.R
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.bar.CHIP_START_PADDING
import org.iloni.fetch.ui.bar.ChipEndGlyph
import org.iloni.fetch.ui.bar.ChipFace
import org.iloni.fetch.ui.bar.ICON_CHIP_START
import org.iloni.fetch.ui.bar.LiftedChip
import org.iloni.fetch.ui.bar.StripTabMenuState
import org.iloni.fetch.ui.bar.TabLift
import org.iloni.fetch.ui.bar.TabStripItem
import org.iloni.fetch.ui.bar.activeBacking
import org.iloni.fetch.ui.bar.chipShowsEnd
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.tabs.TabCard
import org.iloni.fetch.ui.tabs.TabPictureContent
import org.iloni.fetch.ui.tabs.TabPictures
import kotlin.math.roundToInt

/** What a tab dragged out of the strip does with the browser. */
internal interface TabDragTarget {
    /** The tab the page on screen is of, and the split view on screen, if any. */
    val stageTabId: String?
    val split: SplitPair?

    /** Opens [tabId] on [side]. False when nothing changed. */
    fun drop(
        tabId: String,
        side: SplitSlot,
    ): Boolean

    /** Whether [float] would have [tabId] stand in a window at [side] that it isn't in yet. */
    fun canFloatAt(
        tabId: String,
        side: ScreenSide,
    ): Boolean

    /** Whether [tabId] is the one in the window that is out. */
    fun isFloatingOut(tabId: String): Boolean

    /** Has [tabId] float at [side]. False when nothing changed. */
    fun float(
        tabId: String,
        side: ScreenSide,
    ): Boolean

    /** Waits until the dropped tab's page is there to be seen. */
    suspend fun awaitPage(tabId: String)
}

/**
 * A tab on its way from the strip to a side of the screen, like an app out of a dock (spec: Split
 * view). Held, its chip rises into a glass card that follows the finger. Nearing a side, the page
 * on screen makes room there ([SplitView.lean]); far enough in, letting go would open the split
 * ([armed]): the page takes its half and the free one shows where the tab will land. Let go there,
 * the card grows into the new pane, under the bar, whose chip is back at once; anywhere else it turns
 * back into its chip on the way there, wherever that is by then, and the page goes to its place. Let go
 * where it was held, it has its [menu] open over the chip.
 *
 * The page only makes room once the finger has rested over a side. Until then an outline says where the tab would land
 * ([passing]), so that nothing moves on the way to somewhere else.
 *
 * In the middle of either edge is a target of its own, for the tab to float there ([armedFloat]): the page then has the
 * screen back, as the window is to stand over it, and the window's outline grows out of the target. Let go, the card grows
 * into that window. The tab whose window is out already goes back into its chip, and the window itself crosses the screen.
 */
@Stable
internal class TabDrag(
    private val scope: CoroutineScope,
    private val view: SplitView,
    /** Opens as a tab is let go where it was held. */
    private val menu: StripTabMenuState = StripTabMenuState(),
) : TabLift {
    enum class Phase { Held, Landing, Returning }

    lateinit var target: TabDragTarget
    var motion = FetchMotion()
    var haptics: FetchHaptics? = null

    /** Whether a tab can be carried out of the strip. Where pages cannot be cut to make room, holding one only opens its menu. */
    var isEnabled by mutableStateOf(false)
    var opensMenu by mutableStateOf(false)

    /** How far a finger may go from where it held a tab and still have stayed there, in pixels. */
    var stillness = 0f
    private var heldAt = Offset.Zero
    private var hasMoved = false

    /** How far above its chip a tab has to be for a side to count, in pixels. */
    var reach = 0f

    var tab by mutableStateOf<TabStripItem?>(null)
        private set
    var phase by mutableStateOf(Phase.Held)
        private set

    /** Its chip as the strip has it now, which it goes back to. */
    private var chip by mutableStateOf<LiftedChip?>(null)
    var finger by mutableStateOf(Offset.Zero)
        private set

    /** Whether the tab let go over a side is still on its way into its pane. */
    val isLanding: Boolean get() = tab != null && phase == Phase.Landing

    /** The side letting go would open it on, for which the page makes room. */
    var armed by mutableStateOf<SplitSlot?>(null)
        private set

    /** The side letting go would open it on, though the finger may only be passing over it. */
    var passing by mutableStateOf<SplitSlot?>(null)
        private set

    /** Where the finger last stopped or turned up, and whether it has been about there for [REST_MS]. */
    private var restsAt = Offset.Zero
    private var isResting = false
    private var resting: Job? = null

    /** How far a finger may go and still rest, in pixels. */
    var restReach = 0f

    /** The side letting go would have it float at, instead. Landing, the one that it does. */
    var armedFloat by mutableStateOf<ScreenSide?>(null)
        private set

    /** The sides it can float at. */
    var floatSides by mutableStateOf(emptySet<ScreenSide>())
        private set

    /** Whether it is clear of the strip, from where on the targets at the edges show. */
    var isLifted by mutableStateOf(false)
        private set

    /** Where the window of a tab that floats at a side is, in the page area. */
    var windowAt: (ScreenSide) -> Rect = { Rect.Zero }

    /** Whether the card that lands in the window has got there, for the page to be under it. */
    private var isInWindow by mutableStateOf(false)

    /** Whether the window is to be out of the way: another tab is about to have it, or is on its way there. */
    val clearsWindow: Boolean
        get() =
            armedFloat != null && !isInWindow &&
                tab?.let { phase == Phase.Landing || !target.isFloatingOut(it.id) } == true

    /** How deep the targets at the edges are, and how much further out one lets go of a tab again, in pixels. */
    var floatDepth = 0f
    var floatSlack = 0f

    /** From its chip, 0, to the card at the finger, 1; and from there to its pane or window. */
    val risen = Animatable(0f)
    val landed = Animatable(0f)
    val opacity = Animatable(1f)

    /** The chip coming back into the strip, once its tab was let go. */
    private val chipBack = Animatable(0f)

    /** Where the page area is in the root. */
    var origin = Offset.Zero
    private var liftedFrom = 0f
    private var running: Job? = null

    override fun chipAlpha(tabId: String): Float =
        when {
            tab?.id != tabId -> 1f

            // Landing, the card has left the strip for good: the chip does not wait for it.
            phase != Phase.Held -> chipBack.value

            else -> 0f
        }

    /** The tab as its chip shows it now; landing, it has left that behind and stays as it was. */
    val shownTab: TabStripItem? get() = tab?.let { if (phase == Phase.Landing) it else chip?.tab ?: it }

    /** Where its chip is in the page area. Read in layout, it follows the strip. */
    fun chipBounds(): Rect = chip?.bounds()?.translate(-origin) ?: Rect.Zero

    override val isHolding: Boolean get() = tab != null && phase == Phase.Held

    override val offersSides: Boolean get() = isEnabled

    override fun onLift(
        chip: LiftedChip,
        finger: Offset,
    ): Boolean {
        if (!isEnabled) {
            if (!opensMenu) return false
            haptics?.holdArm()
            menu.open(chip.tab, chip.bounds().translate(-origin))
            return true
        }
        // One that is still landing or going back is let go of at once.
        running?.cancel()
        clear()
        tab = chip.tab
        this.chip = chip
        liftedFrom = chipBounds().center.y
        this.finger = finger - origin
        heldAt = this.finger
        hasMoved = false
        phase = Phase.Held
        awaitRest()
        floatSides = ScreenSide.entries.filterTo(mutableSetOf()) { target.canFloatAt(chip.tab.id, it) }
        haptics?.holdArm()
        running =
            scope.launch {
                risen.snapTo(0f)
                landed.snapTo(0f)
                opacity.snapTo(1f)
                chipBack.snapTo(0f)
                move(risen, 1f)
            }
        return true
    }

    override fun onMove(finger: Offset) {
        val tab = tab ?: return
        if (phase != Phase.Held) return
        this.finger = finger - origin
        if ((this.finger - heldAt).getDistance() > stillness) hasMoved = true
        isLifted = liftedFrom - this.finger.y >= reach
        if ((this.finger - restsAt).getDistance() > restReach) awaitRest()
        aim(tab)
    }

    /** The finger is on its way again, until it has stayed where it is now. */
    private fun awaitRest() {
        restsAt = finger
        isResting = false
        resting?.cancel()
        resting =
            scope.launch {
                delay(REST_MS)
                isResting = true
                tab?.takeIf { phase == Phase.Held }?.let(::aim)
            }
    }

    /** What letting go of [tab] here would do. */
    private fun aim(tab: TabStripItem) {
        val floats =
            floatApproach(finger, view.area, armedFloat, floatDepth, floatSlack)
                ?.takeIf { isLifted && it in floatSides }
        // Off an edge's target it is on its way too, however slowly.
        if (floats == null && armedFloat != null) awaitRest()
        val over =
            splitApproach(finger, view.area, liftedFrom = liftedFrom, reach = reach)
                // Its own side already: there is nowhere to go.
                ?.takeUnless { floats != null || target.split?.at(it.side) == tab.id }
                ?.takeIf { splitArms(it.amount, armed = it.side == armed || it.side == passing) }
                ?.side
        val arms = over?.takeIf { isResting || it == armed }
        passing = over.takeIf { arms == null }
        if (arms != armed || floats != armedFloat) {
            armed = arms
            armedFloat = floats
            haptics?.pillSnap()
        }
        view.lean = arms?.let { leanFor(tab.id, it) }
    }

    override fun onRelease() {
        val tab = tab ?: return
        // A quick one need not wait for the page.
        val side = armed ?: passing
        if (phase != Phase.Held) return
        resting?.cancel()
        armedFloat?.let {
            floatAt(tab, it)
            return
        }
        phase = Phase.Landing
        if (side == null || !target.drop(tab.id, side)) {
            if (!hasMoved && opensMenu) menu.open(tab, chipBounds())
            goBack()
            return
        }
        armed = side
        passing = null
        haptics?.confirm()
        running?.cancel()
        running =
            scope.launch {
                launch { fade(chipBack, 1f) }
                val page = launch { withTimeoutOrNull(PAGE_WAIT_MS) { target.awaitPage(tab.id) } }
                if (!motion.reducedMotion) {
                    launch { risen.animateTo(1f, motion.quick()) }
                    launch { landed.animateTo(1f, motion.pane(FetchMotion.FRACTION_THRESHOLD)) }
                    // The spring's last few pixels go by under the fade.
                    snapshotFlow { landed.value }.first { it >= NEARLY_LANDED }
                }
                page.join()
                fade(opacity, 0f)
                clear()
            }
        // Until the panes are composed, the page stays as it leans; then its pane is its place.
        scope.launch {
            delay(LEAN_HOLD_MS)
            if (isLanding) view.lean = null
        }
    }

    private fun floatAt(
        tab: TabStripItem,
        side: ScreenSide,
    ) {
        // The window it is in goes there by itself, and the card has no part in that.
        val crosses = target.isFloatingOut(tab.id)
        if (!crosses) phase = Phase.Landing
        val floats = target.float(tab.id, side)
        if (floats) haptics?.confirm()
        if (crosses || !floats) {
            goBack()
            return
        }
        running?.cancel()
        running =
            scope.launch {
                launch { fade(chipBack, 1f) }
                val page = launch { withTimeoutOrNull(PAGE_WAIT_MS) { target.awaitPage(tab.id) } }
                if (!motion.reducedMotion) {
                    launch { risen.animateTo(1f, motion.quick()) }
                    launch { landed.animateTo(1f, motion.pane(FetchMotion.FRACTION_THRESHOLD)) }
                    snapshotFlow { landed.value }.first { it >= NEARLY_LANDED }
                }
                isInWindow = true
                page.join()
                fade(opacity, 0f)
                clear()
            }
    }

    override fun onCancel() {
        if (tab != null && phase == Phase.Held) goBack()
    }

    override fun openBeside(
        tab: TabStripItem,
        onLeft: Boolean,
    ): Boolean = isEnabled && target.drop(tab.id, if (onLeft) SplitSlot.First else SplitSlot.Second)

    /** The panes are on screen: the page no longer leans, it is in its pane. */
    fun onSplitShown() {
        if (isLanding) view.lean = null
    }

    private fun goBack() {
        phase = Phase.Returning
        resting?.cancel()
        armed = null
        armedFloat = null
        passing = null
        view.lean = null
        running?.cancel()
        running =
            scope.launch {
                if (motion.reducedMotion) {
                    opacity.snapTo(0f)
                } else {
                    move(risen, 0f)
                    // By now it looks just as its chip does, unless the strip shows only part of that, or none.
                    if (chip?.isWhole != true) {
                        launch { fade(chipBack, 1f) }
                        fade(opacity, 0f)
                    }
                }
                clear()
            }
    }

    private suspend fun move(
        what: Animatable<Float, *>,
        to: Float,
    ) {
        if (motion.reducedMotion) what.snapTo(to) else what.animateTo(to, motion.bar(FetchMotion.FRACTION_THRESHOLD))
    }

    private suspend fun fade(
        what: Animatable<Float, *>,
        to: Float,
    ) {
        if (motion.reducedMotion) what.snapTo(to) else what.animateTo(to, motion.quick())
    }

    private fun clear() {
        tab = null
        chip = null
        armedFloat = null
        isInWindow = false
        floatSides = emptySet()
        isLifted = false
        resting?.cancel()
        armed = null
        passing = null
        view.lean = null
    }

    private fun leanFor(
        tabId: String,
        side: SplitSlot,
    ): SplitLean {
        // The page's own tab goes to that side itself, and frees the other one.
        val isOwn = target.split == null && tabId == target.stageTabId
        return SplitLean(vacates = if (isOwn) side.opposite else side, amount = 1f)
    }

    companion object {
        /** How long a finger stays over a side before the page makes room there. */
        const val REST_MS = 180L
        const val NEARLY_LANDED = 0.92f

        /** From when the tab is let go. */
        const val PAGE_WAIT_MS = 600L
        const val LEAN_HOLD_MS = 150L
    }
}

@Composable
internal fun rememberTabDrag(
    view: SplitView,
    target: TabDragTarget,
    enabled: Boolean,
    menu: StripTabMenuState = remember { StripTabMenuState() },
    opensMenu: Boolean = false,
): TabDrag {
    val scope = rememberCoroutineScope()
    val drag = remember(scope, view, menu) { TabDrag(scope, view, menu) }
    val motion = FetchTheme.motion
    val haptics = FetchTheme.haptics
    val density = LocalDensity.current
    val reach = with(density) { LIFT_REACH.toPx() }
    val stillness = with(density) { STILLNESS.toPx() }
    val restReach = with(density) { REST_REACH.toPx() }
    val floatDepth = with(density) { FLOAT_DEPTH.toPx() }
    val floatSlack = with(density) { FLOAT_SLACK.toPx() }
    drag.target = target
    SideEffect {
        drag.motion = motion
        drag.haptics = haptics
        drag.reach = reach
        drag.floatDepth = floatDepth
        drag.floatSlack = floatSlack
        drag.stillness = stillness
        drag.restReach = restReach
        drag.isEnabled = enabled
        drag.opensMenu = opensMenu
    }
    LaunchedEffect(menu, opensMenu) { if (!opensMenu) menu.dismiss() }
    // Folded, or something opened over the page: the tab goes back.
    LaunchedEffect(drag, enabled) { if (!enabled) drag.onCancel() }
    return drag
}

/** The side the tab would land on, and the edges it could float at: over the page, and under the bar. A picture for the eye alone. */
@Composable
internal fun SplitDropZone(
    drag: TabDrag,
    view: SplitView,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) {
        if (drag.tab == null) return@Box
        for (side in SplitSlot.entries) DropZone(drag, view, side, isPrivate)
        for (side in ScreenSide.entries) if (side in drag.floatSides) FloatZone(drag, view, side, isPrivate)
    }
}

/**
 * The card under the finger, over everything; once let go over a side it is on its way to being a page,
 * and passes under whatever comes after this in its parent, as pages do. A picture for the eye alone.
 */
@Composable
internal fun TabDragLayer(
    drag: TabDrag,
    view: SplitView,
    isPrivate: Boolean,
    pictures: TabPictures,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize().zIndex(if (drag.isLanding) 0f else 1f)) {
        val tab = drag.shownTab ?: return@Box
        var picture by remember(tab.id) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(tab.id) { picture = pictures.load(tab.id) }
        LiftedCard(drag, view, tab, isPrivate, picture)
    }
}

/** Where a tab let go of on [side] would land: an outline while the finger only passes, and glass once the page makes room. */
@Composable
private fun DropZone(
    drag: TabDrag,
    view: SplitView,
    side: SplitSlot,
    isPrivate: Boolean,
) {
    if (drag.phase != TabDrag.Phase.Held) return
    val colors = FetchTheme.colors
    val motion = FetchTheme.motion
    val accent = if (isPrivate) colors.privateAccent else colors.accent
    val wash = if (isPrivate) colors.privateAccentSubtle else colors.accentSubtle
    val shape = FetchTheme.shapes.card
    val corner = FetchTheme.shapes.radii.card
    // Springs to its place as it arms, however the finger moves.
    val shown = remember { Animatable(0f) }
    val outlined = remember { Animatable(0f) }
    val isArmed = drag.armed == side
    val isThere = isArmed || drag.passing == side
    LaunchedEffect(isArmed, isThere, motion) {
        val glass = if (isArmed) 1f else 0f
        val line =
            if (isArmed) {
                1f
            } else if (isThere) {
                PASSED_LINE
            } else {
                0f
            }
        if (motion.reducedMotion) {
            shown.snapTo(glass)
            outlined.snapTo(line)
        } else {
            launch { shown.animateTo(glass, motion.bar(FetchMotion.FRACTION_THRESHOLD)) }
            launch { outlined.animateTo(line, motion.quick(FetchMotion.FRACTION_THRESHOLD)) }
        }
    }

    Box(
        Modifier.placedAt {
            val split = drag.target.split
            view.area.bounds(PanePose.pane(side, if (split != null) view.ratio else SplitPair.EVEN))
        },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = shown.value.coerceIn(0f, 1f) }
                .fetchGlassThick(FetchTheme.glass, shape)
                .drawBehind { drawRoundRect(wash, cornerRadius = CornerRadius(corner.toPx())) }
                .clearAndSetSemantics { if (isArmed) testTag = SPLIT_DROP_ZONE_TAG },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.sm),
            ) {
                Icon(
                    FetchIcons.SplitView,
                    contentDescription = null,
                    tint = colors.content,
                    modifier = Modifier.size(32.dp),
                )
                Text(
                    text = stringResource(R.string.split_drop_here),
                    style = FetchTheme.typography.label,
                    color = colors.content,
                )
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val stroke = 2.dp.toPx()
                    drawRoundRect(
                        accent,
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = Size(size.width - stroke, size.height - stroke),
                        cornerRadius = CornerRadius(corner.toPx() - stroke / 2),
                        alpha = outlined.value.coerceIn(0f, 1f),
                        style = Stroke(stroke),
                    )
                }.clearAndSetSemantics { if (isThere && !isArmed) testTag = SPLIT_PASSED_ZONE_TAG },
        )
    }
}

/** Where a tab can be let go of to float at [side]. */
@Composable
private fun FloatZone(
    drag: TabDrag,
    view: SplitView,
    side: ScreenSide,
    isPrivate: Boolean,
) {
    if (drag.phase != TabDrag.Phase.Held) return
    val motion = FetchTheme.motion
    val shown = remember { Animatable(0f) }
    val grown = remember { Animatable(0f) }
    val isArmed = drag.armedFloat == side
    val isOther = !isArmed && (drag.armed != null || drag.armedFloat != null)
    val goal =
        when {
            !drag.isLifted -> 0f
            isOther -> OTHER_FLOAT_ZONE
            else -> 1f
        }
    LaunchedEffect(goal, motion) {
        if (motion.reducedMotion) shown.snapTo(goal) else shown.animateTo(goal, motion.quick())
    }
    LaunchedEffect(isArmed, motion) {
        val to = if (isArmed) 1f else 0f
        if (motion.reducedMotion) grown.snapTo(to) else grown.animateTo(to, motion.bar(FetchMotion.FRACTION_THRESHOLD))
    }
    FloatTarget(
        side = side,
        area = view.area,
        window = { drag.windowAt(side) },
        isPrivate = isPrivate,
        tag = if (isArmed) FLOAT_DROP_ZONE_TAG else floatTargetTag(side),
        shown = { shown.value },
        grown = { grown.value },
    )
}

/**
 * Where a page would float at [side]: a tab of glass at the middle of the edge, that grows into the outline of its [window]
 * once the finger is over it. How much there is of it, [shown], and how far it has [grown] is read while laying out and drawing.
 */
@Composable
internal fun FloatTarget(
    side: ScreenSide,
    area: PaneArea,
    window: () -> Rect,
    isPrivate: Boolean,
    tag: String,
    shown: () -> Float,
    grown: () -> Float,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val accent = if (isPrivate) colors.privateAccent else colors.accent
    val wash = if (isPrivate) colors.privateAccentSubtle else colors.accentSubtle
    val radii = FetchTheme.shapes.radii
    val latestGrown by rememberUpdatedState(grown)

    fun armed() = latestGrown().coerceIn(0f, 1f)
    val shape = remember(side, radii) { FloatZoneShape(side, radii.card, radii.dockedSheet, ::armed) }
    Box(
        modifier
            .placedAt { lerp(floatZone(area, side), window(), grown()) }
            .fetchGlassFade { shown().coerceIn(0f, 1f) }
            .fetchGlassThick(FetchTheme.glass, shape)
            .drawBehind {
                if (armed() == 0f) return@drawBehind
                val stroke = 2.dp.toPx()
                val corner = lerp(radii.card, radii.dockedSheet, armed()).toPx()
                drawRoundRect(wash, cornerRadius = CornerRadius(corner), alpha = armed())
                drawRoundRect(
                    accent,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(corner - stroke / 2),
                    alpha = armed(),
                    style = Stroke(stroke),
                )
            }.clearAndSetSemantics { testTag = tag },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            FetchIcons.FloatingWindow,
            contentDescription = null,
            tint = colors.content,
            modifier =
                Modifier
                    .offset {
                        val covered = if (side == ScreenSide.Left) area.insetLeft else -area.insetRight
                        IntOffset((covered / 2 * (1f - armed())).roundToInt(), 0)
                    }.size(24.dp),
        )
    }
}

/**
 * Where the target at [side] is until the finger is over it: right at the edge, about the middle of the height. It is
 * as much wider as the system has of the edge there, such as a camera's cutout, which its icon stays clear of.
 */
private fun Density.floatZone(
    area: PaneArea,
    side: ScreenSide,
): Rect {
    val covered = if (side == ScreenSide.Left) area.insetLeft else area.insetRight
    val size = Size(FLOAT_ZONE_WIDTH.toPx() + covered, FLOAT_ZONE_HEIGHT.toPx())
    val left = if (side == ScreenSide.Left) 0f else area.width - size.width
    return Rect(Offset(left, (area.height - size.height) / 2), size)
}

/** Round only on the side away from the screen's edge, until it is a [window]'s, away from there. */
private class FloatZoneShape(
    private val side: ScreenSide,
    private val card: Dp,
    private val window: Dp,
    private val armed: () -> Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline =
        with(density) {
            val inner = CornerRadius(lerp(card, window, armed()).toPx())
            val outer = CornerRadius(window.toPx() * armed())
            val (left, right) = if (side == ScreenSide.Left) outer to inner else inner to outer
            Outline.Rounded(RoundRect(size.toRect(), left, right, right, left))
        }
}

/**
 * The tab as it is carried: a card of glass with its picture under what its chip shows, which is all that
 * is left of it at the chip. On the way back the picture folds away and the active tab's glass takes the color
 * of its backing in the strip; over the strip, whose own glass is behind it by then, the glass thins out. What
 * the chip shows stays the same throughout, so there is nothing to see as the strip's own chip takes over.
 */
@Composable
private fun LiftedCard(
    drag: TabDrag,
    view: SplitView,
    tab: TabStripItem,
    isPrivate: Boolean,
    picture: ImageBitmap?,
) {
    val spacing = FetchTheme.spacing
    val radii = FetchTheme.shapes.radii
    val density = LocalDensity.current
    val shape =
        remember(spacing, radii) { LiftedShape(spacing.touchTarget, chip = radii.pillInner, card = radii.card) }
    val hasEnd by remember(drag, tab, density) {
        derivedStateOf { chipShowsEnd(tab, with(density) { drag.chipBounds().width.toDp() }) }
    }
    val end = animateFloatAsState(if (hasEnd) 1f else 0f, FetchTheme.motion.quick(), label = "liftedEnd")

    // The spring swings past both ends.
    fun risen() = drag.risen.value.coerceIn(0f, 1f)

    // Landing, all but the picture folds away, so the picture is where the page is as it gives way to it.
    fun frame() = 1f - drag.landed.value.coerceIn(0f, 1f)
    Box(
        Modifier
            .placedAt { cardBounds(drag, view) }
            // Once it has made way the chip shows, which may be a frame before this is out of the composition.
            .graphicsLayer { alpha = if (drag.tab == null) 0f else drag.opacity.value.coerceIn(0f, 1f) }
            .clearAndSetSemantics { testTag = LIFTED_TAB_TAG },
    ) {
        Box(
            Modifier
                .matchParentSize()
                // Whole for as long as any of the title is over the page, which can be of any color.
                .fetchGlassFade {
                    with(density) {
                        val above = drag.chipBounds().top - cardBounds(drag, view).top
                        (above / GLASS_THINS_FROM.toPx()).coerceIn(0f, 1f)
                    }
                }.fetchGlassThick(FetchTheme.glass, shape)
                .then(if (tab.isActive) Modifier.activeBacking(isPrivate) { 1f - risen() } else Modifier),
        )
        Box(Modifier.matchParentSize().clip(shape)) {
            TabPictureContent(
                card = TabCard(tab.id, tab.title, tab.host, isActive = tab.isActive, url = tab.url),
                isPrivate = isPrivate,
                picture = picture,
                modifier =
                    Modifier
                        .layout { measurable, constraints ->
                            val inset = (spacing.pillInset.toPx() * frame()).roundToInt()
                            val top = ((spacing.touchTarget - spacing.pillInset).toPx() * frame()).roundToInt()
                            val width = (constraints.maxWidth - inset * 2).coerceAtLeast(0)
                            val height = (constraints.maxHeight - top - inset).coerceAtLeast(0)
                            val placeable = measurable.measure(Constraints.fixed(width, height))
                            layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(inset, top) }
                        }.graphicsLayer {
                            alpha = ((risen() - PICTURE_TO) / (PICTURE_FROM - PICTURE_TO)).coerceIn(0f, 1f)
                            this.shape = RoundedCornerShape(lerp(radii.card, radii.control, frame()))
                            clip = true
                        },
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = (frame() * 2f - 1f).coerceIn(0f, 1f) }
                    .layout { measurable, constraints ->
                        // As high as the chip, over the picture's top inset.
                        val full = spacing.touchTarget.roundToPx()
                        val placeable = measurable.measure(constraints.copy(minHeight = full, maxHeight = full))
                        val folded = (spacing.touchTarget - spacing.pillInset).toPx() * (1f - frame())
                        layout(placeable.width, full) { placeable.place(0, -folded.roundToInt()) }
                    },
            ) {
                ChipFace(
                    tab = tab,
                    isPrivate = isPrivate,
                    endShare = { end.value * (1f - risen()) },
                    modifier = Modifier.matchParentSize(),
                    // The card has room for the title that the chip may have gone without.
                    titleShare = { if (tab.asIcon) risen() else 1f },
                    start = { lerp(if (tab.asIcon) ICON_CHIP_START else CHIP_START_PADDING, spacing.md, risen()) },
                )
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .size(spacing.touchTarget)
                        // Once the title has made room for it.
                        .graphicsLayer { alpha = end.value * (1f - risen() / END_FROM).coerceAtLeast(0f) },
                    contentAlignment = Alignment.Center,
                ) {
                    ChipEndGlyph(exitsSplit = tab.inSplit)
                }
            }
        }
    }
}

/** The [chip]'s corners at [chipHeight], and the [card]'s at its own, by how high it is on the way. */
private data class LiftedShape(
    val chipHeight: Dp,
    val chip: Dp,
    val card: Dp,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline =
        with(density) {
            val risen = (size.height - chipHeight.toPx()) / (CARD_HEIGHT - chipHeight).toPx()
            val corner = lerp(chip, card, risen.coerceIn(0f, 1f)).toPx()
            Outline.Rounded(RoundRect(size.toRect(), CornerRadius(corner)))
        }
}

/** From the chip to a card above the finger, clear of it, and from there to the pane or window it lands in. */
private fun Density.cardBounds(
    drag: TabDrag,
    view: SplitView,
): Rect {
    val area = view.area
    val card = Size(CARD_WIDTH.toPx(), CARD_HEIGHT.toPx())
    val left = (drag.finger.x - card.width / 2).coerceIn(0f, (area.width - card.width).coerceAtLeast(0f))
    val top = (drag.finger.y - card.height - CARD_ABOVE.toPx()).coerceAtLeast(0f)
    val held = lerp(drag.chipBounds(), Rect(Offset(left, top), card), drag.risen.value)
    if (drag.phase != TabDrag.Phase.Landing) return held
    drag.armedFloat?.let { return lerp(held, drag.windowAt(it), drag.landed.value) }
    val side = drag.armed ?: return held
    return lerp(held, area.bounds(PanePose.pane(side, view.ratio)), drag.landed.value)
}

/** Measures and places the element at [bounds], read in layout so that following it recomposes nothing. */
internal fun Modifier.placedAt(bounds: Density.() -> Rect): Modifier =
    layout { measurable, constraints ->
        val at = bounds()
        val placeable =
            measurable.measure(
                Constraints.fixed(at.width.roundToInt().coerceAtLeast(0), at.height.roundToInt().coerceAtLeast(0)),
            )
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.place(at.left.roundToInt(), at.top.roundToInt())
        }
    }

private val LIFT_REACH = 72.dp
private val STILLNESS = 16.dp
private val REST_REACH = 16.dp
private val CARD_WIDTH = 220.dp
private val CARD_HEIGHT = 168.dp

/** Between the finger and the card, so the card is seen. */
private val CARD_ABOVE = 20.dp

/** How far above its chip the card's glass starts to thin out: with its title at the strip's edge. */
private val GLASS_THINS_FROM = 24.dp

/** Between which its picture fades: gone before the card is too low to show any. */
private const val PICTURE_FROM = 0.6f
private const val PICTURE_TO = 0.15f

/** Where the chip's end button starts to show. */
private const val END_FROM = 0.5f

/** How much there is of its outline while the finger only passes over it. */
private const val PASSED_LINE = 0.5f

/** The targets at the edges: how far in one takes the finger, and lets go of it again, and how large it is drawn. */
internal val FLOAT_DEPTH = 88.dp
internal val FLOAT_SLACK = 16.dp
private val FLOAT_ZONE_WIDTH = 48.dp
private val FLOAT_ZONE_HEIGHT = 140.dp

/** How much is left of one while the finger is over something else. */
private const val OTHER_FLOAT_ZONE = 0.3f

const val FLOAT_DROP_ZONE_TAG = "float_drop_zone"

fun floatTargetTag(side: ScreenSide) = "float_target_${side.name}"

const val LIFTED_TAB_TAG = "lifted_tab"
const val SPLIT_DROP_ZONE_TAG = "split_drop_zone"
const val SPLIT_PASSED_ZONE_TAG = "split_passed_zone"
