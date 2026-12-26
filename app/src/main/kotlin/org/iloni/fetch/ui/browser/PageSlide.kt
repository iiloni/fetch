package org.iloni.fetch.ui.browser

import androidx.compose.animation.core.animate
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.bar.PillSwipe
import org.iloni.fetch.ui.bar.PillSwipeFollower
import org.iloni.fetch.ui.bar.PillSwipePolicy
import org.iloni.fetch.ui.tabs.TabPictures
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Where the page area stands on a strip of pages, side by side with a gap between them, as a swipe
 * on the pill moves it. Every page keeps its slot (the one to the right of slot 0 is slot 1) and
 * only [position] moves, so a swipe that commits, springs back or is caught again on the way
 * changes where the strip is heading and never makes it jump.
 */
@Stable
internal class PageSlide(
    private val scope: CoroutineScope,
) {
    /** The slot in place, or a point between two of them. Read it while drawing: it follows the finger. */
    var position by mutableFloatStateOf(0f)
        private set

    private var width by mutableFloatStateOf(0f)
    private var gap by mutableFloatStateOf(0f)

    /** Where the strip was when the finger took it; null while no finger holds it. */
    private var heldAt by mutableStateOf<Float?>(null)

    /** The strip was put in place under the finger, which has nothing to hold until it lifts. */
    private var ignoresDrag = false
    private var moving: Job? = null
    private var target = 0

    val isDragged: Boolean get() = heldAt != null

    /** The page area is [width] pixels wide, and its pages slide [gap] pixels apart. */
    fun measure(
        width: Float,
        gap: Float,
    ) {
        this.width = width
        this.gap = gap
    }

    /** How far to the right of its place the page in [slot] is drawn, in pixels. */
    fun offsetOf(slot: Int): Float = (slot - position) * (width + gap)

    /**
     * How far the pages are lifted into cards: 0 in place, 1 from [LIFTED_AT] of a page away from
     * it. It starts and ends gently, so neither the finger's first move nor the last of the way shows a step.
     */
    val lift: Float
        get() {
            val part = (abs(position - position.roundToInt()) / LIFTED_AT).coerceAtMost(1f)
            return part * part * (3f - 2f * part)
        }

    fun inView(slot: Int): Boolean = if (width > 0f) abs(offsetOf(slot)) < width else position == slot.toFloat()

    /** The finger is [offset] pixels from where it took the strip, which goes no further than a page from [slot]. */
    fun drag(
        offset: Float,
        slot: Int,
    ) {
        if (ignoresDrag || width <= 0f) return
        val held =
            heldAt ?: position.also {
                heldAt = it
                moving?.cancel()
            }
        position = (held - offset / (width + gap)).coerceIn(slot - 1f, slot + 1f)
    }

    /** The finger let go. False if it was not holding the strip. */
    fun release(): Boolean {
        val held = isDragged
        heldAt = null
        ignoresDrag = false
        return held
    }

    /**
     * Brings [slot] into place, on from the finger's [velocity] in pixels per second. On its way
     * there already, or held by the finger, the strip is left as it is.
     */
    fun moveTo(
        slot: Int,
        motion: FetchMotion,
        velocity: Float = 0f,
    ): Job? {
        if (isDragged || (moving?.isActive == true && target == slot)) return moving
        moving?.cancel()
        target = slot
        val distance = slot - position
        if (distance == 0f) return null
        // Any faster, and even a critically damped spring swings past the page.
        val fastest = sqrt(motion.pane.stiffness) * abs(distance)
        val started = if (width > 0f) (-velocity / (width + gap)).coerceIn(-fastest, fastest) else 0f
        return scope
            .launch {
                animate(position, slot.toFloat(), started, motion.pane(FetchMotion.FRACTION_THRESHOLD)) { value, _ ->
                    position = value
                }
            }.also { moving = it }
    }

    /** Puts [slot] in place at once. */
    fun snapTo(slot: Int) {
        moving?.cancel()
        ignoresDrag = ignoresDrag || isDragged
        heldAt = null
        target = slot
        position = slot.toFloat()
    }

    private companion object {
        const val LIFTED_AT = 0.2f
    }
}

/**
 * The page in [slot], or what goes with it, where [slide] has it. On its way it is a card: drawn
 * back a little, with round corners, so what shows between two pages is space around them. The
 * element must be as large as the page area, to shrink about the same point as the rest of its page.
 */
internal fun Modifier.slidingPage(
    slide: PageSlide,
    slot: Int,
    fade: () -> Float = { 1f },
): Modifier =
    graphicsLayer {
        alpha = fade()
        translationX = slide.offsetOf(slot)
        val lift = slide.lift
        if (lift > 0f) {
            val scale = 1f - CARD_INSET * lift
            scaleX = scale
            scaleY = scale
            shape = RoundedCornerShape(CARD_CORNER * lift)
            clip = true
        }
    }

/** How much smaller a page is as a card: its top edge stays above the status bar's icons. */
internal const val CARD_INSET = 0.03f
internal val CARD_CORNER = 28.dp

/**
 * Slides the pages of [stack] with the pill's sideways swipes. To or from a split view the pages stay put until the
 * swipe commits, and only the [addresses] turn in the pill.
 */
@Stable
internal class PageSwipes(
    private val stack: PageStack,
    private val pictures: TabPictures,
    val addresses: AddressTurn,
) : PillSwipeFollower {
    var enabled = false

    /** Whether two pages are on screen, side by side. */
    var inSplit = false
    var motion = FetchMotion()

    /** The tabs on either side, as they lie on the screen. */
    var left: PageNeighbor? = null
    var right: PageNeighbor? = null
    var nextIsRight = true

    override fun onDrag(offsetX: Float) {
        if (!enabled) return
        val turns = turnsTo(if (offsetX > 0f) left else right)
        if (!inSplit) stack.drag(if (turns) 0f else offsetX, left, right, pictures)
        addresses.follow(if (turns) offsetX else 0f)
    }

    private fun turnsTo(neighbor: PageNeighbor?) = inSplit || neighbor?.opensSplit == true

    override fun onRelease(
        swipe: PillSwipe,
        velocityX: Float,
    ) {
        val toRight =
            when (swipe) {
                PillSwipe.Next -> nextIsRight
                PillSwipe.Previous -> !nextIsRight
                else -> null
            }
        val to = toRight?.let { if (it) right else left }
        val side = toRight?.let { if (it) 1 else -1 } ?: 0
        val turns = turnsTo(to)
        addresses.release(side = if (turns) side else 0, motion)
        stack.release(to = to.takeUnless { turns }, side, velocityX, motion)
    }
}

/**
 * [PageSwipes] between the active tab and its neighbors. Not [enabled], or with reduced motion,
 * the pages stay where they are, and a swipe changes them as any other tab switch does. So they do [inSplit].
 */
@Composable
internal fun rememberPageSwipes(
    stack: PageStack,
    pictures: TabPictures,
    previous: PageNeighbor?,
    next: PageNeighbor?,
    enabled: Boolean,
    inSplit: Boolean = false,
): PageSwipes {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val swipes =
        remember(stack, pictures, scope, density) {
            // Halfway where the swipe commits, so it can be seen to go on from there.
            val room = PillSwipePolicy.of(density).sideDistance * 2
            PageSwipes(stack, pictures, AddressTurn(scope, room))
        }
    val motion = FetchTheme.motion
    val nextIsRight = LocalLayoutDirection.current == LayoutDirection.Ltr
    SideEffect {
        swipes.enabled = enabled && !motion.reducedMotion
        swipes.inSplit = inSplit
        swipes.motion = motion
        swipes.nextIsRight = nextIsRight
        swipes.left = if (nextIsRight) previous else next
        swipes.right = if (nextIsRight) next else previous
    }
    return swipes
}
