package org.iloni.fetch.ui.split

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.R
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.browser.SplitSide
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.FaviconPlate
import org.iloni.fetch.ui.bar.TabLift
import org.iloni.fetch.ui.bar.TabStripItem
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.rememberFavicon
import org.iloni.fetch.ui.tabs.TabCard
import org.iloni.fetch.ui.tabs.TabPictureContent
import org.iloni.fetch.ui.tabs.TabPictures
import kotlin.math.roundToInt

/** What a tab dragged out of the strip does with the browser. */
internal interface TabDragTarget {
    /** The tab the page on screen is of, and the split view on screen, if any. */
    val activeTabId: String?
    val split: SplitPair?

    /** Opens [tabId] on [side]. False when nothing changed. */
    fun drop(
        tabId: String,
        side: SplitSide,
    ): Boolean

    /** Waits until the dropped tab's page is there to be seen. */
    suspend fun awaitPage(tabId: String)
}

/**
 * A tab on its way from the strip to a side of the screen, like an app out of a dock (spec: Split
 * view). Held, its chip rises into a glass card that follows the finger. Nearing a side, the page
 * on screen makes room there ([SplitView.lean]); far enough in, letting go would open the split
 * ([armed]): the page takes its half and the free one shows where the tab will land. Let go there,
 * the card grows into the new pane, under the bar, whose chip is back at once; anywhere else it goes
 * back to its chip, and the page to its place.
 */
@Stable
internal class TabDrag(
    private val scope: CoroutineScope,
    private val view: SplitView,
) : TabLift {
    enum class Phase { Held, Landing, Returning }

    lateinit var target: TabDragTarget
    var motion = FetchMotion()
    var haptics: FetchHaptics? = null
    var isEnabled by mutableStateOf(false)

    /** How far above its chip a tab has to be for a side to count, in pixels. */
    var reach = 0f

    var tab by mutableStateOf<TabStripItem?>(null)
        private set
    var phase by mutableStateOf(Phase.Held)
        private set
    var chip by mutableStateOf(Rect.Zero)
        private set
    var finger by mutableStateOf(Offset.Zero)
        private set

    /** Whether the tab let go over a side is still on its way into its pane. */
    val isLanding: Boolean get() = tab != null && phase == Phase.Landing

    /** The side it is nearing, or was let go on. */
    var approach by mutableStateOf<SplitApproach?>(null)
        private set

    /** The side letting go would open it on. */
    var armed by mutableStateOf<SplitSide?>(null)
        private set

    /** From its chip, 0, to the card at the finger, 1; and from there to its pane. */
    val risen = Animatable(0f)
    val landed = Animatable(0f)
    val opacity = Animatable(1f)

    /** The chip of a tab that was let go over a side, coming back into the strip. */
    private val chipBack = Animatable(0f)

    /** Where the page area is in the root. */
    var origin = Offset.Zero
    private var running: Job? = null

    override fun chipAlpha(tabId: String): Float =
        when {
            tab?.id != tabId -> 1f

            // The card has left the strip for good: the chip does not wait for it to land.
            phase == Phase.Landing -> chipBack.value

            else -> 0f
        }

    override val isHolding: Boolean get() = tab != null && phase == Phase.Held

    override val offersSides: Boolean get() = isEnabled

    override fun onLift(
        tab: TabStripItem,
        chip: Rect,
        finger: Offset,
    ): Boolean {
        // One that is still landing or going back is let go of at once.
        if (!isEnabled) return false
        running?.cancel()
        clear()
        this.tab = tab
        this.chip = chip.translate(-origin)
        this.finger = finger - origin
        phase = Phase.Held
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
        val near =
            splitApproach(this.finger, view.area, liftedFrom = chip.center.y, reach = reach)
                // Its own side already: there is nowhere to go.
                ?.takeUnless { target.split?.at(it.side) == tab.id }
        approach = near
        val arms = near?.side?.takeIf { splitArms(near.amount, armed = armed == near.side) }
        if (arms != armed) {
            armed = arms
            haptics?.pillSnap()
        }
        view.lean = near?.let { leanFor(tab.id, it, isArmed = arms != null) }
    }

    override fun onRelease() {
        val tab = tab ?: return
        val side = armed
        if (phase != Phase.Held) return
        phase = Phase.Landing
        if (side == null || !target.drop(tab.id, side)) {
            goBack()
            return
        }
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

    override fun onCancel() {
        if (tab != null && phase == Phase.Held) goBack()
    }

    override fun openBeside(
        tab: TabStripItem,
        onLeft: Boolean,
    ): Boolean = isEnabled && target.drop(tab.id, if (onLeft) SplitSide.Left else SplitSide.Right)

    /** The panes are on screen: the page no longer leans, it is in its pane. */
    fun onSplitShown() {
        if (isLanding) view.lean = null
    }

    private fun goBack() {
        phase = Phase.Returning
        armed = null
        approach = null
        view.lean = null
        running?.cancel()
        running =
            scope.launch {
                if (motion.reducedMotion) opacity.snapTo(0f) else move(risen, 0f)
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
        armed = null
        approach = null
        view.lean = null
    }

    private fun leanFor(
        tabId: String,
        near: SplitApproach,
        isArmed: Boolean,
    ): SplitLean {
        // The page's own tab goes to that side itself, and frees the other one.
        val isOwn = target.split == null && tabId == target.activeTabId
        val amount = if (isArmed) 1f else near.amount / ARMED_AMOUNT * UNARMED_LEAN
        return SplitLean(
            vacates = if (isOwn) near.side.opposite else near.side,
            // With reduced motion the page only moves for a side that is chosen, all at once.
            amount = if (motion.reducedMotion && !isArmed) 0f else amount.coerceAtMost(1f),
        )
    }

    companion object {
        /** How much of its way the page goes while the tab only nears a side. */
        const val UNARMED_LEAN = 0.3f
        const val ARMED_AMOUNT = 0.6f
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
): TabDrag {
    val scope = rememberCoroutineScope()
    val drag = remember(scope, view) { TabDrag(scope, view) }
    val motion = FetchTheme.motion
    val haptics = FetchTheme.haptics
    val reach = with(LocalDensity.current) { LIFT_REACH.toPx() }
    drag.target = target
    SideEffect {
        drag.motion = motion
        drag.haptics = haptics
        drag.reach = reach
        drag.isEnabled = enabled
    }
    // Folded, or something opened over the page: the tab goes back.
    LaunchedEffect(drag, enabled) { if (!enabled) drag.onCancel() }
    return drag
}

/** The side the tab would land on: over the page, and under the bar. A picture for the eye alone. */
@Composable
internal fun SplitDropZone(
    drag: TabDrag,
    view: SplitView,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) { if (drag.tab != null) DropZone(drag, view, isPrivate) }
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
        val tab = drag.tab ?: return@Box
        var picture by remember(tab.id) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(tab.id) { picture = pictures.load(tab.id) }
        LiftedCard(drag, view, tab, isPrivate, picture)
    }
}

@Composable
private fun DropZone(
    drag: TabDrag,
    view: SplitView,
    isPrivate: Boolean,
) {
    val lean = view.lean ?: return
    // Where the tab goes is where it is let go, also when it is the page's own and the page goes along.
    val side = drag.approach?.side ?: return
    if (drag.phase != TabDrag.Phase.Held) return
    val colors = FetchTheme.colors
    val motion = FetchTheme.motion
    val accent = if (isPrivate) colors.privateAccent else colors.accent
    val wash = if (isPrivate) colors.privateAccentSubtle else colors.accentSubtle
    val shape = FetchTheme.shapes.card
    val corner = FetchTheme.shapes.radii.card
    // Springs to its place as it arms, however the finger moves.
    val shown = remember { Animatable(0f) }
    val goal = if (drag.armed != null) 1f else lean.amount * WAITING_ZONE
    LaunchedEffect(goal, motion) {
        if (motion.reducedMotion) {
            shown.snapTo(
                goal,
            )
        } else {
            shown.animateTo(goal, motion.bar(FetchMotion.FRACTION_THRESHOLD))
        }
    }
    Box(
        Modifier
            .placedAt {
                val split = drag.target.split
                view.area.bounds(PanePose.pane(side, if (split != null) view.ratio else SplitPair.EVEN))
            }.graphicsLayer {
                val progress = shown.value
                alpha = progress.coerceIn(0f, 1f)
                scaleX = ZONE_SCALE + (1f - ZONE_SCALE) * progress
                scaleY = scaleX
            }.fetchGlassThick(FetchTheme.glass, shape)
            .drawBehind {
                drawRoundRect(wash, cornerRadius = CornerRadius(corner.toPx()))
                val stroke = 2.dp.toPx()
                drawRoundRect(
                    accent,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(corner.toPx() - stroke / 2),
                    style = Stroke(stroke),
                )
            }.clearAndSetSemantics { testTag = SPLIT_DROP_ZONE_TAG },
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
}

@Composable
private fun LiftedCard(
    drag: TabDrag,
    view: SplitView,
    tab: TabStripItem,
    isPrivate: Boolean,
    picture: ImageBitmap?,
) {
    val spacing = FetchTheme.spacing
    val colors = FetchTheme.colors
    val icon = rememberFavicon(tab.url, isPrivate)
    val radii = FetchTheme.shapes.radii

    // Landing, all but the picture folds away, so the picture is where the page is as it gives way to it.
    fun frame() = 1f - drag.landed.value.coerceIn(0f, 1f)
    Column(
        Modifier
            .placedAt { cardBounds(drag, view, Size(CARD_WIDTH.toPx(), CARD_HEIGHT.toPx()), CARD_ABOVE.toPx()) }
            .graphicsLayer { alpha = drag.opacity.value.coerceIn(0f, 1f) }
            .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.card)
            .clearAndSetSemantics { testTag = LIFTED_TAB_TAG }
            .layout { measurable, constraints ->
                val inset = (spacing.pillInset.toPx() * frame()).roundToInt()
                val placeable = measurable.measure(constraints.offset(-inset * 2, -inset * 2))
                layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(inset, inset) }
            },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = (frame() * 2f - 1f).coerceIn(0f, 1f) }
                .layout { measurable, constraints ->
                    // The chip's own height, so the card is the chip as it leaves the strip.
                    val full = CARD_HEADER.roundToPx()
                    val placeable = measurable.measure(constraints.copy(minHeight = full, maxHeight = full))
                    val height = (full * frame()).roundToInt()
                    layout(placeable.width, height) { placeable.place(0, height - full) }
                }.padding(horizontal = spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            if (icon != null) FaviconPlate(icon, size = CARD_ICON)
            Text(
                text = tab.title.ifEmpty { stringResource(R.string.tab_untitled) },
                style = FetchTheme.typography.tabTitle,
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TabPictureContent(
            card = TabCard(tab.id, tab.title, tab.host, isActive = tab.isActive, url = tab.url),
            isPrivate = isPrivate,
            picture = picture,
            modifier =
                Modifier.weight(1f).fillMaxWidth().graphicsLayer {
                    shape = RoundedCornerShape(lerp(radii.card, radii.control, frame()))
                    clip = true
                },
        )
    }
}

/** From the chip to a card above the finger, clear of it, and from there to the pane it lands in. */
private fun cardBounds(
    drag: TabDrag,
    view: SplitView,
    card: Size,
    above: Float,
): Rect {
    val area = view.area
    val left = (drag.finger.x - card.width / 2).coerceIn(0f, (area.width - card.width).coerceAtLeast(0f))
    val top = (drag.finger.y - card.height - above).coerceAtLeast(0f)
    val held = lerp(drag.chip, Rect(Offset(left, top), card), drag.risen.value)
    val side = drag.armed ?: return held
    if (drag.phase != TabDrag.Phase.Landing) return held
    return lerp(held, area.bounds(PanePose.pane(side, view.ratio)), drag.landed.value)
}

/** Measures and places the element at [bounds], read in layout so that following it recomposes nothing. */
internal fun Modifier.placedAt(bounds: androidx.compose.ui.unit.Density.() -> Rect): Modifier =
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
private val CARD_WIDTH = 220.dp
private val CARD_HEIGHT = 168.dp
private val CARD_HEADER = 40.dp
private val CARD_ICON = 24.dp

/** Between the finger and the card, so the card is seen. */
private val CARD_ABOVE = 20.dp
private const val ZONE_SCALE = 0.92f
private const val WAITING_ZONE = 1.6f

const val LIFTED_TAB_TAG = "lifted_tab"
const val SPLIT_DROP_ZONE_TAG = "split_drop_zone"
