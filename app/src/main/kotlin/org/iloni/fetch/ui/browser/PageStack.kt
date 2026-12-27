package org.iloni.fetch.ui.browser

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.ui.split.PaneMotion
import org.iloni.fetch.ui.split.PanePose
import org.iloni.fetch.ui.tabs.TabPictures
import kotlin.math.roundToInt

/** What the page area shows for one tab. */
@Immutable
internal data class PageContent(
    val tabId: String?,
    val session: EngineSession?,
    val isPrivate: Boolean,
    val showsNewTabPage: Boolean,
    /** Its page is on its way, but has no address yet. */
    val opening: Boolean,
)

/** The page in the other pane of the split view. */
@Immutable
internal data class SplitBeside(
    val content: PageContent,
    /** The active tab's side. */
    val activeSide: SplitSlot,
    val ratio: Float,
    /** Whether a new pane is simply in its place: a tab dropped there is on its way into it. */
    val inPlace: Boolean = false,
    /** Whether something over it shows its page until it is there, so that it need not wait to be seen. */
    val isCarried: Boolean = false,
)

/** The floating tab's page, for the window it stands in. */
@Immutable
internal data class FloatingContent(
    val content: PageContent,
    /** False while the window is parked, when the page is one in the background. */
    val isOut: Boolean,
)

/** One tab's page in the [PageStack]. */
@Stable
internal class PageLayer(
    content: PageContent,
    isRevealed: Boolean,
    /** Keeps the layers' views in one order while what is on top changes. */
    val order: Int,
    slot: Int,
) {
    /** Followed while the tab is the active one, then left as it was. */
    var content by mutableStateOf(content)

    /** Its place on the strip that a swipe slides ([PageSlide]). */
    var slot by mutableStateOf(slot)

    /** False while the page waits, under the one before it, for something to show. */
    var isRevealed by mutableStateOf(isRevealed)

    /** Whether showing the page now shows it, or the picture of one still to load, not an empty surface. */
    var isReady by mutableStateOf(false)

    /** True while an animation of the page's own brings it in: until it ends, it covers nothing. */
    var isArriving by mutableStateOf(false)

    /** Its pane in the split view; null for a page that fills the screen. */
    var side by mutableStateOf<SplitSlot?>(null)

    /** True for the pane that goes out over its edge as the other one takes the whole screen. */
    var isClosing by mutableStateOf(false)

    /** Where the page stands between the whole screen and its pane. */
    var pane by mutableStateOf(PaneMotion())

    /** On its way from the floating tab's window to its place, over the page that makes room for it. */
    var isLanding by mutableStateOf(false)

    val alpha = Animatable(1f)
}

/**
 * The pages on screen while the active tab changes. A tab's page is drawn by a view of its own,
 * whose surface stays empty until the engine's first frame, up to some tenths of a second. So the
 * page before it stays up, live and at full size, until the new one [is ready][PageLayer.isReady]
 * (at most [HOLD_MS], after which the tab's cover stands in), and the new one then fades in over
 * it, on [FetchMotion.quick]. With reduced motion it replaces it at once, as soon as it is ready.
 *
 * Every page keeps its own fade, so tabs picked in quick succession never wait for one another: a
 * fade under way goes on while the next page gets ready, a page that never got to show is
 * dropped, and going back to a page still on screen only takes away what came over it.
 *
 * A swipe on the pill moves between tabs instead ([drag], [release]): the pages stand side by side
 * in slots and [slide] under the finger, the tab coming in behind its [PageFace]. The tab it lands
 * on becomes the active one in the slot it came in from, so nothing jumps, and its face goes once
 * the page is in place and ready. Pages in other slots leave when out of view.
 *
 * A page that brings itself in, as a new tab's does, comes in on top at once, without the fade,
 * and the page before it stays up until it has arrived.
 *
 * In split view two pages are on screen for good: the active tab's, in the pane with the focus, and
 * its [companion]. Both stay in the views they had, so moving the focus, resizing, swapping sides and
 * opening or closing the split never leaves either page without its surface.
 *
 * The page of a floating tab is a layer too, so that it keeps its view on its way between the stage, a pane and its
 * window ([float]).
 *
 * A tab that shows another session's page, such as a preview put in its page's place, changes pages as between two tabs.
 */
@Stable
internal class PageStack(
    private val scope: CoroutineScope,
    val slide: PageSlide = PageSlide(scope),
) {
    /** From the bottom up. A page that is not revealed yet is at the very bottom, out of sight. */
    var layers: List<PageLayer> by mutableStateOf(emptyList())
        private set

    /** The active tab's page. */
    var current: PageLayer? by mutableStateOf(null)
        private set

    /** The page beside the active tab's, in split view. */
    var companion: PageLayer? by mutableStateOf(null)
        private set

    /** The page in the floating tab's window, over all of [layers] and in none of them; null while none of it shows. */
    var floating: PageLayer? by mutableStateOf(null)
        private set

    /** What swipes show of tabs whose pages have nothing to show yet, at most one to a slot. */
    var faces: List<PageFace> by mutableStateOf(emptyList())
        private set

    /**
     * True while something over the pages brings the active tab's in, such as the window it was previewed in
     * opening to its size. The page waits under the last one until then, and is there at once, without a fade.
     */
    var isCovered by mutableStateOf(false)

    /**
     * How many pages were there at once like that. The status bar over the last page must not fade to the color of such a
     * page: what brought it in has shown that already.
     */
    var broughtIn by mutableIntStateOf(0)
        private set

    /** The tab a swipe let go toward, until it is the active one. */
    private var landing: Landing? = null

    private var created = 0

    /**
     * The page the user sees: the active tab's, or until that is revealed the one before it. While
     * pages slide, the live one on its way out, until the last of it has left.
     */
    val shown: PageLayer? by derivedStateOf {
        val active = current
        layers.lastOrNull { it.isRevealed && it.slot != active?.slot && !isFaced(it) && slide.inView(it.slot) }
            ?: active?.takeIf { it.isRevealed }
            ?: layers.lastOrNull { it.isRevealed }
    }

    /** The face that fills most of the page area while the page [shown] is on its way out. */
    val leaning: PageFace? by derivedStateOf {
        faceIn(slide.position.roundToInt())?.takeIf { it.slot != shown?.slot }
    }

    /** Whether the active tab's page is in place, with no other in view and no finger on it. */
    private val isHome: Boolean by derivedStateOf {
        val slot = current?.slot
        slot != null && !slide.isDragged &&
            slide.inView(slot) && !slide.inView(slot - 1) && !slide.inView(slot + 1)
    }

    /**
     * Whether all [layer] still does is fade out over the active tab's page, as after going back to a tab that
     * had not left the screen yet. The user is on the page under it by then, which touches are for.
     */
    fun isFadingOverActive(layer: PageLayer): Boolean {
        val active = current?.takeIf { it.isRevealed } ?: return false
        return layer !== companion && layer.side == null && !layer.isClosing && layer.slot == active.slot &&
            layers.indexOf(layer) > layers.indexOf(active)
    }

    fun isFaced(layer: PageLayer): Boolean = faceIn(layer.slot) != null

    /** The face that stands for the tab in [slot], if its page does not yet. */
    private fun faceIn(slot: Int) = faces.firstOrNull { it.slot == slot && !it.isLeaving }

    /**
     * Makes [content] the active tab's page, on the way into composition, so the page before it
     * never leaves the screen in between. A [cut] shows it at once: something else covers the
     * change, or the page before it cannot be kept. While [arriving], the page brings itself in.
     * With [beside] it has a pane of its own next to that page; without, a split view ends, and does so
     * at once if its panes are [still], as in a fold: the page going out is never laid out anew. A page alone can
     * be laid out for the pane on a [side] as well, ahead of the one that is to go beside it. The page of the
     * floating tab's window comes from there ([landsFrom]).
     */
    fun show(
        content: PageContent,
        cut: Boolean,
        arriving: Boolean = false,
        beside: SplitBeside? = null,
        still: Boolean = cut,
        side: SplitSlot? = null,
        landsFrom: () -> PanePose? = { null },
    ) {
        land(content, landsFrom, cut)
        if (beside != null) {
            land(beside.content, landsFrom, cut)
            split(content, beside, cut)
            return
        }
        // One that was still to come in is let through to the screen if it is what stays.
        companion?.let { if (it.content.isSamePageAs(content)) it.isRevealed = true }
        companion = null
        place(content, cut, arriving)
        current?.let { active ->
            active.isArriving = arriving
            if (side != null) {
                active.side = side
            } else if (active.side != null) {
                unsplit(active, still = cut || still)
            }
        }
    }

    /**
     * Has the page of [window] stand in the floating tab's window, on the way into composition and ahead of [show]: a
     * page that was on the stage is then no longer one that leaves it. Parked, or without a floating tab (null), the last
     * one stays for as long as it is [in sight][isInSight], unless [show] takes it, or the other set of tabs shows.
     */
    fun float(
        window: FloatingContent?,
        isInSight: Boolean,
        isPrivate: Boolean,
    ) {
        val before = floating?.takeIf { it.content.isPrivate == isPrivate }
        val content = window?.content
        val same = before?.takeIf { content != null && it.content.isSamePageAs(content) }
        floating =
            when {
                content == null -> {
                    before.takeIf { isInSight }
                }

                window.isOut -> {
                    same?.also { it.content = content }
                        ?: takeFromStage(content)
                        ?: layer(content, isRevealed = true, slot = 0)
                }

                !isInSight -> {
                    null
                }

                // Pulled out by its handle, it is in the background until the finger lets go: a picture.
                else -> {
                    same ?: layer(content.copy(session = null, opening = true), isRevealed = true, slot = 0)
                }
            }
    }

    /** The layer that has [content] on the stage, which is then without it. */
    private fun takeFromStage(content: PageContent): PageLayer? {
        val layer = layers.firstOrNull { it.content.isSamePageAs(content) } ?: return null
        layers = layers - layer
        if (layer === current || layer === companion) {
            // What was beside it has the stage now.
            if (layer === current) current = companion
            companion = null
        }
        layer.content = content
        layer.side = null
        layer.isClosing = false
        layer.isArriving = false
        layer.isRevealed = true
        layer.pane = PaneMotion()
        layer.isLanding = false
        scope.launch { layer.alpha.snapTo(1f) }
        return layer
    }

    /** Has the window's page, now that of [content], go on [from] where the window has it to its place on the stage. */
    private fun land(
        content: PageContent,
        from: () -> PanePose?,
        cut: Boolean,
    ) {
        val layer = floating?.takeIf { it.content.isSamePageAs(content) } ?: return
        floating = null
        // A picture alone has no view to keep.
        if (cut || layer.content.session == null) return
        layer.slot = current?.slot ?: 0
        Snapshot.withoutReadObservation(from)?.let {
            layer.pane = PaneMotion(it)
            layer.isLanding = true
        }
        layers = layers + layer
    }

    /** [active] takes the whole screen again, and the pane beside it goes out over its edge. */
    private fun unsplit(
        active: PageLayer,
        still: Boolean,
    ) {
        active.side = null
        if (still) {
            active.isRevealed = true
            active.pane = PaneMotion()
            layers = listOf(active)
            return
        }
        layers.forEach { layer -> if (layer.side != null) layer.isClosing = true }
    }

    /** The two pages of the split view, each in the layer it has if there is one. */
    private fun split(
        content: PageContent,
        beside: SplitBeside,
        cut: Boolean,
    ) {
        val before = current
        landing = null
        faces = emptyList()
        val slot = before?.slot ?: 0
        slide.snapTo(slot)
        val kept = !cut && before != null && before.content.mayStayUnder(content)

        fun pane(
            content: PageContent,
            side: SplitSlot,
        ): PageLayer {
            val known =
                layers.firstOrNull {
                    it.content.isSamePageAs(content) &&
                        it.content.isPrivate == content.isPrivate
                }
            val rest = PanePose.pane(side, beside.ratio)
            val layer = known ?: layer(content, isRevealed = !kept, slot)
            layer.content = content
            layer.slot = slot
            layer.isArriving = false
            layer.isClosing = false
            if (!kept || beside.isCarried) layer.isRevealed = true
            // A page that comes to a split view already open is in its pane from the start.
            val opens = before?.side == null && before?.content?.tabId in listOf(content.tabId, beside.content.tabId)
            when {
                cut -> layer.pane = PaneMotion(rest)
                known == null -> layer.pane = PaneMotion(if (opens && !beside.inPlace) PanePose.closed(side) else rest)
            }
            layer.side = side
            return layer
        }

        val active = pane(content, beside.activeSide)
        val other = pane(beside.content, beside.activeSide.opposite)
        val panes = listOf(other, active)
        val leaving = if (kept) layers.filter { it.isRevealed && it !in panes }.atMost(MAX_REVEALED) else emptyList()
        val (seen, waiting) = panes.partition { it.isRevealed }
        // The order they are in stays while it can: it changes nothing between two panes.
        val order = waiting + leaving + seen
        if (order.size != layers.size || !layers.containsAll(order)) layers = order
        current = active
        companion = other
    }

    private fun place(
        content: PageContent,
        cut: Boolean,
        arriving: Boolean,
    ) {
        val before = current
        if (before != null && before.content.isSamePageAs(content)) {
            before.content = content
            // Whatever covers the change covers the end of a slide too.
            if (cut && slide.position != before.slot.toFloat()) slide.snapTo(before.slot)
            return
        }
        val swiped = landing?.takeIf { it.tabId == content.tabId }
        landing = null
        if (before != null && !cut && swiped == null && before.side == null &&
            before.content.isSameNewTabPageAs(content)
        ) {
            // The very same page: it goes on as it is, on its way in too, now as the next tab's.
            layers = layers.filter { it === before || it.content.tabId != content.tabId }
            before.content = content
            return
        }
        val slot = before?.slot ?: 0
        val known = layers.firstOrNull { it.content.isSamePageAs(content) }
        when {
            before == null || cut || !before.content.mayStayUnder(content) -> {
                val layer = layer(content, isRevealed = true, slot)
                layers = listOf(layer)
                faces = emptyList()
                current = layer
                slide.snapTo(slot)
            }

            swiped != null -> {
                val layer = known ?: layer(content, isRevealed = true, swiped.slot)
                layer.content = content
                layer.slot = swiped.slot
                layer.isRevealed = true
                // A page still behind its face was never seen: the face alone goes on past.
                val leaving = layers.filter { it !== layer && it.isRevealed && !isFaced(it) }
                layers = leaving.atMost(MAX_REVEALED) + layer
                // What is left of a fading face is nothing without its page.
                faces = faces.filter { face -> !face.isLeaving || layers.any { it.slot == face.slot } }
                current = layer
            }

            arriving -> {
                val layer = layer(content, isRevealed = true, slot)
                // The same tab may still be on its way out, under the page it now comes in over.
                layers = layers.filter { it.isRevealed && it !== known }.atMost(MAX_REVEALED) + layer
                current = layer
            }

            known != null -> {
                known.content = content
                layers = layers.filter { it.isRevealed }
                current = known
            }

            else -> {
                val layer = layer(content, isRevealed = false, slot)
                layers = listOf(layer) + layers.filter { it.isRevealed }.atMost(MAX_REVEALED)
                current = layer
            }
        }
    }

    /** Brings the active tab's page in once it is ready. */
    suspend fun settle(motion: FetchMotion) {
        val layer = current ?: return
        companion?.let { other ->
            settlePanes(listOf(other, layer), motion)
            return
        }
        slide.moveTo(layer.slot, motion)
        if (!layer.isRevealed) {
            val covered = isCovered
            if (covered) snapshotFlow { isCovered }.first { !it }
            withTimeoutOrNull(HOLD_MS) { snapshotFlow { layer.isReady }.first { it } }
            layer.alpha.snapTo(if (covered) 1f else 0f)
            if (covered && !motion.reducedMotion) broughtIn++
            layer.isRevealed = true
            layers = layers - layer + layer
        }
        layers.drop(layers.indexOf(layer) + 1).filter { it.slot == layer.slot }.forEach { fade(it, 0f, motion) }
        fade(layer, 1f, motion)
    }

    /** Brings both panes in together, over what was on screen before them. */
    private suspend fun settlePanes(
        panes: List<PageLayer>,
        motion: FetchMotion,
    ) {
        val waiting = panes.filter { !it.isRevealed }
        if (waiting.isNotEmpty()) {
            val covered = isCovered
            if (covered) snapshotFlow { isCovered }.first { !it }
            withTimeoutOrNull(HOLD_MS) { snapshotFlow { waiting.all { it.isReady } }.first { it } }
            for (layer in waiting) {
                layer.alpha.snapTo(if (covered) 1f else 0f)
                layer.isRevealed = true
            }
            layers = layers - waiting.toSet() + waiting
        }
        layers.filter { it !in panes }.forEach { fade(it, 0f, motion) }
        panes.forEach { fade(it, 1f, motion) }
    }

    /** The pages follow a swipe, [offset] pixels from where it took them, toward [left] or [right]. */
    fun drag(
        offset: Float,
        left: PageNeighbor?,
        right: PageNeighbor?,
        pictures: TabPictures,
    ) {
        val slot = current?.slot ?: return
        slide.drag(offset, slot)
        when {
            slide.position < slot -> left?.let { face(it, slot - 1, pictures) }
            slide.position > slot -> right?.let { face(it, slot + 1, pictures) }
        }
    }

    /**
     * The swipe let go at [velocity] pixels per second: the pages go on [to] the tab on that [side]
     * (-1 is left, 1 right), which is about to be selected, or back where they were.
     */
    fun release(
        to: PageNeighbor?,
        side: Int,
        velocity: Float,
        motion: FetchMotion,
    ) {
        if (!slide.release()) return
        val slot = current?.slot ?: return
        if (to == null) {
            slide.moveTo(slot, motion, velocity)
            return
        }
        val next = Landing(to.tabId, slot + side)
        landing = next
        val move = slide.moveTo(next.slot, motion, velocity)
        scope.launch {
            move?.join()
            // The tab never came: it closed as the finger lifted.
            if (landing === next) {
                landing = null
                current?.let { slide.moveTo(it.slot, motion) }
            }
        }
    }

    /** Lets go of what a slide leaves behind, each time it ends, and of the face over the page it brought. */
    suspend fun followSlide(motion: FetchMotion) {
        snapshotFlow { current.takeIf { isHome } }.collectLatest { layer -> if (layer != null) land(layer, motion) }
    }

    private suspend fun land(
        layer: PageLayer,
        motion: FetchMotion,
    ) {
        layers = layers.filter { it.slot == layer.slot }
        faces = faces.filter { it.slot == layer.slot }
        val face = faceIn(layer.slot) ?: return
        withTimeoutOrNull(HOLD_MS) { snapshotFlow { layer.isReady }.first { it } }
        // One new tab page looks like the next: nothing to fade.
        if (motion.reducedMotion || face.tab.showsNewTabPage) {
            faces = faces - face
            return
        }
        face.isLeaving = true
        // In the stack's scope: the next swipe may come before it has faded, and must not stop it halfway.
        scope.launch {
            face.alpha.animateTo(0f, motion.quick())
            faces = faces - face
        }
    }

    /** Has [tab] show in [slot], by its face unless its page is there. */
    private fun face(
        tab: PageNeighbor,
        slot: Int,
        pictures: TabPictures,
    ) {
        val isThere = layers.any { it.slot == slot && it.content.tabId == tab.tabId }
        if (isThere || faceIn(slot)?.tab?.tabId == tab.tabId) return
        val face = PageFace(tab, slot)
        // Another tab may have stood there, before this one moved up.
        layers = layers.filter { it.slot != slot }
        faces = faces.filter { it.slot != slot } + face
        scope.launch { face.load(pictures) }
    }

    // In the stack's scope: a fade outlives the switch that started it when another one follows.
    private fun fade(
        layer: PageLayer,
        alpha: Float,
        motion: FetchMotion,
    ) {
        scope.launch {
            if (motion.reducedMotion) layer.alpha.snapTo(alpha) else layer.alpha.animateTo(alpha, motion.quick())
            prune()
        }
    }

    /** Lets go of the pages that are out of sight: faded out, or under one that covers them. */
    fun prune() {
        val staying =
            layers.filterIndexed { index, layer ->
                val covered =
                    layers.drop(index + 1).any { over ->
                        over.slot == layer.slot && over.isRevealed && !over.isArriving && over.restsAt(1f) &&
                            (over.side == null || over.side == layer.side) && over.pane.isAtRest
                    }
                val gone = layer.restsAt(0f) || (layer.isClosing && layer.pane.isAtRest)
                layer === current || layer === companion || (!covered && !gone)
            }
        if (staying.size != layers.size) layers = staying
    }

    private fun PageLayer.restsAt(value: Float) = alpha.value == value && alpha.targetValue == value

    private fun layer(
        content: PageContent,
        isRevealed: Boolean,
        slot: Int,
        order: Int = created++,
    ) = PageLayer(content, isRevealed, order, slot)

    /**
     * At most [count] of these. Pages already on their way out go first; then the lowest, and the
     * one above it turns solid in its place.
     */
    private fun List<PageLayer>.atMost(count: Int): List<PageLayer> {
        if (size <= count) return this
        val staying = Snapshot.withoutReadObservation { filter { it.alpha.targetValue > 0f } }
        if (staying.size <= count) return staying
        val kept = staying.takeLast(count)
        val first = kept.first()
        // In split view it covers only its own half: there is nothing below for it to stand in for.
        if (first.side != null) return kept
        val lowest = layer(first.content, isRevealed = true, first.slot, first.order)
        return listOf(lowest) + kept.drop(1)
    }

    private class Landing(
        val tabId: String,
        val slot: Int,
    )

    companion object {
        /** How long the page before stays up for one that is not ready. */
        const val HOLD_MS = 300L

        /** Each page on screen holds a full-size surface. */
        const val MAX_REVEALED = 2
    }
}

/**
 * Whether this page may stay on screen under [next]. Never a private page once the regular ones
 * show, or the other way around.
 */
private fun PageContent.mayStayUnder(next: PageContent): Boolean =
    tabId != null && next.tabId != null && isPrivate == next.isPrivate

/** Whether [next] is this page: a tab can also change its page's session for another's, which has a view of its own. */
private fun PageContent.isSamePageAs(next: PageContent): Boolean =
    tabId == next.tabId && (session === next.session || session == null || next.session == null)

/** One new tab page is as good as another of its mode. */
private fun PageContent.isSameNewTabPageAs(next: PageContent): Boolean =
    mayStayUnder(next) && showsNewTabPage && next.showsNewTabPage

/**
 * The [PageStack] for [content], the page of the stage's tab, with that of the [floating] tab ([PageStack.float]). See
 * [PageStack.show] for the others.
 */
@Composable
internal fun rememberPageStack(
    content: PageContent,
    cut: Boolean,
    arriving: Boolean = false,
    beside: SplitBeside? = null,
    still: Boolean = cut,
    side: SplitSlot? = null,
    floating: FloatingContent? = null,
    floatingInSight: Boolean = false,
    landsFrom: () -> PanePose? = { null },
): PageStack {
    val scope = rememberCoroutineScope()
    val stack = remember(scope) { PageStack(scope) }
    stack.float(floating, floatingInSight, content.isPrivate)
    stack.show(content, cut, arriving, beside, still, side, landsFrom)
    val motion = FetchTheme.motion
    LaunchedEffect(stack, stack.current, stack.companion, arriving) { stack.settle(motion) }
    LaunchedEffect(stack, motion) { stack.followSlide(motion) }
    return stack
}
