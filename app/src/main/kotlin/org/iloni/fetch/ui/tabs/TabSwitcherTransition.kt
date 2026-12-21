package org.iloni.fetch.ui.tabs

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import org.iloni.fetch.core.design.FetchTheme
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The switcher coming in over the page and going again: [fraction] runs from 0 (only the page)
 * to 1 (the switcher settled), on [FetchMotion.zoom] both ways (ADR 0002): no overshoot, so the
 * card lands at its size rather than dipping under it, and no spring's tail, so it keeps moving
 * to its last frame rather than crawling in.
 *
 * When the card of the tab the transition is about ([heroTabId]: the tab on screen, or the one
 * just picked) is in full view, a hero carries the page into that card and back: the tab's
 * picture, held to its card as the grid zooms out of it or back into it, while the rest of
 * the switcher fades in or out around it. The page itself never moves: its surface stays
 * mounted under the switcher, so nothing reloads and the engine's surface is never detached.
 * Otherwise (the card is scrolled away, in the other set, or not laid out yet) the switcher
 * grows out of the pill and settles back into it, as it did before the hero.
 */
@Stable
class TabSwitcherTransition internal constructor() {
    internal val progress = Animatable(0f)

    /** The tab whose card the hero flies to or from. */
    internal var heroTabId by mutableStateOf<String?>(null)

    /** The hero carries this transition, and its card's picture hides meanwhile. */
    internal var flying by mutableStateOf(false)

    /** Whether the flight is into the switcher, rather than back to the page. */
    private var opening by mutableStateOf(true)

    /**
     * Where each card on screen shows its picture, in the switcher's coordinates. Not snapshot
     * state: it changes with every scrolled frame, and only the hero's layout reads it, which
     * runs every frame of a flight anyway.
     */
    private val cardBounds = HashMap<String, Rect>()

    /** The pictures cards have loaded, so the hero shows the same one at once. */
    internal val pictures = mutableStateMapOf<String, ImageBitmap>()

    private var switcher: LayoutCoordinates? = null

    /** The grids showing, whose visible items are the only cards a hero may fly to. */
    private val grids = mutableSetOf<LazyGridState>()

    /** The height of the dock and what sits on it, which cards scroll clear of. */
    internal var dockHeightPx: Int = 0

    /** Where the page starts below the status bar, in the switcher's coordinates. */
    internal var pageTopPx: Int = 0

    /** The hero's card at rest, as the flight started: what the zoom and the hero land on. */
    private var restBounds: Rect? = null

    /** Read while drawing or laying out: it changes every frame. */
    internal val fraction: Float get() = progress.value

    /** The switcher's chrome (the other cards and the dock) during a hero flight. */
    internal val chromeAlpha: Float get() = if (flying) ramp(fraction, CHROME_FADE) else 1f

    /**
     * The hero. On the way in it crossfades with the live page over the first frames, so a
     * picture from a moment ago (a new one is on its way) does not jump; it has hardly moved by
     * then. On the way out it stays whole until it lies exactly on the page and the switcher
     * goes: fading out any earlier shows it and the page doubled, a little apart, and reads as
     * a snap at the very end.
     */
    internal val heroAlpha: Float get() = if (opening) ramp(fraction, OPEN_FADE) else 1f

    /**
     * The switcher's background during a hero flight: behind the hero as soon as it leaves the
     * page, so the page never shows around it, and gone only in the last moment before the hero
     * covers the page, when the page shows a few pixels around it at most.
     */
    internal val backdropAlpha: Float
        get() = if (flying) ramp(fraction, if (opening) OPEN_FADE else CLOSE_BACKDROP_FADE) else 1f

    internal fun hides(tabId: String): Boolean = flying && heroTabId == tabId

    /**
     * The hero's own card (its title, close button and frame) comes in only as the hero lands
     * and goes as soon as it leaves: zoomed in, it would hang over the page.
     */
    internal fun cardAlpha(tabId: String): Float =
        if (hides(tabId)) ramp(fraction - HERO_CARD_FROM, 1f - HERO_CARD_FROM) else 1f

    /** Flies the hero to or from [tabId]'s card if it [canFly], else leaves it to the pill. */
    internal fun startFlight(
        tabId: String?,
        opening: Boolean,
    ) {
        this.opening = opening
        heroTabId = tabId
        restBounds = tabId?.takeIf(::canFly)?.let(cardBounds::get)
        flying = restBounds != null
    }

    // The rest bounds stay till the next flight, for the hero's last layout ([heroBounds]).
    internal fun endFlight() {
        flying = false
    }

    /** Where the page shows in a switcher [width] by [height]. */
    internal fun page(
        width: Float,
        height: Float,
    ): Rect = Rect(0f, pageTopPx.toFloat(), width, height)

    /**
     * The zoom of the grid during a flight, or null without one: as if the camera pulls back out
     * of the tab. At [fraction] 0 the hero's card is as wide as the page with its top at the
     * page's top, and the rest of the grid lies around it, mostly off screen; by 1 it is at rest.
     * The scale eases geometrically, so the pull-back reads as steady rather than slowing.
     */
    internal fun zoom(page: Rect): Zoom? = if (flying) zoomInto(page) else null

    private fun zoomInto(page: Rect): Zoom? {
        val rest = restBounds?.takeIf { it.width > 0f } ?: return null
        val fraction = fraction.coerceIn(0f, 1f)
        val scale = (page.width / rest.width).pow(1f - fraction)
        val anchorX = page.center.x + (rest.center.x - page.center.x) * fraction
        val anchorY = page.top + (rest.top - page.top) * fraction
        return Zoom(scale, anchorX - rest.center.x * scale, anchorY - rest.top * scale)
    }

    /**
     * Where the hero shows now: its card's picture where the zoom has it, so the two move as
     * one, only taller while the page's shape gives way to the card's. At 0 that is the page.
     *
     * It follows the last flight's card even once [flying] ends: the hero can be laid out once
     * more before it leaves, and must not jump back to the page or onto the card meanwhile.
     */
    internal fun heroBounds(page: Rect): Rect {
        val rest = restBounds ?: return page
        val zoom = zoomInto(page) ?: return page
        val card = Rect(zoom.apply(rest.topLeft), zoom.apply(rest.bottomRight))
        val fraction = fraction.coerceIn(0f, 1f)
        val pageAspect = page.height / page.width
        val aspect = pageAspect + (card.height / card.width - pageAspect) * fraction
        return Rect(card.left, card.top, card.right, card.top + card.width * aspect)
    }

    internal fun placed(coordinates: LayoutCoordinates) {
        switcher = coordinates
    }

    internal fun cardPlaced(
        tabId: String,
        picture: LayoutCoordinates,
    ) {
        // Cards are measured at rest: in flight the zoom moves them, and the zoom is worked out
        // from where they rest.
        if (flying) return
        val root = switcher ?: return
        if (!root.isAttached || !picture.isAttached) return
        cardBounds[tabId] = root.localBoundingBoxOf(picture, clipBounds = false)
    }

    internal fun gridShown(grid: LazyGridState) {
        grids += grid
    }

    internal fun gridGone(grid: LazyGridState) {
        grids -= grid
    }

    internal fun forget(tabId: String) {
        cardBounds.remove(tabId)
        pictures.remove(tabId)
    }

    /** Whether [tabId]'s card shows its whole picture, clear of the screen's top and the dock. */
    internal fun canFly(tabId: String?): Boolean {
        val bounds = tabId?.let(cardBounds::get) ?: return false
        // A card the grid keeps after it scrolled away is no longer placed, so its bounds are old.
        val laidOut = grids.any { grid -> grid.layoutInfo.visibleItemsInfo.any { it.key == tabId } }
        if (!laidOut) return false
        val root = switcher?.takeIf { it.isAttached } ?: return false
        val viewport = Rect(0f, 0f, root.size.width.toFloat(), (root.size.height - dockHeightPx).toFloat())
        return !bounds.isEmpty &&
            bounds.left >= viewport.left - EDGE_SLOP &&
            bounds.right <= viewport.right + EDGE_SLOP &&
            bounds.top >= viewport.top - EDGE_SLOP &&
            bounds.bottom <= viewport.bottom + EDGE_SLOP
    }
}

/** A scale about the switcher's top left corner, then a move. */
internal class Zoom(
    val scale: Float,
    val translationX: Float,
    val translationY: Float,
) {
    fun apply(point: Offset): Offset = Offset(point.x * scale + translationX, point.y * scale + translationY)
}

@Composable
internal fun rememberTabSwitcherTransition(): TabSwitcherTransition = remember { TabSwitcherTransition() }

/**
 * Without a hero, the whole switcher grows out of the pill at the bottom center and settles
 * back into it.
 */
internal fun Modifier.switcherTransition(transition: TabSwitcherTransition?): Modifier =
    if (transition == null) {
        this
    } else {
        graphicsLayer {
            if (transition.flying) return@graphicsLayer
            val fraction = transition.fraction
            alpha = ramp(fraction, CHROME_FADE)
            val scale = PILL_SCALE + (1f - PILL_SCALE) * fraction
            scaleX = scale
            scaleY = scale
            translationY = (1f - fraction) * size.height / PILL_LIFT_FRACTION
            transformOrigin = FromThePill
        }
    }

/** The switcher's own chrome fading around the hero. */
internal fun Modifier.switcherChrome(transition: TabSwitcherTransition?): Modifier =
    if (transition == null) this else graphicsLayer { alpha = transition.chromeAlpha }

/** The switcher's background, behind the hero as soon as it leaves the page. */
internal fun Modifier.switcherBackdrop(transition: TabSwitcherTransition?): Modifier =
    if (transition == null) this else graphicsLayer { alpha = transition.backdropAlpha }

/** The cards fading in and zooming out around the hero ([TabSwitcherTransition.zoom]). */
internal fun Modifier.switcherZoom(transition: TabSwitcherTransition?): Modifier =
    if (transition == null) {
        this
    } else {
        graphicsLayer {
            alpha = transition.chromeAlpha
            val zoom = transition.zoom(transition.page(size.width, size.height)) ?: return@graphicsLayer
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = zoom.scale
            scaleY = zoom.scale
            translationX = zoom.translationX
            translationY = zoom.translationY
        }
    }

/**
 * The hero: [card]'s picture at [TabSwitcherTransition.heroBounds], from the page (the switcher's
 * bounds below the status bar, where the page shows) to its card's picture as the grid's zoom
 * carries it, its corners rounding to the card's as it lands.
 */
@Composable
internal fun SwitcherHero(
    transition: TabSwitcherTransition,
    card: TabCard,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
) {
    val radius = FetchTheme.shapes.radii.control
    TabPictureContent(
        card = card,
        isPrivate = isPrivate,
        picture = transition.pictures[card.id],
        modifier =
            modifier
                .layout { measurable, constraints ->
                    val width = constraints.maxWidth
                    val height = constraints.maxHeight
                    val bounds = transition.heroBounds(transition.page(width.toFloat(), height.toFloat()))
                    val placeable =
                        measurable.measure(
                            Constraints.fixed(
                                bounds.width.roundToInt().coerceAtLeast(0),
                                bounds.height.roundToInt().coerceAtLeast(0),
                            ),
                        )
                    layout(width, height) { placeable.place(bounds.left.roundToInt(), bounds.top.roundToInt()) }
                }.graphicsLayer {
                    val fraction = transition.fraction.coerceIn(0f, 1f)
                    alpha = transition.heroAlpha
                    shape = RoundedCornerShape(lerp(0.dp, radius, fraction))
                    clip = true
                }
                // The card says all of this already; the hero is only a picture in flight.
                .clearAndSetSemantics { testTag = TAB_HERO_TAG },
    )
}

/** 0 at [fraction] 0 (or below), rising to 1 by [over]. */
private fun ramp(
    fraction: Float,
    over: Float,
): Float = (fraction / over).coerceIn(0f, 1f)

/** The chrome is fully there by this much of the way in, and starts to go only this late out. */
private const val CHROME_FADE = 0.45f

/** The hero and the background come in over this much of the way in ([heroAlpha]). */
private const val OPEN_FADE = 0.05f

/** The background goes over this last stretch of the way out ([backdropAlpha]). */
private const val CLOSE_BACKDROP_FADE = 0.03f

/** The hero's own card comes in over the last half of the way in, and is gone by halfway out. */
private const val HERO_CARD_FROM = 0.5f

/** Cards a hair past an edge (rounding) still fly. */
private const val EDGE_SLOP = 1f

/** The pill sits at the bottom center: the switcher grows from there and returns to it. */
private val FromThePill = TransformOrigin(0.5f, 1f)
private const val PILL_SCALE = 0.88f
private const val PILL_LIFT_FRACTION = 8

const val TAB_HERO_TAG = "tab_hero"
