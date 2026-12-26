package org.iloni.fetch.ui.tabs

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import org.iloni.fetch.core.design.FetchGlass
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.bar.BarAnchor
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
 *
 * While a finger pulls the page into the switcher ([pull]) it has the [fraction], and the hero is
 * the live page, off its way by whatever keeps it under the finger ([heroOffset]). The other cards go by how far
 * in the switcher is alone, on a short way of their own ([OtherCards]). Let go, both go on from where they are ([letGo]).
 */
@Stable
class TabSwitcherTransition internal constructor() {
    internal val progress = Animatable(0f)

    /** The tab whose card the hero flies to or from. */
    internal var heroTabId by mutableStateOf<String?>(null)

    /** The hero carries this transition, and its card's picture hides meanwhile. */
    internal var flying by mutableStateOf(false)

    /** Whether the flight is into the switcher, rather than back to the page. */
    internal var opening by mutableStateOf(true)
        private set

    /**
     * Where each card on screen shows its picture, in the switcher's coordinates. Not snapshot
     * state: it changes with every scrolled frame, and only the hero's layout reads it, which
     * runs every frame of a flight anyway.
     */
    private val cardBounds = HashMap<String, Rect>()

    /** The pictures cards have loaded, so the hero shows the same one at once. */
    internal val pictures = mutableStateMapOf<String, ImageBitmap>()

    /** The cards whose picture is still being read, which show no stand-in meanwhile, nor does the hero. */
    internal val awaited = mutableStateMapOf<String, Unit>()

    /**
     * The switcher's root, placed anew each time it comes back. Snapshot state, so what was laid
     * out against the last one, which has since left, is laid out again against this one.
     */
    private var switcher by mutableStateOf<LayoutCoordinates?>(null)

    /**
     * The cards' layer, inside the growth from the pill ([switcherTransition]) and the zoom
     * ([switcherZoom]): cards are measured from here, so a card measured meanwhile is where it will rest.
     */
    private var cards: LayoutCoordinates? = null

    /** The height of the dock and what sits on it, which cards scroll clear of. */
    internal var dockHeightPx: Int = 0

    /**
     * Where the page sits in the switcher's coordinates: below the status bar and, in landscape,
     * clear of a side navigation bar or cutout (`FetchTopSafeArea`).
     */
    internal var pageInsetsPx: PageInsets = PageInsets()

    /** The hero's card at rest, as the flight started: what the zoom and the hero land on. */
    private var restBounds: Rect? = null

    /**
     * The bar's pill, when the switcher stands over a bar: the dock's toggle grows out of it and
     * goes back into it ([DockShell]), carrying what the pill shows. Set while composing, before
     * the switcher reads it, so it never changes the switcher's shape mid-way.
     */
    internal var bar: BarAnchor? = null

    /** A new tab's page growing out of the dock's New tab button as the switcher leaves. */
    internal var newTab: NewTabEntrance? = null

    /** Where the dock's New tab button rests, in the root's pixels. */
    internal var newTabButton: Rect? = null

    /**
     * On its way out for a new tab: the switcher stays where it is, and the new tab's page grows
     * over it, the cards falling back a little under it.
     */
    internal val makesWay: Boolean get() = newTab?.leavesSwitcher == true

    /** Where the dock's toggle sits, in the switcher's coordinates. */
    private var toggleBounds by mutableStateOf<Rect?>(null)

    /** The dock turning into the selection's bar, which the shell widens for. */
    internal var dock: DockMorph? = null

    /** Where that bar sits, in the switcher's coordinates. */
    private var bulkBounds by mutableStateOf<Rect?>(null)

    /** The finger pulling the page into the switcher, while there is one. */
    internal var pull: SwitcherPull? = null

    /** The flight began under a finger, and shows the live page rather than its picture. */
    internal var byFinger by mutableStateOf(false)
        private set

    /** The other cards' own way for this flight, or null while they zoom with the hero. */
    private var otherCards: OtherCards? = null

    /** How far off its way the hero still is after a finger let go of it, in pixels. */
    internal val drift = Animatable(Offset.Zero, Offset.VectorConverter, DRIFT_THRESHOLD)

    /** Read while drawing or laying out: it changes every frame. */
    internal val fraction: Float get() = pull?.fraction ?: progress.value

    /** The switcher's chrome (the other cards and the dock) during a hero flight or for a new tab. */
    internal val chromeAlpha: Float get() = if (flying || makesWay) ramp(fraction, CHROME_FADE) else 1f

    /** The size of the cards as they fall back under a new tab's page. */
    internal val fallBackScale: Float
        get() =
            if (makesWay && newTab?.fades == false) {
                FALL_BACK_SCALE + (1f - FALL_BACK_SCALE) * fraction.coerceIn(0f, 1f)
            } else {
                1f
            }

    /** The undo bar and the controls in the top corners come and go with the switcher, holding their places. */
    internal val overlayAlpha: Float get() = ramp(fraction - UNDO_FROM, 1f - UNDO_FROM)

    /**
     * The switcher's background during a hero flight, behind the hero, which is always whole.
     * On the way in both are there from the first frame, the hero exactly over the page, so the
     * page seems to start shrinking: fading them in over the page showed the background through
     * both, a grey veil, and then the page doubled once the hero moved. On the way out the
     * hero stays whole until it lies exactly on the page (fading it any earlier shows the two
     * doubled, a little apart, and reads as a snap at the end), and the background goes only in
     * that last moment, when the page shows a few pixels around the hero at most.
     */
    internal val backdropAlpha: Float
        get() =
            if (flying && !opening) {
                // Off its way, the hero does not lie on the page yet.
                maxOf(ramp(fraction, CLOSE_BACKDROP_FADE), ramp(drift.value.getDistance(), DRIFT_IN_SIGHT))
            } else {
                1f
            }

    /** The page's color in the status bar over the switcher's background, until the page has left the top. */
    internal val statusBarAlpha: Float
        get() = if (flying && byFinger) (1f - ramp(fraction, STATUS_BAR_FADE)) * backdropAlpha else 0f

    internal fun hides(tabId: String): Boolean = flying && heroTabId == tabId

    /**
     * The hero's own card (its title, close button and frame) comes in only as the hero lands
     * and goes as soon as it leaves: zoomed in, it would hang over the page.
     */
    internal fun cardAlpha(tabId: String): Float =
        when {
            !hides(tabId) -> 1f

            // Under the finger the page is not on its card, but on its way there or back.
            pull?.fraction != null -> 0f

            byFinger -> ramp(fraction - LANDING_CARD_FROM, 1f - LANDING_CARD_FROM)

            else -> ramp(fraction - HERO_CARD_FROM, 1f - HERO_CARD_FROM)
        }

    /** In split view no page fills the screen for a card to grow into: the switcher comes from the pill. */
    internal var pageIsSplit = false

    /**
     * Flies the hero to or from [tabId]'s card if it [canFly], else leaves it to the pill. A flight that
     * began [byFinger] stays one for as long as it is about the same tab.
     */
    internal fun startFlight(
        tabId: String?,
        opening: Boolean,
        byFinger: Boolean = false,
    ) {
        val held = byFinger || (this.byFinger && flying && heroTabId == tabId)
        this.opening = opening
        heroTabId = tabId
        restBounds = tabId?.takeIf(::canFly)?.let(cardBounds::get)
        flying = restBounds != null
        this.byFinger = held && flying
        // Kept until the flight is over: another way halfway through would be a jump.
        if (!this.byFinger) {
            otherCards = null
        } else if (byFinger) {
            otherCards = if (OtherCardsTrial.IS_OFFERED) OtherCardsTrial.choice.cards else null
        }
        if (!this.byFinger) pull?.recordsPage = false
    }

    // The rest bounds stay till the next flight, for the hero's last layout ([heroBounds]).
    internal fun endFlight() {
        flying = false
        byFinger = false
        otherCards = null
        pull?.recordsPage = false
    }

    /** What the finger leaves behind as it lets go of [pull], for the switcher to go on from. */
    internal class LetGo(
        val fraction: Float,
        val velocity: Float,
        val offset: Offset,
        val offsetVelocity: Offset,
    )

    /** How [pull] stands as it is let go. */
    internal fun letGo(pull: SwitcherPull): LetGo {
        val fraction = pull.fraction ?: 0f
        val page = switcher?.takeIf { it.isAttached }?.size?.let { page(it.width.toFloat(), it.height.toFloat()) }
        if (page == null || !flying) return LetGo(fraction, pull.fractionVelocity(), Offset.Zero, Offset.Zero)
        val way = { at: Float -> heroOnItsWay(page, at) }
        return LetGo(fraction, pull.fractionVelocity(), pull.offsetOf(page, way), pull.offsetVelocity(page, way))
    }

    /** How far off its way the hero is: under the finger, or on from there once let go. */
    private fun heroOffset(page: Rect): Offset {
        val held = pull?.takeIf { it.fraction != null } ?: return drift.value
        return held.offsetOf(page) { heroOnItsWay(page, it) }
    }

    /** Where the page shows in a switcher [width] by [height]. */
    internal fun page(
        width: Float,
        height: Float,
    ): Rect = with(pageInsetsPx) { Rect(left.toFloat(), top.toFloat(), width - right, height) }

    /**
     * The zoom of the grid during a flight, or null without one: as if the camera pulls back out
     * of the tab. At [fraction] 0 the hero's card is as wide as the page with its top at the
     * page's top, and the rest of the grid lies around it, mostly off screen; by 1 it is at rest.
     * The scale eases geometrically, so the pull-back reads as steady rather than slowing.
     *
     * In a flight that began under a finger the grid has a way of its own instead ([OtherCards]).
     */
    internal fun zoom(
        page: Rect,
        density: Density,
    ): Zoom? {
        if (!flying) return null
        val fraction = fraction.coerceIn(0f, 1f)
        otherCards?.let { return it.zoom(page, fraction, density) }
        val zoom = zoomInto(page, fraction) ?: return null
        // All the way with the hero at first, so nothing comes between it and its neighbors, and not at
        // all once in: a finger that goes on down takes the page alone, not the settled grid.
        val offset = heroOffset(page) * (1f - fraction)
        return Zoom(zoom.scale, zoom.translationX + offset.x, zoom.translationY + offset.y)
    }

    private fun zoomInto(
        page: Rect,
        fraction: Float,
    ): Zoom? {
        val rest = restBounds?.takeIf { it.width > 0f } ?: return null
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
    internal fun heroBounds(page: Rect): Rect =
        heroOnItsWay(page, fraction.coerceIn(0f, 1f)).translate(heroOffset(page))

    /** Where the hero is at [fraction] with no finger to follow. */
    private fun heroOnItsWay(
        page: Rect,
        fraction: Float,
    ): Rect {
        val rest = restBounds ?: return page
        val zoom = zoomInto(page, fraction) ?: return page
        val card = Rect(zoom.apply(rest.topLeft), zoom.apply(rest.bottomRight))
        val pageAspect = page.height / page.width
        val aspect = pageAspect + (card.height / card.width - pageAspect) * fraction
        return Rect(card.left, card.top, card.right, card.top + card.width * aspect)
    }

    /** The hero's corners, on their way to its card's [radius]: a held page is a card from the first of the way. */
    internal fun heroCorner(
        fraction: Float,
        radius: Dp,
    ): Dp =
        if (byFinger) {
            lerp(0.dp, lerp(HELD_CORNER, radius, fraction), ramp(fraction, HELD_ROUNDED))
        } else {
            lerp(0.dp, radius, fraction)
        }

    internal fun placed(coordinates: LayoutCoordinates) {
        switcher = coordinates
    }

    internal fun cardsPlaced(coordinates: LayoutCoordinates) {
        cards = coordinates
    }

    internal fun togglePlaced(toggle: LayoutCoordinates) {
        val root = switcher ?: return
        if (!root.isAttached || !toggle.isAttached) return
        toggleBounds = root.localBoundingBoxOf(toggle, clipBounds = false)
    }

    internal fun bulkPlaced(bar: LayoutCoordinates) {
        bulkBounds = placedInSwitcher(bar)
    }

    /**
     * Whether the shell knows where it stands, so the bar can lend its pill without the pill
     * going missing for a frame while the switcher lays itself out.
     */
    internal val shellPlaced: Boolean get() = switcher != null && toggleBounds != null

    /** The switcher has gone: what it measured belongs to the last one, not the next. */
    internal fun switcherGone() {
        switcher = null
        cards = null
        cardBounds.clear()
        toggleBounds = null
        bulkBounds = null
    }

    /**
     * Where the dock's glass shows now, in the switcher's coordinates: on the bar's pill at 0,
     * on the toggle at 1. A bar off screen (in fullscreen, or with the keyboard up) has no pill
     * to grow from, so the toggle rises from below the screen instead. While tabs are being
     * selected it widens on, into the bar of what can be done with them.
     */
    internal fun shellBounds(): Rect? {
        val rest = toggleShell() ?: return null
        val bulk = dock?.fraction ?: 0f
        val bar = bulkBounds
        return if (bar == null || bulk == 0f) rest else lerp(rest, bar, bulk)
    }

    /** [shellBounds] on its way between the pill and the toggle alone, which the segments follow. */
    internal fun toggleShell(): Rect? {
        // Read first, so whoever lays the shell out follows the morph even while it has nothing
        // to show yet.
        val fraction = fraction.coerceIn(0f, 1f)
        val toggle = toggleBounds ?: return null
        val root = switcher?.takeIf { it.isAttached } ?: return null
        return lerp(pillIn(root, toggle), toggle, fraction)
    }

    /** Where the shell starts: the bar's pill, or below the screen without one on it. */
    private fun pillIn(
        root: LayoutCoordinates,
        toggle: Rect,
    ): Rect =
        bar
            ?.bounds
            ?.takeIf { it != Rect.Zero }
            ?.translate(-root.positionInRoot())
            ?: toggle.translate(0f, root.size.height - toggle.top)

    /** [coordinates]' bounds in the switcher's coordinates, once both are placed. */
    internal fun placedInSwitcher(coordinates: LayoutCoordinates): Rect? {
        val root = switcher?.takeIf { it.isAttached } ?: return null
        if (!coordinates.isAttached) return null
        return root.localBoundingBoxOf(coordinates, clipBounds = false)
    }

    /**
     * How far in the shell has passed [control] for good: from there on its glass, on its way
     * from the pill to the toggle, never crosses it. 0 for a control it never crosses.
     */
    private fun clearOf(control: Rect): Float {
        val toggle = toggleBounds ?: return 0f
        val root = switcher?.takeIf { it.isAttached } ?: return 0f
        val pill = pillIn(root, toggle)
        var clear = 0f
        for (step in 0..CLEAR_STEPS) {
            if (lerp(pill, toggle, step / CLEAR_STEPS.toFloat()).overlaps(control)) {
                clear = ((step + 1) / CLEAR_STEPS.toFloat()).coerceAtMost(1f)
            }
        }
        return clear
    }

    /**
     * Where the bar's tab strip shows now, in the switcher's coordinates, or null without one:
     * at rest at 0, and by 1 dropped by its distance from the bottom edge, so it slides off
     * the screen as the switcher comes in and back up into place as it goes.
     */
    internal fun stripBounds(): Rect? {
        val fraction = fraction.coerceIn(0f, 1f)
        // A finger can rest where the pill, on its way to the toggle, would lie across it.
        val gone = if (byFinger) ramp(fraction, HELD_STRIP_GONE) else fraction
        val root = switcher?.takeIf { it.isAttached } ?: return null
        val strip = bar?.stripBounds?.takeIf { !it.isEmpty }?.translate(-root.positionInRoot()) ?: return null
        return strip.translate(0f, (root.size.height - strip.top) * gone)
    }

    /**
     * How far out of the screen the switcher has the Back / Forward pill, from 0 to 1, or null while it is the
     * bar's to show: also until something of the switcher shows, as its glass has nothing to blur before that.
     */
    internal val navigationHeld: Float?
        get() = if (bar?.lent == true && (flying || fraction > 0f)) ramp(fraction, NAVIGATION_GONE) else null

    /** With reduced motion the Back / Forward pill fades where it stands. */
    internal var navigationFades by mutableStateOf(false)

    /** As with the pill: never two of them, never none. */
    internal val navigationAlpha: Float
        get() {
            val held = navigationHeld ?: return 0f
            return if (navigationFades) 1f - held else 1f
        }

    /** How much of the page the switcher's background hides, short of a hero's last moment ([switcherTransition]). */
    internal val backgroundAlpha: Float get() = if (flying || makesWay) 1f else ramp(fraction, CHROME_FADE)

    /**
     * Where the Back / Forward pill shows now, in the switcher's coordinates, or null without one: at rest
     * at 0, then on its way past the screen edge it always flies to, and back. The bar may be flying it in or
     * out itself, for a page that has no pill, and the two add up without ever passing the edge.
     */
    internal fun navigationBounds(): Rect? {
        val held = navigationHeld ?: 0f
        val root = switcher?.takeIf { it.isAttached } ?: return null
        val bar = bar ?: return null
        val rest = bar.navigationBounds.takeIf { !it.isEmpty }?.translate(-root.positionInRoot()) ?: return null
        val flown = bar.navigationAway?.value ?: 0f
        val away = if (navigationFades) flown else 1f - (1f - flown) * (1f - held)
        return if (held < 1f && flown < 1f) rest.translate(bar.navigationReach * away, 0f) else null
    }

    /** The pill's face fades as the shell leaves it and comes back as the shell returns. */
    internal val faceAlpha: Float get() = 1f - ramp(fraction, FACE_FADE)

    /**
     * The shell's glass, from the pill's thin glass to the toggle's thick glass, which its muted
     * counts need over the cards (ADR 0002).
     */
    internal val shellThickness: Float get() = ramp(fraction, SHELL_THICKEN)

    /**
     * The thin glass goes only from under whole thick glass. Between two that both let some through, what is behind
     * them would show sharp, and a finger can keep the page there.
     */
    internal val shellThinness: Float get() = 1f - ramp(fraction - SHELL_THICKEN, SHELL_THIN_GONE)

    /** The toggle's segments come in once the pill's face has mostly gone. */
    internal val segmentsAlpha: Float get() = ramp(fraction - SEGMENTS_FROM, 1f - SEGMENTS_FROM)

    /** Where the toggle rests, which the segments are laid out at, in the switcher's coordinates. */
    internal val toggle: Rect? get() = toggleBounds

    /**
     * Whether New tab or Done should be in: on the way in, once the
     * shell has passed where it sits ([control], or the usual timing before it is placed), and
     * never on the way out, so each goes as the shell sets off rather than under it. They then
     * grow in and out at their own pace ([rememberDockSpot]), not squeezed into what is left
     * of the morph.
     */
    internal fun arrives(control: Rect?): Boolean {
        if (!opening) return false
        val from = maxOf(ARRIVAL_FROM, control?.let(::clearOf) ?: 0f).coerceAtMost(1f)
        return fraction >= from
    }

    internal fun cardPlaced(
        tabId: String,
        picture: LayoutCoordinates,
    ) {
        // In flight every frame moves them on screen, but not where they rest. One that comes in
        // meanwhile, as the others do behind a finger's, is still to be measured: it can be picked.
        if (flying && tabId in cardBounds) return
        val root = cards ?: switcher ?: return
        if (!root.isAttached || !picture.isAttached) return
        cardBounds[tabId] = root.localBoundingBoxOf(picture, clipBounds = false)
    }

    internal fun forget(tabId: String) {
        cardBounds.remove(tabId)
        pictures.remove(tabId)
        awaited.remove(tabId)
    }

    /** Whether [tabId]'s card shows its whole picture, clear of the screen's top and the dock. */
    internal fun canFly(tabId: String?): Boolean {
        if (pageIsSplit) return false
        val bounds = tabId?.let(cardBounds::get) ?: return false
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
 * back into it, unless it [makes way][TabSwitcherTransition.makesWay] for a new tab.
 */
internal fun Modifier.switcherTransition(transition: TabSwitcherTransition?): Modifier =
    if (transition == null) {
        this
    } else {
        graphicsLayer {
            if (transition.flying || transition.makesWay) return@graphicsLayer
            val fraction = transition.fraction
            alpha = transition.backgroundAlpha
            val scale = PILL_SCALE + (1f - PILL_SCALE) * fraction
            scaleX = scale
            scaleY = scale
            translationY = (1f - fraction) * size.height / PILL_LIFT_FRACTION
            transformOrigin = FromThePill
        }
    }

/**
 * The dock, when the switcher has no bar to grow it from: it rises with the hero, or grows from
 * the pill with the rest of the switcher. With a bar, the dock stays put and its pieces arrive
 * one by one ([dockArrival], [DockShell]).
 */
internal fun Modifier.dockWithoutBar(transition: TabSwitcherTransition?): Modifier =
    if (transition == null || transition.bar != null) {
        this
    } else {
        switcherTransition(transition).graphicsLayer {
            if (!transition.flying && !transition.makesWay) return@graphicsLayer
            alpha = transition.chromeAlpha
            // The dock rises into place as the switcher comes in around the hero, and drops back.
            translationY = (1f - transition.fraction.coerceIn(0f, 1f)) * size.height
        }
    }

/** Where a dock control rests, for [dockArrival] to wait till the shell has passed it. */
internal class DockSpot {
    var bounds by mutableStateOf<Rect?>(null)

    /** How far in the control has grown, from 0 to 1. */
    var arrival: State<Float> = mutableFloatStateOf(1f)
}

/**
 * A dock control's [DockSpot], growing in once [transition]'s shell has passed it, and gone while the
 * [morph]'s glass covers it: past [coveredFrom] of its way.
 */
@Composable
internal fun rememberDockSpot(
    transition: TabSwitcherTransition?,
    morph: DockMorph,
    coveredFrom: Float,
): DockSpot {
    val spot = remember { DockSpot() }
    val shown by remember(transition, morph) {
        derivedStateOf {
            val covered = morph.selecting || morph.fraction > coveredFrom
            !covered && (transition?.bar == null || transition.arrives(spot.bounds))
        }
    }
    val motion = FetchTheme.motion
    spot.arrival =
        animateFloatAsState(
            targetValue = if (shown) 1f else 0f,
            animationSpec = motion.emphasized(if (shown) ARRIVAL_IN_MILLIS else ARRIVAL_OUT_MILLIS),
            label = "dockArrival",
        )
    return spot
}

/**
 * A dock control growing in beside the shell as it narrows into the toggle, and shrinking away
 * again. One that [opens] into a new tab's page fades where it is instead, as the page grows out of it.
 */
internal fun Modifier.dockArrival(
    transition: TabSwitcherTransition?,
    spot: DockSpot,
    opens: Boolean = false,
): Modifier =
    onPlaced { spot.bounds = transition?.placedInSwitcher(it) }.graphicsLayer {
        val arrival = spot.arrival.value
        alpha = arrival
        val gone = if (opens && transition?.makesWay == true) 1f else ARRIVAL_SCALE
        val scale = gone + (1f - gone) * arrival
        scaleX = scale
        scaleY = scale
    }

/**
 * The toggle's segments, inside the shell (with corners of [radius]) wherever it is on its way between the pill and the
 * toggle: centered in it, clipped to it and coming into focus out of a blur as the pill's face
 * blurs away ([DockShell]), so they arrive with the glass rather than waiting where it ends up.
 */
internal fun Modifier.dockSegments(
    transition: TabSwitcherTransition?,
    radius: Dp,
): Modifier =
    if (transition?.bar == null) {
        this
    } else {
        graphicsLayer {
            val segments = transition.segmentsAlpha
            alpha = segments
            val shell = transition.toggleShell()
            val toggle = transition.toggle
            if (shell == null || toggle == null || segments >= 1f) {
                translationX = 0f
                translationY = 0f
                clip = false
                renderEffect = null
                return@graphicsLayer
            }
            translationX = shell.center.x - toggle.center.x
            translationY = shell.center.y - toggle.center.y
            shape = CenteredRoundRect(shell.size, radius.toPx())
            clip = true
            renderEffect = morphBlur((1f - segments) * MORPH_BLUR.toPx())
        }
    }

/** A rounded rect [inner] in size, centered in whatever it shapes: the shell, seen from the toggle. */
private class CenteredRoundRect(
    private val inner: Size,
    private val radius: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val left = (size.width - inner.width) / 2f
        val top = (size.height - inner.height) / 2f
        return Outline.Rounded(RoundRect(left, top, left + inner.width, top + inner.height, CornerRadius(radius)))
    }
}

/** A blur of [radius] pixels, or none once it is too small to see. */
internal fun morphBlur(radius: Float): RenderEffect? =
    if (radius <
        MIN_BLUR_PX
    ) {
        null
    } else {
        BlurEffect(radius, radius, TileMode.Decal)
    }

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
            val zoom = transition.zoom(transition.page(size.width, size.height), density = this)
            if (zoom == null) {
                scaleX = transition.fallBackScale
                scaleY = transition.fallBackScale
                return@graphicsLayer
            }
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
 * carries it, its corners rounding to the card's as it lands. Pulled by a finger it is the live page,
 * a card with round corners from the first of the way, which gives way to the picture as it lands.
 */
@Composable
internal fun SwitcherHero(
    transition: TabSwitcherTransition,
    card: TabCard,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
) {
    val radius = FetchTheme.shapes.radii.control
    val border = FetchTheme.colors.border
    TabPictureContent(
        card = card,
        isPrivate = isPrivate,
        picture = transition.pictures[card.id],
        awaited = card.id in transition.awaited,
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
                    shape = RoundedCornerShape(transition.heroCorner(fraction, radius))
                    clip = true
                }.drawWithContent {
                    val page = if (transition.byFinger) transition.pull?.page else null
                    val live = 1f - ramp(transition.fraction - LIVE_UNTIL, 1f - LIVE_UNTIL)
                    val drawsLive = page != null && page.size.width > 0 && live > 0f
                    if (!drawsLive || live < 1f) drawContent()
                    if (page != null && drawsLive) {
                        // Not the layer's own alpha: the page itself is drawn from it in the same frame.
                        val fades = live < 1f
                        if (fades) drawContext.canvas.saveLayer(size.toRect(), Paint().apply { alpha = live })
                        // Cut as its picture is, which takes over: a wide page loses its sides to a taller card.
                        val cover = maxOf(size.width / page.size.width, size.height / page.size.height)
                        translate(left = (size.width - page.size.width * cover) / 2f) {
                            scale(cover, pivot = Offset.Zero) { drawLayer(page) }
                        }
                        if (fades) drawContext.canvas.restore()
                    }
                    if (transition.byFinger) {
                        // Its edge, on a page of the background's color. The card brings its own.
                        val fraction = transition.fraction.coerceIn(0f, 1f)
                        drawRoundRect(
                            color = border,
                            cornerRadius = CornerRadius(transition.heroCorner(fraction, radius).toPx()),
                            // The outer half is cut off.
                            style = Stroke(HELD_BORDER.toPx() * 2),
                            alpha = ramp(fraction, HELD_ROUNDED) * live,
                        )
                    }
                }
                // The card says all of this already; the hero is only a picture in flight.
                .clearAndSetSemantics { testTag = TAB_HERO_TAG },
    )
}

/** The page's own color above it in the status bar, as it was over the page, fading as a finger takes the page away. */
@Composable
internal fun HeldStatusBar(
    transition: TabSwitcherTransition,
    modifier: Modifier = Modifier,
) {
    val color = transition.pull?.statusBarColor ?: return
    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer { alpha = transition.statusBarAlpha }
            .drawBehind { drawRect(color, size = size.copy(height = transition.pageInsetsPx.top.toFloat())) },
    )
}

/**
 * The dock's glass while the switcher stands over a bar: the bar's pill (its glass and, on it,
 * [BarAnchor.face]) at first, morphing into the toggle's glass as [TabSwitcherTransition.fraction]
 * runs, and back again. Between the two the pill's face fades out and the toggle's segments,
 * drawn over this, fade in: one surface changing what it shows, as Catch's dock turns into a
 * note's toolbar.
 */
@Composable
internal fun DockShell(
    transition: TabSwitcherTransition,
    modifier: Modifier = Modifier,
) {
    val glass = FetchTheme.glass
    // The bar's own, which may be rounder than the dock it turns into.
    val shape = transition.bar?.shape ?: FetchTheme.shapes.pill
    Box(
        modifier
            .standsAt { transition.shellBounds() }
            // Until the bar has lent its pill, the bar shows it: never two pills, never none.
            .graphicsLayer { alpha = if (transition.bar?.lent == true) 1f else 0f }
            // The toggle over it says what it is; the shell is only its glass.
            .clearAndSetSemantics { testTag = TAB_DOCK_SHELL_TAG },
    ) {
        Box(
            Modifier
                .matchParentSize()
                .fetchGlassFade { transition.shellThinness }
                .fetchGlass(glass, shape),
        )
        Box(
            Modifier
                .matchParentSize()
                .fetchGlassFade { transition.shellThickness }
                .fetchGlassThick(glass, shape),
        )
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    val face = transition.faceAlpha
                    alpha = face
                    // Blurring away as it fades, while the toggle's segments come into focus.
                    renderEffect = morphBlur((1f - face) * MORPH_BLUR.toPx())
                    this.shape = shape
                    clip = true
                }.drawBehind {
                    transition.bar?.face?.let { face ->
                        // Centered in the shell as it widens or narrows, as the segments are.
                        translate((size.width - face.size.width) / 2f, (size.height - face.size.height) / 2f) {
                            drawLayer(face)
                        }
                    }
                },
        )
    }
}

/**
 * The Expanded tier's tab strip while the switcher stands over the bar, which lends it with
 * the pill: its glass, with [BarAnchor.stripFace] on it, at
 * [TabSwitcherTransition.stripBounds]. Over the switcher's background, it slides away and comes
 * back with the transition instead of waiting under the switcher and appearing at the end.
 */
@Composable
internal fun StripStandIn(
    transition: TabSwitcherTransition,
    modifier: Modifier = Modifier,
) {
    val glass = FetchTheme.glass
    val shape = FetchTheme.shapes.pill
    Box(
        modifier
            .standsAt { transition.stripBounds() }
            // As with the pill: never two strips, never none.
            .graphicsLayer { alpha = if (transition.bar?.lent == true) 1f else 0f }
            .fetchGlass(glass, shape)
            .drawBehind { transition.bar?.stripFace?.let { face -> drawLayer(face) } }
            // A picture of the strip while it comes and goes; the real one is the bar's.
            .clearAndSetSemantics { testTag = TAB_STRIP_STAND_IN_TAG },
    )
}

/**
 * The Back / Forward pill while the switcher stands over the bar, which lends it with the rest: its glass,
 * with [BarAnchor.navigationFace] on it, at [TabSwitcherTransition.navigationBounds]. The switcher's
 * background is over the real one from the first frame to the last, so it flies out and back here, with the
 * switcher's own progress: under a finger or a Back gesture, and turned back midway. What it shows is what the
 * page on screen has, another tab just picked included, so it lands as the pill that then takes its place.
 *
 * Where the switcher fades over the page rather than carrying it, the glass goes over from the switcher's to
 * [pageGlass], which blurs the page itself as the bar's does: the page would show through sharp otherwise.
 */
@Composable
internal fun NavigationStandIn(
    transition: TabSwitcherTransition,
    pageGlass: FetchGlass,
    modifier: Modifier = Modifier,
) {
    val glass = FetchTheme.glass
    val shape = FetchTheme.shapes.pill
    Box(
        modifier
            .standsAt { transition.navigationBounds() }
            // A picture of the pill while it comes and goes; the real one is the bar's.
            .clearAndSetSemantics { testTag = TAB_NAVIGATION_STAND_IN_TAG },
    ) {
        Box(
            Modifier
                .matchParentSize()
                .fetchGlassFade { transition.navigationAlpha * (1f - transition.backgroundAlpha) }
                .fetchGlass(pageGlass, shape),
        )
        Box(
            Modifier
                .matchParentSize()
                .fetchGlassFade { transition.navigationAlpha * transition.backgroundAlpha }
                .fetchGlass(glass, shape),
        )
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = transition.navigationAlpha }
                .drawBehind { transition.bar?.navigationFace?.let { face -> drawLayer(face) } },
        )
    }
}

/**
 * Fills what holds it, with what is inside at [bounds], or nowhere without any: placed at no size, a picture that is
 * drawn unclipped would still show in the corner.
 */
internal fun Modifier.standsAt(bounds: () -> Rect?): Modifier =
    layout { measurable, constraints ->
        val shown = bounds()
        val at = shown ?: Rect.Zero
        val placeable =
            measurable.measure(
                Constraints.fixed(at.width.roundToInt().coerceAtLeast(0), at.height.roundToInt().coerceAtLeast(0)),
            )
        layout(constraints.maxWidth, constraints.maxHeight) {
            if (shown != null) placeable.place(at.left.roundToInt(), at.top.roundToInt())
        }
    }

/** 0 at [fraction] 0 (or below), rising to 1 by [over]. */
internal fun ramp(
    fraction: Float,
    over: Float,
): Float = (fraction / over).coerceIn(0f, 1f)

/** The chrome is fully there by this much of the way in, and starts to go only this late out. */
private const val CHROME_FADE = 0.45f

/**
 * The Back / Forward pill is off the screen by this much of the way in ([NavigationStandIn]): late enough for a
 * whole Back gesture, which takes the switcher 40% of the way back, to bring its end into sight.
 */
private const val NAVIGATION_GONE = 0.9f

/** The undo bar and the top controls have gone by here on the way out. */
private const val UNDO_FROM = 0.5f

/** The background goes over this last stretch of the way out ([backdropAlpha]). */
private const val CLOSE_BACKDROP_FADE = 0.03f

/** The hero's own card comes in over the last half of the way in, and is gone by halfway out. */
private const val HERO_CARD_FROM = 0.5f

/** After a finger let go, its frame comes in only as the hero is nearly there. */
private const val LANDING_CARD_FROM = 0.8f

/** The live page gives way to its picture over what is left of the way in from here. */
private const val LIVE_UNTIL = 0.85f

/** The page's color has left the status bar by here. */
private const val STATUS_BAR_FADE = 0.15f

/** A page under a finger has these corners from this much of the way in. */
private val HELD_CORNER = 28.dp
private const val HELD_ROUNDED = 0.12f
private val HELD_BORDER = 1.dp

/** The Expanded tier's tab strip has left by here as a finger pulls the page in. */
private const val HELD_STRIP_GONE = 0.3f

/** Pixels off its way at which the hero is in place, and at which what is behind it would show. */
private val DRIFT_THRESHOLD = Offset(0.5f, 0.5f)
private const val DRIFT_IN_SIGHT = 4f

/** Cards a hair past an edge (rounding) still fly. */
private const val EDGE_SLOP = 1f

/** The pill's face is gone by this much of the way in, and back only this late out. */
private const val FACE_FADE = 0.35f

/** The shell's glass is the toggle's by this much of the way in. */
private const val SHELL_THICKEN = 0.4f

/** And what it was before has gone from under it this much later. */
private const val SHELL_THIN_GONE = 0.1f

/** How blurred the pill's face and the toggle's segments are as each fades all the way out. */
internal val MORPH_BLUR = 10.dp

private const val MIN_BLUR_PX = 0.5f

/** The toggle's segments start to come in here. */
private const val SEGMENTS_FROM = 0.25f

/** New tab and Done start to grow in here, from this scale. */
private const val ARRIVAL_FROM = 0.3f

/** How finely [TabSwitcherTransition.arrival] follows the shell's path past a control. */
private const val CLEAR_STEPS = 48
private const val ARRIVAL_SCALE = 0.5f

/** How far the cards fall back as a new tab's page grows over them. */
private const val FALL_BACK_SCALE = 0.92f

/** How long a dock control takes to grow in, and to go. */
private const val ARRIVAL_IN_MILLIS = 350
private const val ARRIVAL_OUT_MILLIS = 200

/** The pill sits at the bottom center: the switcher grows from there and returns to it. */
private val FromThePill = TransformOrigin(0.5f, 1f)
private const val PILL_SCALE = 0.88f
private const val PILL_LIFT_FRACTION = 8

const val TAB_HERO_TAG = "tab_hero"
const val TAB_DOCK_SHELL_TAG = "tab_dock_shell"
const val TAB_STRIP_STAND_IN_TAG = "tab_strip_stand_in"
const val TAB_NAVIGATION_STAND_IN_TAG = "tab_navigation_stand_in"

/** The page's insets from the switcher's edges, in pixels. */
internal data class PageInsets(
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
)

/** As FetchTopSafeArea keeps the page: below the status bar and clear of what is beside it. */
@Composable
internal fun pageInsets(): PageInsets {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val sides = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    return PageInsets(
        left = sides.getLeft(density, direction),
        top = WindowInsets.systemBarsIgnoringVisibility.getTop(density),
        right = sides.getRight(density, direction),
    )
}
