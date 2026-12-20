package org.iloni.fetch.ui.tabs

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import org.iloni.fetch.core.design.FetchTheme
import kotlin.math.roundToInt

/**
 * The switcher coming in over the page and going again: [fraction] runs from 0 (only the page)
 * to 1 (the switcher settled), on the hero spring in and the sheet spring out (ADR 0002).
 *
 * When the card of the tab the transition is about ([heroTabId]: the tab on screen, or the one
 * just picked) is in full view, a hero carries the page into that card and back: the tab's
 * picture, morphing between where the page shows and where the card shows it, while the rest
 * of the switcher fades in or out around it. The page itself never moves: its surface stays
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

    /** Read while drawing or laying out: it changes every frame. */
    internal val fraction: Float get() = progress.value

    /** The switcher's chrome (its background, the cards and the dock) during a hero flight. */
    internal val chromeAlpha: Float get() = if (flying) ramp(fraction, CHROME_FADE) else 1f

    internal fun hides(tabId: String): Boolean = flying && heroTabId == tabId

    internal fun placed(coordinates: LayoutCoordinates) {
        switcher = coordinates
    }

    internal fun cardPlaced(
        tabId: String,
        picture: LayoutCoordinates,
    ) {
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

    internal fun boundsOf(tabId: String): Rect? = cardBounds[tabId]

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

/**
 * The hero: [card]'s picture, laid out between the page (the switcher's bounds below the status
 * bar, where the page shows) and its card's picture as [TabSwitcherTransition.fraction] runs,
 * its corners rounding to the card's as it lands.
 */
@Composable
internal fun SwitcherHero(
    transition: TabSwitcherTransition,
    card: TabCard,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val statusBar = WindowInsets.systemBarsIgnoringVisibility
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
                    val page = Rect(0f, statusBar.getTop(density).toFloat(), width.toFloat(), height.toFloat())
                    val target = transition.boundsOf(card.id) ?: page
                    // The sheet spring's settle may dip under 0; the page is as large as it gets.
                    val bounds = lerp(page, target, transition.fraction.coerceAtLeast(0f))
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
                    alpha = ramp(fraction, HERO_FADE)
                    shape = RoundedCornerShape(lerp(0.dp, radius, fraction))
                    clip = true
                }
                // The card says all of this already; the hero is only a picture in flight.
                .clearAndSetSemantics { testTag = TAB_HERO_TAG },
    )
}

/** 0 at [fraction] 0, rising to 1 by [over]. */
private fun ramp(
    fraction: Float,
    over: Float,
): Float = (fraction / over).coerceIn(0f, 1f)

/** The chrome is fully there by this much of the way in, and starts to go only this late out. */
private const val CHROME_FADE = 0.45f

/** The hero crossfades with the live page over the first or last stretch of its flight. */
private const val HERO_FADE = 0.2f

/** Cards a hair past an edge (rounding) still fly. */
private const val EDGE_SLOP = 1f

/** The pill sits at the bottom center: the switcher grows from there and returns to it. */
private val FromThePill = TransformOrigin(0.5f, 1f)
private const val PILL_SCALE = 0.88f
private const val PILL_LIFT_FRACTION = 8

const val TAB_HERO_TAG = "tab_hero"
