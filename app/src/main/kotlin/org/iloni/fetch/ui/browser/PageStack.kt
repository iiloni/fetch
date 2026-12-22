package org.iloni.fetch.ui.browser

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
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
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.ui.tabs.TabPictures
import kotlin.math.abs
import kotlin.math.floor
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
 * Drawn as a blur instead, the same strip only says how far the swipe is ([over], [presenceOf]).
 *
 * A page that brings itself in, as a new tab's does, comes in on top at once, without the fade,
 * and the page before it stays up until it has arrived.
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

    /** What swipes show of tabs whose pages have nothing to show yet, at most one to a slot. */
    var faces: List<PageFace> by mutableStateOf(emptyList())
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
     * The slot whose page is drawn over the other one in view, when pages blur into one another:
     * the live one a swipe leaves, so the face coming in lies solid under it. Null with one in view.
     */
    val over: Int? by derivedStateOf {
        val first = floor(slide.position).toInt()
        if (slide.position == first.toFloat() || !holds(first) || !holds(first + 1)) return@derivedStateOf null
        shown?.takeIf { !isFaced(it) && it.slot in first..first + 1 }?.slot ?: first
    }

    /**
     * How much of the page in [slot] a blur shows: all of it in place, none a page away. With no
     * page to blur into, past the last tab, it stays whole.
     */
    fun presenceOf(slot: Int): Float {
        val away = slot - slide.position
        val hasOther = if (away < 0f) holds(slot + 1) else holds(slot - 1)
        return if (away == 0f || (abs(away) < 1f && !hasOther)) 1f else (1f - abs(away)).coerceAtLeast(0f)
    }

    private fun holds(slot: Int) = faceIn(slot) != null || layers.any { it.slot == slot && it.isRevealed }

    fun isFaced(layer: PageLayer): Boolean = faceIn(layer.slot) != null

    private fun faceIn(slot: Int) = faces.firstOrNull { it.slot == slot }

    /**
     * Makes [content] the active tab's page, on the way into composition, so the page before it
     * never leaves the screen in between. A [cut] shows it at once: something else covers the
     * change, or the page before it cannot be kept. While [arriving], the page brings itself in.
     */
    fun show(
        content: PageContent,
        cut: Boolean,
        arriving: Boolean = false,
    ) {
        place(content, cut, arriving)
        current?.isArriving = arriving
    }

    private fun place(
        content: PageContent,
        cut: Boolean,
        arriving: Boolean,
    ) {
        val before = current
        if (before != null && before.content.tabId == content.tabId) {
            before.content = content
            // Whatever covers the change covers the end of a slide too.
            if (cut && slide.position != before.slot.toFloat()) slide.snapTo(before.slot)
            return
        }
        val swiped = landing?.takeIf { it.tabId == content.tabId }
        landing = null
        if (before != null && !cut && swiped == null && before.content.isSameNewTabPageAs(content)) {
            // The very same page: it goes on as it is, on its way in too, now as the next tab's.
            layers = layers.filter { it === before || it.content.tabId != content.tabId }
            before.content = content
            return
        }
        val slot = before?.slot ?: 0
        val known = layers.firstOrNull { it.content.tabId == content.tabId }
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
                current = layer
            }

            known != null -> {
                known.content = content
                layers = layers.filter { it.isRevealed }
                current = known
            }

            arriving -> {
                val layer = layer(content, isRevealed = true, slot)
                layers = layers.filter { it.isRevealed }.atMost(MAX_REVEALED) + layer
                current = layer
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
        slide.moveTo(layer.slot, motion)
        if (!layer.isRevealed) {
            withTimeoutOrNull(HOLD_MS) { snapshotFlow { layer.isReady }.first { it } }
            layer.alpha.snapTo(0f)
            layer.isRevealed = true
            layers = layers - layer + layer
        }
        layers.drop(layers.indexOf(layer) + 1).filter { it.slot == layer.slot }.forEach { fade(it, 0f, motion) }
        fade(layer, 1f, motion)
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
        val face = faces.firstOrNull() ?: return
        withTimeoutOrNull(HOLD_MS) { snapshotFlow { layer.isReady }.first { it } }
        // One new tab page looks like the next: nothing to fade.
        if (!motion.reducedMotion && !face.tab.showsNewTabPage) face.alpha.animateTo(0f, motion.quick())
        faces = faces - face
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
    private fun prune() {
        layers =
            layers.filterIndexed { index, layer ->
                val covering =
                    layers.indexOfLast {
                        it.slot == layer.slot && it.isRevealed && !it.isArriving && it.restsAt(1f)
                    }
                layer === current || (index >= covering && !layer.restsAt(0f))
            }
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
        val lowest = with(kept.first()) { layer(content, isRevealed = true, slot, order) }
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

/** One new tab page is as good as another of its mode. */
private fun PageContent.isSameNewTabPageAs(next: PageContent): Boolean =
    mayStayUnder(next) && showsNewTabPage && next.showsNewTabPage

/** The [PageStack] for [content], the active tab's page. See [PageStack.show] for [cut] and [arriving]. */
@Composable
internal fun rememberPageStack(
    content: PageContent,
    cut: Boolean,
    arriving: Boolean = false,
): PageStack {
    val scope = rememberCoroutineScope()
    val stack = remember(scope) { PageStack(scope) }
    stack.show(content, cut, arriving)
    val motion = FetchTheme.motion
    LaunchedEffect(stack, stack.current, arriving) { stack.settle(motion) }
    LaunchedEffect(stack, motion) { stack.followSlide(motion) }
    return stack
}
