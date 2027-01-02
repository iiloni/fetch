package org.iloni.fetch.ui.tabs

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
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
import androidx.compose.ui.geometry.boundingRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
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
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.design.FetchGlass
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.bar.BarAnchor
import org.iloni.fetch.ui.split.PANE_RING
import org.iloni.fetch.ui.split.SplitAxis
import org.iloni.fetch.ui.split.drawSplitHandle
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The switcher coming in over the page and going again: [fraction] runs from 0 (only the page)
 * to 1 (the switcher settled), on [FetchMotion.zoom] both ways (ADR 0002): no overshoot, so the
 * card lands at its size rather than dipping under it, and no spring's tail, so it keeps moving
 * to its last frame rather than crawling in.
 *
 * When anything shows of the card of the tab the transition is about ([heroTabId]: the tab on screen, or the one
 * just picked), a hero carries the page into that card and back: the tab's
 * picture, held to its card as the grid zooms out of it or back into it, while the rest of
 * the switcher fades in or out around it. The page itself never moves: its surface stays
 * mounted under the switcher, so nothing reloads and the engine's surface is never detached.
 * Otherwise (the card is scrolled away, in the other set, or not laid out yet) the switcher
 * grows out of the pill and settles back into it, as it did before the hero.
 *
 * While a finger pulls the page into the switcher ([pull]) it has the [fraction], and the hero is
 * the live page, off its way by whatever keeps it under the finger ([heroOffset]). The other cards go by how far
 * in the switcher is alone, on a short way of their own ([OtherCards]). Let go, both go on from where they are ([letGo]).
 *
 * In split view both pages fly ([heroes]), each between its pane and its own card, and the cards go their own way whatever
 * began it: there is no one page to zoom out of. One of the two cards in sight is enough. The other page then leaves the
 * screen toward where its own card lies, which the grid's plan says ([cardOf]).
 *
 * While a tab is chosen to go beside the page on screen ([picker]), the page is no hero but itself: it draws back to its
 * half as [fraction] runs, and the switcher is drawn around it ([pageInSight]), the cards as if they lay under it. Only
 * out of a finger's hold it flies there ([land]). The tab chosen flies from its card into the other half. One to go behind
 * a page that is to float is chosen in the same way, with the page where its window will be, and flies to the whole screen.
 */
@Stable
class TabSwitcherTransition internal constructor() {
    internal val progress = Animatable(0f)

    /** The tab the flight is about: the one on screen, with the focus in split view, or the one just picked. */
    internal var heroTabId by mutableStateOf<String?>(null)

    /** The pages in flight, from the bottom up: [heroTabId]'s and, in split view, the one beside it. */
    internal var heroes by mutableStateOf(emptyList<FlownPage>())
        private set

    /** What the switcher is there to choose a tab for, if anything. */
    internal var picker: TabPicker? by mutableStateOf(null)

    /** Whether it is that rather than all the tabs, on its way in or out too. */
    internal val picks: Boolean get() = picker?.isShown == true

    /** Where the split view's panes rest, in the switcher's coordinates. Read while laying out. */
    internal var panes: (SplitSlot) -> Rect? = { null }

    /** The tabs on screen, whose cards are laid out before any other. */
    internal var onScreen: Set<String> = emptySet()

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

    /** The grids' plans, which know of the cards too far away to be laid out as well. */
    private val plans = mutableListOf<PlannedCards>()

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

    /** Read while drawing or laying out: it changes every frame. */
    internal val fraction: Float get() = pull?.fraction ?: progress.value

    /** The switcher's chrome (the other cards and the dock) during a hero flight or for a new tab. */
    internal val chromeAlpha: Float
        get() {
            // Around a page that draws back they only come in sight.
            val comes = !flying && picker?.let { it.isShown && it.choice == null && !it.isAtOnce } == true
            return if (!comes && (flying || makesWay || picks)) ramp(fraction, CHROME_FADE) else 1f
        }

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

    /** The controls in the top corners also give way to a half that the page can go to, and are not there to choose from. */
    internal val topBarAlpha: Float
        get() = if (picks) 0f else overlayAlpha * (1f - (pull?.aim?.value ?: 0f).coerceIn(0f, 1f))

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
            if (!opening && (flying || picker?.choice is TabPicker.Choice.Tab)) {
                // Off its way, the hero does not lie on the page yet.
                val drift = heroes.maxOfOrNull { it.drift.value.reach() } ?: 0f
                maxOf(ramp(fraction, CLOSE_BACKDROP_FADE), ramp(drift, DRIFT_IN_SIGHT))
            } else {
                1f
            }

    /** The page's color in the status bar over the switcher's background, until the page has left the top. */
    internal val statusBarAlpha: Float
        get() = if (flying && byFinger) (1f - ramp(fraction, STATUS_BAR_FADE)) * backdropAlpha else 0f

    internal fun hides(tabId: String): Boolean = flying && heroes.any { it.tabId == tabId }

    /** The cards do not zoom with the page, which is on its card only at the very end. */
    private val goesAlone: Boolean get() = byFinger || picks || heroes.size > 1

    /**
     * The hero's own card (its title, close button and frame) comes in only as the hero lands
     * and goes as soon as it leaves: zoomed in, it would hang over the page.
     */
    internal fun cardAlpha(tabId: String): Float =
        when {
            !hides(tabId) -> 1f

            // Under the finger the page is not on its card, but on its way there or back.
            pull?.fraction != null -> 0f

            goesAlone -> ramp(fraction - LANDING_CARD_FROM, 1f - LANDING_CARD_FROM)

            else -> ramp(fraction - HERO_CARD_FROM, 1f - HERO_CARD_FROM)
        }

    /**
     * Flies the hero to or from [tabId]'s card if it [canFly], else leaves it to the pill. Of a [pair] on screen both
     * pages fly. A flight that began [byFinger] stays one for as long as it is about the same tab.
     */
    internal fun startFlight(
        tabId: String?,
        opening: Boolean,
        byFinger: Boolean = false,
        pair: SplitPair? = null,
    ) {
        val held = byFinger || (this.byFinger && flying && heroTabId == tabId)
        this.opening = opening
        cover = 1f
        heroTabId = tabId
        heroes = pagesOf(tabId, pair, byFinger)
        flying = heroes.isNotEmpty()
        this.byFinger = held && flying
        if (!this.byFinger) pull?.stopRecording()
    }

    /** The pages of a flight about [tabId], or none if it cannot fly. Those in flight already go on from where they are. */
    private fun pagesOf(
        tabId: String?,
        pair: SplitPair?,
        byFinger: Boolean,
    ): List<FlownPage> {
        val beside = tabId?.let { pair?.other(it) }
        val ids = listOfNotNull(beside, tabId)
        val hasPanes = beside == null || SplitSlot.entries.all { panes(it) != null }
        if (!hasPanes || !canFly(ids)) return emptyList()
        val cards = ids.associateWith { cardOf(it) ?: return emptyList() }
        val slots = ids.associateWith { id -> if (beside == null) null else pair?.slotOf(id) }
        val goesOn = flying && !byFinger && heroes.associate { it.tabId to it.slot } == slots
        val pages = if (goesOn) heroes else ids.map { FlownPage(it, slots[it], cards.getValue(it)) }
        for (page in pages) {
            val card = cards.getValue(page.tabId)
            page.card = card.atTheEdgeAtMost()
            page.isInSight = isInSight(card)
            page.other = pages.firstOrNull { it !== page }
        }
        if (goesOn || !byFinger || beside == null) return pages
        val grab = pull?.grabbedAt ?: return pages
        // On top, too, is the page that the finger has: the one it is over or, on a bar between the two, nearer to.
        val led = pages.sortedByDescending { page -> page.slot?.let(panes)?.distanceTo(grab) ?: 0f }
        led.first().leader = led.last()
        return led
    }

    /** Whether the tab that is chosen goes behind the page, rather than beside it. */
    private val picksBehind: Boolean get() = picker?.place == TabPickPlace.Behind

    /** The page on screen draws back by itself, with no hero for it. */
    internal fun startPicking() {
        opening = true
        heroes = emptyList()
        endFlight()
    }

    /**
     * [tabId], just chosen, flies into the pane beside the page or to the whole screen behind it, or a new tab without
     * one; or the page goes back.
     */
    internal fun endPicking(tabId: String?) {
        opening = false
        // One still on its way out of a finger's hold gets there all the same.
        val landing = if (flying) heroes.filter { it.lands } else emptyList()
        val chosen = tabId?.let { id -> cardOf(id)?.let { chosenPage(id, it) } }
        heroTabId = tabId
        // The page is over one that comes up behind it.
        heroes = if (picksBehind) listOfNotNull(chosen) + landing else landing + listOfNotNull(chosen)
        flying = heroes.isNotEmpty()
        byFinger = landing.isNotEmpty()
        if (!byFinger) pull?.stopRecording()
    }

    private fun chosenPage(
        tabId: String,
        card: Rect,
    ): FlownPage? {
        val slot = if (picksBehind) null else picker?.slot?.opposite
        if (slot != null && panes(slot) == null) return null
        // The tab shown last can be anywhere among the cards.
        return FlownPage(tabId, slot, card.atTheEdgeAtMost()).also { it.isInSight = isInSight(card) }
    }

    /**
     * How much is to be seen of a [hero]. One let go of over its window's place gives way, with the switcher behind it, to
     * the window itself, which has its row of controls by then. So does one at a side, which is laid out anew for it: while a tab
     * is to be chosen, once it is there ([uncover]).
     */
    internal fun heroAlpha(hero: FlownPage): Float =
        when {
            !hero.lands -> 1f
            !opening && (picksBehind || landsAnew) -> minOf(backdropAlpha.coerceIn(0f, 1f), cover)
            else -> cover
        }

    /** The page let go of is laid out anew where it lands, so what the finger held is not what it looks like there. */
    private val landsAnew: Boolean get() = pull?.lastTarget?.side != null

    /** How much what the finger held covers of the page itself, once the two lie on each other. */
    private var cover by mutableFloatStateOf(1f)

    /** The page that has landed gives way to itself as it is laid out there. */
    internal suspend fun uncover(motion: FetchMotion) {
        if (heroes.any { it.lands } &&
            landsAnew
        ) {
            animate(cover, 0f, animationSpec = motion.quick()) { value, _ -> cover = value }
        }
    }

    /**
     * Where the page shows through the switcher while a tab is chosen to go beside it or behind it. Null once that is over, and while
     * a hero has the page: from a finger's hold, before the hero is told that it lands, until it is there and gives way.
     */
    internal fun pageInSight(): RoundRect? {
        val picker = picker?.takeIf { it.isShown } ?: return null
        if (flying && byFinger && cover == 1f) return null
        return picker.pageAt(picker.madeRoom)
    }

    /** How much of what is at [bounds] has the switcher behind it, rather than the page it draws around. */
    private fun backgroundAt(bounds: Rect?): Float {
        if (!picks) return backgroundAlpha
        val page = pageInSight()?.boundingRect ?: return 1f
        if (bounds == null || bounds.isEmpty || !page.overlaps(bounds)) return 1f
        val over = page.intersect(bounds)
        return 1f - (over.width * over.height) / (bounds.width * bounds.height)
    }

    /** How much of the shell has the switcher behind it. */
    internal val shellBackground: Float get() = backgroundAt(shellBounds())

    /** And of the Back / Forward pill. */
    internal val navigationBackground: Float get() = backgroundAt(navigationBounds())

    // The pages keep their cards till they have gone, for the heroes' last layout ([heroBounds]).
    internal fun endFlight() {
        flying = false
        byFinger = false
        pull?.stopRecording()
    }

    /** What the finger leaves behind of one [page]. */
    internal class Dropped(
        val page: FlownPage,
        /** How far its edges are off its way. */
        val offset: Rect,
        val velocity: Offset,
    )

    /** What the finger leaves behind as it lets go of [pull], for the switcher to go on from. */
    internal class LetGo(
        val fraction: Float,
        val velocity: Float,
        val pages: List<Dropped>,
    )

    /**
     * How [pull] stands as it is let go, for the page to go on to its card, or if it [lands] to its half or its window's
     * place, which is all of its way [at once][isThere] if there is no tab to be chosen first.
     */
    internal fun letGo(
        pull: SwitcherPull,
        lands: Boolean = false,
        isThere: Boolean = false,
    ): LetGo {
        val fraction = pull.fraction ?: 0f
        val page = switcher?.takeIf { it.isAttached }?.size?.let { page(it.width.toFloat(), it.height.toFloat()) }
        if (page == null || !flying) return LetGo(fraction, pull.fractionVelocity(), emptyList())
        val pages =
            heroes.map { hero ->
                val now = heroBounds(hero, page)
                if (lands && isThere) {
                    val offset = now.from(wayToHalf(1f))
                    hero.land(from = offset.reach())
                    Dropped(hero, offset, pull.fingerVelocity())
                } else if (lands) {
                    hero.land(from = now.from(wayToHalf(fraction)).reach())
                    val ahead = fraction + pull.fractionVelocity() * VELOCITY_STEP
                    val way = (wayToHalf(ahead).topLeft - wayToHalf(fraction).topLeft) / VELOCITY_STEP
                    Dropped(hero, now.from(wayToHalf(fraction)), pull.fingerVelocity() - way)
                } else {
                    val offset = now.from(heroOnItsWay(hero, page, fraction))
                    Dropped(hero, offset, pull.offsetVelocity(held(hero, page)))
                }
            }
        return LetGo(fraction, pull.fractionVelocity(), pages)
    }

    /** Where the page that draws back to its half, or its window's place, is, [fraction] of the way there. */
    private fun wayToHalf(fraction: Float): Rect = picker?.pageAt(fraction.coerceIn(0f, 1f))?.boundingRect ?: Rect.Zero

    /** Drawn smaller about the [finger][SwitcherPull.finger] that has it, by as much as it is over a target. */
    private fun Rect.aimed(pull: SwitcherPull): Rect {
        val aim = pull.aim.value
        val aimed = pull.aimedWidth
        if (aim <= 0f || width <= aimed) return this
        val scale = 1f + (aimed / width - 1f) * aim
        val finger = pull.finger
        return Rect(finger + (topLeft - finger) * scale, finger + (bottomRight - finger) * scale)
    }

    private fun held(
        hero: FlownPage,
        page: Rect,
    ): HeldPage =
        HeldPage(
            place = hero.place(page),
            wayAt = { heroOnItsWay(hero, page, it) },
            leader = hero.leader?.let { held(it, page) },
        )

    /** Where it stands at 0: in its pane, or as the [page] that fills the screen. */
    private fun FlownPage.place(page: Rect): Rect = slot?.let(panes) ?: page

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
     * In a flight that began under a finger, or of a split view's two pages, the grid has a way of its own instead
     * ([OtherCards]).
     */
    internal fun zoom(
        page: Rect,
        density: Density,
    ): Zoom? {
        if (!flying && (!picks || makesWay)) return null
        val fraction = fraction.coerceIn(0f, 1f)
        if (goesAlone) return OtherCards.UnderAPage.zoom(page, fraction, density)
        val hero = heroes.firstOrNull() ?: return null
        val zoom = zoomInto(page, hero.card, fraction) ?: return null
        // A page turned back before it was all the way out of a finger's hold is still off its way. The grid goes
        // along as the page fills the screen, so nothing comes between the two, and not at all while at rest.
        val offset = hero.drift.value.topLeft * (1f - fraction)
        return Zoom(zoom.scale, zoom.translationX + offset.x, zoom.translationY + offset.y)
    }

    private fun zoomInto(
        page: Rect,
        rest: Rect,
        fraction: Float,
    ): Zoom? {
        if (rest.width <= 0f) return null
        val scale = (page.width / rest.width).pow(1f - fraction)
        val anchorX = page.center.x + (rest.center.x - page.center.x) * fraction
        val anchorY = page.top + (rest.top - page.top) * fraction
        return Zoom(scale, anchorX - rest.center.x * scale, anchorY - rest.top * scale)
    }

    /**
     * Where [hero] shows now: its card's picture where the zoom has it, so the two move as one, only taller while
     * the page's shape gives way to the card's. At 0 that is the [page] or, in split view, its pane.
     *
     * It follows the last flight's card even once [flying] ends: the hero can be laid out once
     * more before it leaves, and must not jump back to the page or onto the card meanwhile.
     */
    internal fun heroBounds(
        hero: FlownPage,
        page: Rect,
    ): Rect {
        val way = heroOnItsWay(hero, page, fraction.coerceIn(0f, 1f))
        val pull = pull?.takeIf { it.fraction != null && !hero.lands } ?: return way.moved(hero.drift.value)
        return way.translate(pull.offsetOf(held(hero, page))).aimed(pull)
    }

    /** Where the page is that the finger has, or had over a target a moment ago; null without one. */
    internal fun heldBounds(size: Size): Rect? =
        heroes.lastOrNull()?.takeIf { flying && pull?.let { it.isHeld || it.aim.value > 0f } == true }?.let {
            heroBounds(it, page(size.width, size.height))
        }

    /** Where [hero] is at [fraction] with no finger to follow. */
    private fun heroOnItsWay(
        hero: FlownPage,
        page: Rect,
        fraction: Float,
    ): Rect {
        if (hero.lands) return wayToHalf(picker?.madeRoom ?: fraction)
        val place = hero.place(page)
        val rest = hero.card
        val zoom = zoomInto(place, rest, fraction) ?: return place
        val card = Rect(zoom.apply(rest.topLeft), zoom.apply(rest.bottomRight))
        val pageAspect = place.height / place.width
        val aspect = pageAspect + (card.height / card.width - pageAspect) * fraction
        return Rect(card.left, card.top, card.right, card.top + card.width * aspect)
    }

    /**
     * The hero's corners, on their way to its card's [radius]: a held page is a card from the first of the way, and one
     * in a pane has round corners there already, of [paneRadius].
     */
    internal fun heroCorner(
        hero: FlownPage,
        fraction: Float,
        radius: Dp,
        paneRadius: Dp,
    ): Dp =
        when {
            hero.slot != null -> {
                lerp(paneRadius, radius, fraction)
            }

            byFinger -> {
                val held = lerp(0.dp, lerp(HELD_CORNER, radius, fraction), ramp(fraction, HELD_ROUNDED))
                val half = lerp(0.dp, paneRadius, ramp(fraction, HELD_ROUNDED))
                if (hero.lands) lerp(half, held, hero.leftToLand) else held
            }

            else -> {
                lerp(0.dp, radius, fraction)
            }
        }

    /** The middle of the gap between two [heroes], and which way they lie; null for a page alone. */
    internal fun heroGap(size: Size): Pair<Offset, SplitAxis>? {
        val hero = heroes.lastOrNull() ?: return null
        val other = hero.other ?: return null
        val page = page(size.width, size.height)
        val (place, beside) = hero.place(page) to other.place(page)
        val (now, then) = heroBounds(hero, page) to heroBounds(other, page)
        val isAcross = place.right <= beside.left || beside.right <= place.left
        // The handle stands in the middle of the screen, which is not quite that of a pane below a status bar.
        return if (isAcross) {
            val x = if (place.left < beside.left) now.right + then.left else then.right + now.left
            Offset(x / 2, size.height / 2 + now.center.y - place.center.y) to SplitAxis.Across
        } else {
            val y = if (place.top < beside.top) now.bottom + then.top else then.bottom + now.top
            Offset(size.width / 2 + now.center.x - place.center.x, y / 2) to SplitAxis.Down
        }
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

    /** [bounds] in the switcher's coordinates, in the root's pixels. */
    internal fun inRoot(bounds: Rect): Rect? =
        switcher?.takeIf { it.isAttached }?.let { bounds.translate(it.positionInRoot()) }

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
        // meanwhile, as the others do behind a finger's, is still to be measured: it can be picked. So are all of them
        // as the page's own card leaves them for its half.
        if (flying && !picks && tabId in cardBounds) return
        val root = cards ?: switcher ?: return
        if (!root.isAttached || !picture.isAttached) return
        cardBounds[tabId] = root.localBoundingBoxOf(picture, clipBounds = false)
    }

    internal fun forget(tabId: String) {
        cardBounds.remove(tabId)
        pictures.remove(tabId)
        awaited.remove(tabId)
    }

    internal fun planned(cards: PlannedCards) {
        plans += cards
    }

    internal fun unplanned(cards: PlannedCards) {
        plans -= cards
    }

    /**
     * Where [tabId]'s card shows its picture at rest. One too far away to be laid out lies from any that is as their
     * grid's plan says: looked up once a flight, with nothing composed for it.
     */
    private fun cardOf(tabId: String): Rect? =
        cardBounds[tabId] ?: plans.firstNotNullOfOrNull { it.pictureOf(tabId, cardBounds) }

    /**
     * Moved to right behind the switcher's top or bottom edge from further away. Nothing shows from there on, and a page
     * with a whole list to cross would be gone in a frame.
     */
    private fun Rect.atTheEdgeAtMost(): Rect {
        val root = switcher?.takeIf { it.isAttached } ?: return this
        return translate(0f, top.coerceIn(-height, root.size.height.toFloat()) - top)
    }

    /**
     * Whether the pages of [tabIds] can fly: if anything shows of the card of one of them. Its whole picture is too much
     * to ask for, as no card shows that on a phone on its side.
     */
    internal fun canFly(tabIds: Collection<String>): Boolean =
        tabIds.any { id -> cardBounds[id]?.let(::isInSight) == true }

    /** Whether anything shows of a card at [bounds]. */
    private fun isInSight(bounds: Rect): Boolean =
        !bounds.isEmpty && viewport()?.deflate(EDGE_SLOP)?.overlaps(bounds) == true

    /** What the dock leaves of the switcher for the cards. */
    private fun viewport(): Rect? {
        val root = switcher?.takeIf { it.isAttached } ?: return null
        return Rect(0f, 0f, root.size.width.toFloat(), (root.size.height - dockHeightPx).toFloat())
    }
}

/** How far [point] is from it, 0 inside. */
private fun Rect.distanceTo(point: Offset): Float =
    (point - Offset(point.x.coerceIn(left, right), point.y.coerceIn(top, bottom))).getDistance()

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
            if (transition.flying || transition.makesWay || transition.picks) return@graphicsLayer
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
            val aim = transition.pull?.aim?.value ?: 0f
            alpha = transition.chromeAlpha * (1f - aim * (1f - AIMED_CARDS_ALPHA))
            // Toward the room they will have, unless none of them is to be chosen.
            val stays = transition.pull?.cardsStay ?: 0f
            val lower = aim * (1f - stays) * AIMED_CARDS_DROP.toPx()
            val zoom = transition.zoom(transition.page(size.width, size.height), density = this)
            if (zoom == null) {
                scaleX = transition.fallBackScale
                scaleY = transition.fallBackScale
                translationY = lower
                return@graphicsLayer
            }
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = zoom.scale
            scaleY = zoom.scale
            translationX = zoom.translationX
            translationY = zoom.translationY + lower
        }
    }

/**
 * A [hero]: [card]'s [picture] at [TabSwitcherTransition.heroBounds], from the page (the switcher's
 * bounds below the status bar, where the page shows) to its card's picture as the grid's zoom
 * carries it, its corners rounding to the card's as it lands. Pulled by a finger it is the live page,
 * a card with round corners from the first of the way, which gives way to the picture as it lands. Out of a pane it is
 * that from the start, with the ring of the pane that [has the focus][isFocused], which stays behind. The picture of a
 * page that is still covered blurs as it nears the page, as its cover is (`PageCoverLook`).
 */
@Composable
internal fun SwitcherHero(
    transition: TabSwitcherTransition,
    hero: FlownPage,
    card: TabCard,
    isPrivate: Boolean,
    isFocused: Boolean,
    picture: ImageBitmap?,
    isAwaited: Boolean,
    modifier: Modifier = Modifier,
) {
    val radius = FetchTheme.shapes.radii.control
    val paneRadius =
        FetchTheme.shapes.radii.let {
            if (hero.lands && transition.picker?.place == TabPickPlace.Behind) it.dockedSheet else it.card
        }
    val border = FetchTheme.colors.border
    val ring = if (isPrivate) FetchTheme.colors.privateAccent else FetchTheme.colors.accent
    TabPictureContent(
        card = card,
        isPrivate = isPrivate,
        picture = picture,
        awaited = isAwaited,
        modifier =
            modifier
                .layout { measurable, constraints ->
                    val width = constraints.maxWidth
                    val height = constraints.maxHeight
                    val bounds = transition.heroBounds(hero, transition.page(width.toFloat(), height.toFloat()))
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
                    shape = RoundedCornerShape(transition.heroCorner(hero, fraction, radius, paneRadius))
                    clip = true
                    alpha = transition.heroAlpha(hero)
                }.drawWithContent {
                    val page = if (transition.byFinger) transition.pull?.page(hero.tabId) else null
                    val live =
                        if (hero.lands) 1f else 1f - ramp(transition.fraction - LIVE_UNTIL, 1f - LIVE_UNTIL)
                    val drawsLive = page != null && page.size.width > 0 && live > 0f
                    val still = if (transition.byFinger && page == null) transition.pull?.still(hero.tabId) else null
                    if (still != null) {
                        val cover = maxOf(size.width / still.width, size.height / still.height)
                        translate(left = (size.width - still.width * cover) / 2f) {
                            scale(cover, pivot = Offset.Zero) { drawImage(still) }
                        }
                    } else if (!drawsLive || live < 1f) {
                        drawContent()
                        // The live page brings its own loader.
                        transition.pull?.covers?.get(hero.tabId)?.run {
                            drawOnHero(transition.fraction, hasLoader = !transition.byFinger)
                        }
                    }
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
                    val isPane = hero.slot != null
                    if (!isPane && !transition.byFinger) return@drawWithContent
                    val fraction = transition.fraction.coerceIn(0f, 1f)
                    val corner = CornerRadius(transition.heroCorner(hero, fraction, radius, paneRadius).toPx())

                    // The outer half is cut off.
                    fun outline(
                        color: Color,
                        width: Dp,
                        alpha: Float,
                    ) = drawRoundRect(color, cornerRadius = corner, style = Stroke(width.toPx() * 2), alpha = alpha)

                    // Its edge, on a page of the background's color. The card brings its own.
                    outline(border, HELD_BORDER, if (isPane) live else ramp(fraction, HELD_ROUNDED) * live)
                    if (isPane && isFocused) outline(ring, PANE_RING, 1f - ramp(fraction, PANE_RING_GONE))
                }
                // The card says all of this already; the hero is only a picture in flight.
                .clearAndSetSemantics { testTag = TAB_HERO_TAG },
    )
}

/** The split view's handle between its two pages, going as they leave their panes: it has nothing more to divide. */
@Composable
internal fun HandleStandIn(
    transition: TabSwitcherTransition,
    modifier: Modifier = Modifier,
) {
    val color = FetchTheme.colors.contentMuted
    Box(
        modifier.fillMaxSize().drawBehind {
            val alpha = 1f - ramp(transition.fraction, HELD_ROUNDED)
            if (alpha <= 0f) return@drawBehind
            val (at, axis) = transition.heroGap(size) ?: return@drawBehind
            drawSplitHandle(color, axis, at, alpha)
        },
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
 * note's toolbar. Where the page is still behind it, drawing back for another tab to be chosen, it is the glass of the
 * bar, [pageGlass].
 */
@Composable
internal fun DockShell(
    transition: TabSwitcherTransition,
    pageGlass: FetchGlass,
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
        if (transition.picks) {
            Box(
                Modifier
                    .matchParentSize()
                    .fetchGlassFade { 1f - transition.shellBackground }
                    .fetchGlass(pageGlass, shape),
            )
        }
        Box(
            Modifier
                .matchParentSize()
                .fetchGlassFade { transition.shellThinness * transition.shellBackground }
                .fetchGlass(glass, shape),
        )
        Box(
            Modifier
                .matchParentSize()
                .fetchGlassFade { transition.shellThickness * transition.shellBackground }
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
                .fetchGlassFade { transition.navigationAlpha * (1f - transition.navigationBackground) }
                .fetchGlass(pageGlass, shape),
        )
        Box(
            Modifier
                .matchParentSize()
                .fetchGlassFade { transition.navigationAlpha * transition.navigationBackground }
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

/** What the other cards draw back to while the page in hand is over a target, and how far down. */
private const val AIMED_CARDS_ALPHA = 0.35f
private val AIMED_CARDS_DROP = 24.dp

/** Between two looks at a page's way, in seconds. */
private const val VELOCITY_STEP = 0.001f

/** The ring of the pane with the focus has gone by here. */
private const val PANE_RING_GONE = 0.3f

/** Pixels off its way at which what is behind the hero would show. */
private const val DRIFT_IN_SIGHT = 4f

/** Less than this of a card in sight is a matter of rounding. */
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
