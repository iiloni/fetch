package org.iloni.fetch.ui.browser

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineSession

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
) {
    /** Followed while the tab is the active one, then left as it was. */
    var content by mutableStateOf(content)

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
 * A page that brings itself in, as a new tab's does, comes in on top at once, without the fade,
 * and the page before it stays up until it has arrived.
 */
@Stable
internal class PageStack(
    private val scope: CoroutineScope,
) {
    /** From the bottom up. A page that is not revealed yet is at the very bottom, out of sight. */
    var layers: List<PageLayer> by mutableStateOf(emptyList())
        private set

    /** The active tab's page. */
    var current: PageLayer? by mutableStateOf(null)
        private set

    private var created = 0

    /** The page the user sees: the active tab's, or until that is revealed the one before it. */
    val shown: PageLayer?
        get() = current?.takeIf { it.isRevealed } ?: layers.lastOrNull { it.isRevealed }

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
            return
        }
        if (before != null && !cut && before.content.isSameNewTabPageAs(content)) {
            // The very same page: it goes on as it is, on its way in too, now as the next tab's.
            layers = layers.filter { it === before || it.content.tabId != content.tabId }
            before.content = content
            return
        }
        val known = layers.firstOrNull { it.content.tabId == content.tabId }
        when {
            before == null || cut || !before.content.mayStayUnder(content) -> {
                val layer = layer(content, isRevealed = true)
                layers = listOf(layer)
                current = layer
            }

            known != null -> {
                known.content = content
                layers = layers.filter { it.isRevealed }
                current = known
            }

            arriving -> {
                val layer = layer(content, isRevealed = true)
                layers = layers.filter { it.isRevealed }.atMost(MAX_REVEALED) + layer
                current = layer
            }

            else -> {
                val layer = layer(content, isRevealed = false)
                layers = listOf(layer) + layers.filter { it.isRevealed }.atMost(MAX_REVEALED)
                current = layer
            }
        }
    }

    /** Brings the active tab's page in once it is ready. */
    suspend fun settle(motion: FetchMotion) {
        val layer = current ?: return
        if (!layer.isRevealed) {
            withTimeoutOrNull(HOLD_MS) { snapshotFlow { layer.isReady }.first { it } }
            layer.alpha.snapTo(0f)
            layer.isRevealed = true
            layers = layers - layer + layer
        }
        layers.drop(layers.indexOf(layer) + 1).forEach { fade(it, 0f, motion) }
        fade(layer, 1f, motion)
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
        val covering = layers.indexOfLast { it.isRevealed && !it.isArriving && it.restsAt(1f) }
        layers =
            layers.filterIndexed { index, layer ->
                layer === current || (index >= covering && !layer.restsAt(0f))
            }
    }

    private fun PageLayer.restsAt(value: Float) = alpha.value == value && alpha.targetValue == value

    private fun layer(
        content: PageContent,
        isRevealed: Boolean,
        order: Int = created++,
    ) = PageLayer(content, isRevealed, order)

    /**
     * At most [count] of these. Pages already on their way out go first; then the lowest, and the
     * one above it turns solid in its place.
     */
    private fun List<PageLayer>.atMost(count: Int): List<PageLayer> {
        if (size <= count) return this
        val staying = Snapshot.withoutReadObservation { filter { it.alpha.targetValue > 0f } }
        if (staying.size <= count) return staying
        val kept = staying.takeLast(count)
        val lowest = with(kept.first()) { layer(content, isRevealed = true, order) }
        return listOf(lowest) + kept.drop(1)
    }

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
    return stack
}
