package org.iloni.fetch.ui.tabs

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.engine.PagePull
import kotlin.math.exp

/**
 * A finger taking the page into the tab switcher: down from the page's top, or up from the bar ([lift]; spec:
 * Gestures). How far it goes says how much of the way the switcher has come in ([fraction]), less the further it
 * goes, so the page keeps shrinking under it without ever running out of way. The point of the page the finger took
 * stays under it, that way and sideways ([offsetOf]), and [TabSwitcherTransition] draws the rest around that.
 *
 * Letting go past [COMMIT] ([LIFT_COMMIT] for a lift), or with a quick flick, opens the switcher. A flick right after the page was
 * scrolled does not: it is the last of the swipes that brought the page to its top. Its owner feeds it the
 * engine's pull or the bar's swipe, and [TabSwitcherHost] takes over from wherever it is once it is let go.
 */
@Stable
class SwitcherPull internal constructor(
    /** Follows the display's, which a fold can change in the middle of a pull. */
    internal var density: Density,
) {
    internal enum class Phase {
        Idle,

        /** Under the finger. */
        Held,

        /** Let go, for the switcher to open. */
        Opening,

        /** Let go or called off, for the page to go back. */
        Returning,
    }

    internal var phase by mutableStateOf(Phase.Idle)
        private set

    /** Letting go now opens the switcher. */
    var isArmed by mutableStateOf(false)
        private set

    /** The switcher is laid out and goes where the finger does. Until then nothing of it shows. */
    internal var isLeading by mutableStateOf(false)
        private set

    /** Called off for something that leaves nothing to go back over, such as a fold. */
    internal var isDropped = false
        private set

    /** Whether the live page can be drawn a second time, which a `SurfaceView`'s cannot. */
    internal var canRecord = false

    /** The live page as it was last drawn, for the hero to show. */
    internal var page: GraphicsLayer? = null
        get() = field?.takeUnless { it.isReleased }

    /** The page is to be recorded into [page]. */
    internal var recordsPage by mutableStateOf(false)

    /** What fills the status bar above the page, which gives way as the page leaves the top. */
    internal var statusBarColor by mutableStateOf<Color?>(null)

    /** How far the finger has come the way it takes the page, and sideways. */
    private var way by mutableFloatStateOf(0f)
    private var across by mutableFloatStateOf(0f)

    /** Where it took the page: in the page's own pixels, or in the switcher's for a lift. */
    private var grab = Offset.Zero

    /** The finger goes up from the bar, rather than down from the page's top. */
    private var lifts = false

    /**
     * How much of the finger's way the page has taken up. The finger is a little ahead by the time the
     * switcher is laid out, and the page catches up with it rather than jumping there.
     */
    private val catchUp = Animatable(0f)

    private val velocity = VelocityTracker()
    private var firstMove = 0L
    private var firstWay = 0f
    private var lastMove = 0L
    private var downAt = 0L

    /** The page had been resting at its top. */
    private var wasResting = false

    /** The gesture under way is no pull any more, or never was one, however far it goes. */
    private var ignoresGesture = false

    private val reach get() = with(density) { REACH.toPx() }
    private val commit get() = with(density) { (if (lifts) LIFT_COMMIT else COMMIT).toPx() }
    private val flick get() = with(density) { FLICK.toPx() }
    private val flickFrom get() = with(density) { (if (lifts) LIFT_FLICK_FROM else FLICK_FROM).toPx() }
    private val sidewaysFrom get() = with(density) { SIDEWAYS_FROM.toPx() }

    val isHeld: Boolean get() = phase == Phase.Held

    /** Neither held nor on its way anywhere. */
    val isIdle: Boolean get() = phase == Phase.Idle

    /** How far in the switcher is, from 0 toward 1, or null while the pull does not move it. */
    internal val fraction: Float? get() = if (isLeading) fractionAt(way * catchUp.value) else null

    /** What the switcher goes back on once the finger has let go. */
    private var goingBack by mutableStateOf<Animatable<Float, AnimationVector1D>?>(null)

    /** How far the page is on its way into the switcher, under the finger or going back after it. */
    val pageAway: Float get() = fraction ?: goingBack?.value ?: 0f

    private fun fractionAt(way: Float): Float = 1f - exp(-way.coerceAtLeast(0f) / reach)

    /**
     * The finger is at [pull]. [resting] says whether the page had come to rest before it went down,
     * which only the first of a gesture is asked. True as letting go starts to open the switcher.
     */
    internal fun onPull(
        pull: PagePull,
        resting: Boolean = true,
    ): Boolean =
        onMove(
            Offset(pull.across, pull.down),
            from = Offset(pull.grabX, pull.grabY),
            pull.timeMillis,
            pull.downMillis,
            resting,
            lifts = false,
        )

    /**
     * A finger that went down on the bar at [from], in the switcher's pixels, by [downMillis] has come [by] since, up
     * being negative. Below where it began the page is back in place. True as letting go starts to open the switcher.
     */
    internal fun lift(
        by: Offset,
        from: Offset,
        timeMillis: Long,
        downMillis: Long,
    ): Boolean =
        onMove(
            Offset(by.x, (-by.y).coerceAtLeast(0f)),
            from,
            timeMillis,
            downMillis,
            resting = true,
            lifts = true,
        )

    /** The finger is at [at]: how far across, and how far on its way. */
    private fun onMove(
        at: Offset,
        from: Offset,
        timeMillis: Long,
        downMillis: Long,
        resting: Boolean,
        lifts: Boolean,
    ): Boolean {
        if (downMillis != downAt) {
            // Another finger's gesture: whatever became of the last one, it is over.
            ignoresGesture = false
            if (phase == Phase.Held) callOff()
            downAt = downMillis
        }
        if (ignoresGesture) return false
        if (phase == Phase.Idle) {
            velocity.resetTracking()
            grab = from
            this.lifts = lifts
            wasResting = resting
            isDropped = false
            recordsPage = canRecord
            firstMove = timeMillis
            firstWay = at.y
            phase = Phase.Held
        }
        if (phase != Phase.Held) return false
        // One that lifts is said to be where it was. That is no move, and must not slow it down.
        if (timeMillis == firstMove || at.y != way || at.x != across) {
            velocity.addPosition(timeMillis, at)
            lastMove = timeMillis
        }
        way = at.y
        across = at.x
        val armed =
            when {
                // A little slack, so a finger resting there does not flicker.
                way < if (isArmed) commit * DISARM else commit -> false

                // Slowed down, it is meant for the page's pull after all.
                else -> isArmed || wasResting || speed() < flick * SLOWED
            }
        return (armed && !isArmed).also { isArmed = armed }
    }

    /** The finger lifted if [released], at [timeMillis], or the pull was cancelled. True if the switcher opens. */
    internal fun onPullEnd(
        released: Boolean,
        timeMillis: Long,
    ): Boolean {
        ignoresGesture = false
        if (phase != Phase.Held) return false
        val rested = timeMillis - lastMove > RESTED_MILLIS
        if (rested) velocity.resetTracking()
        val speed = if (rested) 0f else speed()
        val opens =
            released &&
                when {
                    speed <= -flick * TURN_BACK -> false
                    isArmed -> true
                    else -> speed >= flick && wasResting && way >= flickFrom
                }
        phase = if (opens) Phase.Opening else Phase.Returning
        return opens
    }

    /**
     * How fast the finger goes on its way, in pixels a second. A few moves in a row say too little of it, and
     * a quick swipe may be nearly over by the first: until then it is how far the finger has come since it went down.
     * A thumb may well have rested on the bar before it flicks up, which is no part of a lift.
     */
    private fun speed(): Float {
        val moved = lastMove - firstMove
        if (moved >= TRACKED_MILLIS) return velocity.calculateVelocity().y
        val sinceDown = way * MILLIS_PER_SECOND / (lastMove - downAt).coerceAtLeast(1L)
        if (!lifts || moved < MOVE_MILLIS) return sinceDown
        val sinceMoved = (way - firstWay) * MILLIS_PER_SECOND / moved
        return if (sinceMoved < 0f) sinceMoved else maxOf(sinceMoved, sinceDown)
    }

    /** Lets go of the page, for good until the finger lifts; [atOnce] when it has nothing left to go back over. */
    internal fun callOff(atOnce: Boolean = false) {
        ignoresGesture = true
        if (phase != Phase.Held) return
        velocity.resetTracking()
        isDropped = atOnce
        phase = Phase.Returning
    }

    /** The switcher is laid out: from here on it follows the finger, catching up on [motion]. */
    internal suspend fun lead(motion: FetchMotion) {
        if (phase != Phase.Held) return
        catchUp.snapTo(0f)
        isLeading = true
        catchUp.animateTo(1f, motion.quick())
    }

    /** The page goes back on [progress], until the next [finish]. */
    internal fun goesOnWith(progress: Animatable<Float, AnimationVector1D>) {
        goingBack = progress
    }

    /** The switcher has taken over from it. */
    internal fun finish() {
        goingBack = null
        phase = Phase.Idle
        isLeading = false
        isArmed = false
        way = 0f
        across = 0f
    }

    /** Over at once, wherever it is, with a switcher that goes without a way back to the page. */
    internal fun drop() {
        callOff(atOnce = true)
        finish()
        recordsPage = false
    }

    /** How fast [fraction] goes as the finger lets go, in a second. */
    internal fun fractionVelocity(): Float =
        ((fractionAt(ahead().y) - fractionAt(way)) / VELOCITY_STEP).takeIf { isLeading } ?: 0f

    /** Where the finger would be a moment on, across and on its way. */
    private fun ahead(): Offset {
        val now = velocity.calculateVelocity()
        return Offset(across + now.x * VELOCITY_STEP, way + now.y * VELOCITY_STEP)
    }

    /**
     * How far the page is to be drawn from where [pageAt] has it for a fraction, for the point the finger
     * took to stay under it. [page] is where it stands at 0.
     */
    internal fun offsetOf(
        page: Rect,
        pageAt: (fraction: Float) -> Rect,
    ): Offset = offsetOf(page, pageAt, Offset(across, way) * catchUp.value)

    /** How fast that goes as the finger lets go, in pixels a second. */
    internal fun offsetVelocity(
        page: Rect,
        pageAt: (fraction: Float) -> Rect,
    ): Offset = (offsetOf(page, pageAt, ahead()) - offsetOf(page, pageAt, Offset(across, way))) / VELOCITY_STEP

    private fun offsetOf(
        page: Rect,
        pageAt: (fraction: Float) -> Rect,
        finger: Offset,
    ): Offset {
        val natural = pageAt(fractionAt(finger.y))
        val scale = if (page.width > 0f) natural.width / page.width else 1f
        // The page loses its end to the card's shape on the way. A finger that has it by that end stays there.
        val scaleY = if (lifts && page.height > 0f) natural.height / page.height else scale
        val held = if (lifts) grab - page.topLeft else grab
        // Sideways only once the page has left its place, where it goes back to.
        val sideways = finger.x * ramp(finger.y, sidewaysFrom)
        val vertical = finger.y.coerceAtLeast(0f) * if (lifts) -1f else 1f
        return Offset(
            page.left + held.x + sideways - (natural.left + held.x * scale),
            page.top + held.y + vertical - (natural.top + held.y * scaleY),
        )
    }

    internal companion object {
        /** The way down that takes the switcher 63% in, and as much of what is left again after that. */
        val REACH = 330.dp

        /** Letting go below this opens the switcher: a third in, about as far as a pull that refreshes. */
        val COMMIT = 132.dp

        /**
         * The same for a lift. Sooner, as nothing else begins on the bar that it could be taken for, but late
         * enough for the page to have visibly left when it does: a quarter in.
         */
        val LIFT_COMMIT = 96.dp

        /** Taken back to this share of it, letting go does nothing again. */
        private const val DISARM = 0.92f

        /** A flick, in a second, and how far the finger must have come for one. */
        val FLICK = 900.dp
        val FLICK_FROM = 40.dp

        /** As for any other swipe up on the bar (`PillSwipePolicy`), whose flick this is. */
        val LIFT_FLICK_FROM = 16.dp

        /** On its way back at this share of a flick's speed, the page goes back from wherever it is. */
        private const val TURN_BACK = 0.3f
        private val SIDEWAYS_FROM = 48.dp
        private const val RESTED_MILLIS = 50L

        /** At this share of a flick's speed, a finger pulling a page that has only just come to its top means to. */
        private const val SLOWED = 0.4f
        private const val TRACKED_MILLIS = 40L

        /** Moves any closer together than this say nothing of a speed. */
        private const val MOVE_MILLIS = 6L
        private const val MILLIS_PER_SECOND = 1_000f
        private const val VELOCITY_STEP = 0.001f
    }
}

@Composable
internal fun rememberSwitcherPull(): SwitcherPull {
    val density = LocalDensity.current
    return remember { SwitcherPull(density) }.also { it.density = density }
}

/**
 * Keeps a recording of the page inside for the hero of a [pull] to show, while there is one. The hero stands where a
 * web page does, so a page that runs on under the system's bars is recorded without its [beyond].
 */
@Composable
internal fun Modifier.recordedFor(
    pull: SwitcherPull,
    beyond: PageInsets = PageInsets(),
): Modifier {
    val layer = rememberGraphicsLayer()
    val within = rememberGraphicsLayer()
    return drawWithContent {
        if (pull.recordsPage) {
            layer.record { this@drawWithContent.drawContent() }
            if (beyond == PageInsets()) {
                pull.page = layer
            } else {
                val width = layer.size.width - beyond.left - beyond.right
                val height = layer.size.height - beyond.top
                within.record(size = IntSize(width.coerceAtLeast(0), height.coerceAtLeast(0))) {
                    translate(-beyond.left.toFloat(), -beyond.top.toFloat()) { drawLayer(layer) }
                }
                pull.page = within
            }
            drawLayer(layer)
        } else {
            drawContent()
        }
    }
}
