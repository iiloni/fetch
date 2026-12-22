package org.iloni.fetch.ui.tabs

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineSession

/**
 * A new tab's page growing out of what opened it: the bar's pill, or the tab switcher's New tab
 * button. Its surface starts as that control's shape and opens to the whole screen, carrying the
 * wordmark and shortcuts up with it, over what was there before, which stays until it is covered.
 *
 * There is one new tab page, the real one, under the switcher and over the last tab's page. It
 * is cut to the growing shape ([newTabSurface]), and whatever is drawn above it lets it through
 * in the same shape ([underNewTab]), so nothing is swapped at the end. With reduced motion
 * nothing grows or moves: the page fades in and what it covers fades out. Both ways in take the
 * switcher's own curve (`FetchMotion.zoom`), which keeps moving until the page is all over the screen.
 */
@Stable
class NewTabEntrance internal constructor(
    generation: Int = 0,
) {
    /** One new tab on its way in. */
    internal class Flight(
        /** The control it grows out of, in the root's pixels, or null to rise from the bottom edge. */
        val from: Rect?,
        val fromSwitcher: Boolean,
        /** The new tab, when it opens over the page of [overTab] rather than under the switcher. */
        val tabId: String?,
        val overTab: String?,
        /** The page it opens over, which stays on screen until the new one covers it. */
        val overPage: EngineSession?,
        /** A new tab page is what it opens over: that one stays under the new one meanwhile. */
        val overNewTab: Boolean,
        /** Shared with a second tab opened before this one has settled, which joins in. */
        val progress: Animatable<Float, AnimationVector1D> = Animatable(0f),
    )

    internal var flight by mutableStateOf<Flight?>(null)
        private set

    /** With reduced motion the page only fades. */
    internal var fades by mutableStateOf(false)

    /**
     * Counts new tab pages opened over another, so each is drawn afresh over the last one, which
     * keeps what it shows (its shortcuts, already read).
     */
    internal var generation by mutableIntStateOf(generation)
        private set

    /** The whole area the page opens to, in the root's pixels. */
    internal var stage by mutableStateOf(Rect.Zero)

    val isRunning: Boolean get() = flight != null

    /** Whether the new tab is leaving the switcher, which makes way for it. */
    internal val leavesSwitcher: Boolean get() = flight?.fromSwitcher == true

    /** How far in the page is: 0 at the control, 1 all over the screen. Read it while drawing. */
    internal val fraction: Float get() = flight?.progress?.value?.coerceIn(0f, 1f) ?: 1f

    /** The new tab pages to draw, from the bottom up, by generation. */
    internal val pages: List<Int>
        get() = if (flight?.overNewTab == true) listOf(generation - 1, generation) else listOf(generation)

    /**
     * Starts the new tab [tabId] at the bar's [pill], over [overTab]: its [overPage] or, if
     * [overNewTab], its new tab page. One opened before the last has settled takes over where that
     * one is.
     */
    internal fun beginFromBar(
        pill: Rect,
        tabId: String,
        overTab: String?,
        overPage: EngineSession?,
        overNewTab: Boolean,
    ) {
        val current = flight?.takeUnless { it.fromSwitcher }
        if (current != null) {
            flight =
                with(current) { Flight(from, fromSwitcher, tabId, overTab, overPage, overNewTab, progress) }
            return
        }
        if (overNewTab) generation++
        flight = Flight(pill.takeUnless { it.isEmpty }, false, tabId, overTab, overPage, overNewTab)
    }

    /** Starts at the switcher's New tab [button]; the switcher runs it as it leaves ([run]). */
    internal fun beginFromSwitcher(button: Rect?) {
        flight = Flight(button?.takeUnless { it.isEmpty }, true, null, null, null, overNewTab = false)
    }

    /** Lets go of [flight], or of the one that has joined it; never of another begun since. */
    internal fun end(flight: Flight?) {
        if (flight != null && this.flight?.progress === flight.progress) this.flight = null
    }

    /**
     * The page to keep on screen while [activeTabId] is showing: the one the new tab opens over,
     * until that is covered. None once some other tab is.
     */
    internal fun pageUnder(activeTabId: String?): EngineSession? =
        flight?.takeIf { activeTabId == it.tabId || activeTabId == it.overTab }?.overPage

    /** Where the page shows now, in the root's pixels; null while it has the whole screen. */
    internal fun bounds(): Rect? {
        val flight = flight ?: return null
        if (fades || stage.isEmpty) return null
        val from = flight.from ?: Rect(stage.left, stage.bottom, stage.right, stage.bottom)
        return lerp(from, stage, fraction)
    }

    /** The surface is solid almost at once: only its first frames blend with what it grows from. */
    internal val surfaceAlpha: Float
        get() = if (flight == null || fades) fraction else (fraction / SURFACE_SOLID).coerceAtMost(1f)

    /** The wordmark and shortcuts come in once the surface has room for them. */
    internal val contentAlpha: Float
        get() = if (fades) 1f else ((fraction - CONTENT_FROM) / (CONTENT_SOLID - CONTENT_FROM)).coerceIn(0f, 1f)

    internal companion object {
        /** The generation outlives the activity, as what a page saves is kept under it. */
        val Saver = Saver<NewTabEntrance, Int>(save = { it.generation }, restore = { NewTabEntrance(it) })
    }
}

/** The screen's [NewTabEntrance]. */
@Composable
internal fun rememberNewTabEntrance(): NewTabEntrance {
    val entrance = rememberSaveable(saver = NewTabEntrance.Saver) { NewTabEntrance() }
    entrance.fades = FetchTheme.motion.reducedMotion
    return entrance
}

/**
 * Runs the entrances that start at the bar; the switcher runs its own as it leaves. Each waits
 * for its tab to be [showing], the tab whose new tab page is composed, so the page's first frame
 * is the first of its way in. Whatever comes of the tab meanwhile, the entrance ends.
 */
@Composable
internal fun RunNewTabEntrance(
    entrance: NewTabEntrance,
    showing: String?,
) {
    val motion = FetchTheme.motion
    val latestShowing by rememberUpdatedState(showing)
    val started = entrance.flight?.takeUnless { it.fromSwitcher }
    // By its progress: a second tab that joins the one under way does not start it over.
    LaunchedEffect(entrance, started?.progress) {
        if (started == null) return@LaunchedEffect
        try {
            withTimeoutOrNull(PAGE_TIMEOUT_MS) {
                snapshotFlow { latestShowing != null && latestShowing == entrance.flight?.tabId }.first { it }
            } ?: return@LaunchedEffect
            started.progress.animateTo(1f, if (motion.reducedMotion) motion.quick() else motion.zoom())
        } finally {
            entrance.end(started)
        }
    }
}

/** Tells [entrance] the area new tab pages open to: goes on something as large as the page. */
internal fun Modifier.newTabStage(entrance: NewTabEntrance?): Modifier =
    if (entrance == null) {
        this
    } else {
        onPlaced { entrance.stage = Rect(it.positionInRoot(), it.size.toSize()) }
    }

/** Cuts a new tab page's surface to the shape it has on its way in, with a hairline around it. */
@Composable
internal fun Modifier.newTabSurface(entrance: NewTabEntrance?): Modifier {
    if (entrance == null || !entrance.isRunning) return this
    val radius = FetchTheme.shapes.radii.pill
    val edge = FetchTheme.colors.border
    return graphicsLayer {
        alpha = entrance.surfaceAlpha
        val bounds = entrance.bounds()?.translate(-entrance.stage.topLeft)
        clip = bounds != null
        shape =
            if (bounds == null) RectangleShape else BoundsShape(bounds, radius.toPx() * (1f - entrance.fraction))
    }.drawWithContent {
        drawContent()
        val bounds = entrance.bounds()?.translate(-entrance.stage.topLeft) ?: return@drawWithContent
        // Half of the line falls outside the surface, which cuts it off.
        drawRoundRect(
            color = edge,
            topLeft = bounds.topLeft,
            size = bounds.size,
            cornerRadius = CornerRadius(radius.toPx() * (1f - entrance.fraction)),
            style = Stroke(EDGE_WIDTH.toPx() * 2f),
        )
    }
}

/** What is on the page rides in the middle of its surface, growing to its size as it opens. */
internal fun Modifier.newTabContent(entrance: NewTabEntrance?): Modifier =
    if (entrance == null) {
        this
    } else {
        graphicsLayer {
            alpha = entrance.contentAlpha
            val shift = entrance.bounds()?.let { it.center - entrance.stage.center }
            val scale = if (shift == null) 1f else CONTENT_SCALE + (1f - CONTENT_SCALE) * entrance.fraction
            scaleX = scale
            scaleY = scale
            translationX = shift?.x ?: 0f
            translationY = shift?.y ?: 0f
        }
    }

/**
 * Makes way for a new tab page that is drawn below this but belongs above it: it shows through
 * wherever its surface has got to. With reduced motion, this fades out as the page fades in.
 */
@Composable
internal fun Modifier.underNewTab(entrance: NewTabEntrance?): Modifier =
    if (entrance == null) this else then(UnderNewTabElement(entrance, FetchTheme.shapes.radii.pill))

private data class UnderNewTabElement(
    private val entrance: NewTabEntrance,
    private val radius: Dp,
) : ModifierNodeElement<UnderNewTabNode>() {
    override fun create() = UnderNewTabNode(entrance, radius)

    override fun update(node: UnderNewTabNode) {
        node.entrance = entrance
        node.radius = radius
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "underNewTab"
    }
}

private class UnderNewTabNode(
    var entrance: NewTabEntrance,
    var radius: Dp,
) : Modifier.Node(),
    DrawModifierNode {
    private val hole = Path()
    private val fade = Paint()

    override fun ContentDrawScope.draw() {
        if (!entrance.leavesSwitcher) {
            drawContent()
            return
        }
        // The page is all over the screen: the last frame before this goes shows nothing of it.
        if (entrance.fraction >= 1f) return
        val bounds = entrance.bounds()
        if (bounds == null) {
            fade.alpha = 1f - entrance.fraction
            drawContext.canvas.saveLayer(size.toRect(), fade)
            drawContent()
            drawContext.canvas.restore()
            return
        }
        val here = bounds.translate(-requireLayoutCoordinates().positionInRoot())
        hole.rewind()
        hole.addRoundRect(RoundRect(here, CornerRadius(radius.toPx() * (1f - entrance.fraction))))
        clipPath(hole, ClipOp.Difference) { this@draw.drawContent() }
    }
}

/** A rounded rect at [bounds] of whatever it shapes. */
private class BoundsShape(
    private val bounds: Rect,
    private val radius: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline = Outline.Rounded(RoundRect(bounds, CornerRadius(radius)))
}

/** The surface is solid by here on its way in. */
private const val SURFACE_SOLID = 0.1f

/** What is on the page starts to show here, and is all there by here. */
private const val CONTENT_FROM = 0.15f
private const val CONTENT_SOLID = 0.7f

/** The size what is on the page grows from. */
private const val CONTENT_SCALE = 0.8f

private val EDGE_WIDTH = 1.dp

/** How long a new tab's page may take to show before it simply does. */
private const val PAGE_TIMEOUT_MS = 500L
