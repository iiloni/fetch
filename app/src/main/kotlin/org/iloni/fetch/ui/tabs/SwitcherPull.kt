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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.ui.browser.PageCoverLooks
import org.iloni.fetch.ui.split.FLOAT_DEPTH
import org.iloni.fetch.ui.split.FLOAT_SLACK
import org.iloni.fetch.ui.split.floatApproach
import kotlin.math.abs
import kotlin.math.exp

/**
 * A finger taking the page into the tab switcher, up from the bar ([lift]; spec: Gestures). How far it goes says how
 * much of the way the switcher has come in ([fraction]), less the further it goes, so the page keeps shrinking under
 * it without ever running out of way. The point of the page the finger took stays under it, up and sideways
 * ([offsetOf]), and [TabSwitcherTransition] draws the rest around that.
 *
 * Letting go past [COMMIT], or with a quick flick, opens the switcher. Its owner feeds it the
 * bar's swipe, and [TabSwitcherHost] takes over from wherever it is once it is let go.
 *
 * On a phone held upright the upper half of the screen is a [target] of its own, which the finger, not the page,
 * reaches: let go there, the page [lands][Phase.Landing] in that half, for another tab to be chosen beside it. Only a
 * finger slower than a flick is taken for that, so a flick is the switcher however far it goes. A large screen has its targets at
 * the [sides] instead, from about as far up: a pane at either, and in the middle of each edge a window.
 */
@Stable
class SwitcherPull internal constructor(
    /** Follows the display's, which a fold can change in the middle of a drag. */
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

        /** Let go over its [target], for the page to go there. */
        Landing,
    }

    internal var phase by mutableStateOf(Phase.Idle)
        private set

    /** Letting go now opens the switcher. */
    var isArmed by mutableStateOf(false)
        private set

    /** What letting go now has the page land in, rather than on its card. */
    internal var target by mutableStateOf<DropTarget?>(null)
        private set

    /** The last target, for what is on its way out, or for the page that landed there. */
    internal var lastTarget by mutableStateOf(DropTarget.Split)
        private set

    /** The height of the screen whose upper half is a target, in the switcher's pixels; 0 where there is none. */
    internal var splitHeight by mutableFloatStateOf(0f)

    /** The width of the screen that has another target further up, in the middle, for the page to float at; 0 without. */
    internal var floatWidth by mutableFloatStateOf(0f)

    /** The targets of a large screen or a phone on its side, which are at the sides; null where there are none. */
    internal var sides by mutableStateOf<SideTargets?>(null)

    /**
     * How little the cards sink for the target: toward the room they will have, 0, or not at all, 1, for one at a side or
     * with none of them to be chosen.
     */
    internal val cardsStay: Float
        get() =
            if (sides != null) {
                1f
            } else if (floatsOverLast) {
                floatAim.value
            } else {
                0f
            }

    /** Whether a page let go of there has the tab shown last come up behind it, with none to be chosen. */
    internal var floatsOverLast by mutableStateOf(false)

    /** When the finger last moved over a target, too fast to be taken for it; null while it is not. */
    internal var passedAt by mutableStateOf<Long?>(null)
        private set

    /** How much of the held page's way to the size it has over a target it has gone. */
    internal val aim = Animatable(0f, FetchMotion.FRACTION_THRESHOLD)

    /** Which of the two it is, from the upper half, 0, to where it floats, 1. */
    internal val floatAim = Animatable(0f, FetchMotion.FRACTION_THRESHOLD)

    /** The switcher is laid out and goes where the finger does. Until then nothing of it shows. */
    internal var isLeading by mutableStateOf(false)
        private set

    /** Called off for something that leaves nothing to go back over, such as a fold. */
    internal var isDropped = false
        private set

    /** Whether the live page can be drawn a second time, which a `SurfaceView`'s cannot. */
    internal var canRecord = false

    /** The live pages as they were last drawn, by their tabs. */
    private val pages = HashMap<String?, GraphicsLayer>()

    /** The pages on screen are to be recorded for [page]. */
    internal var recordsPage by mutableStateOf(false)
        private set

    /** What fills the status bar above the page, which gives way as the page leaves the top. */
    internal var statusBarColor by mutableStateOf<Color?>(null)

    /** How far up the finger has come, and sideways. */
    private var way by mutableFloatStateOf(0f)
    private var across by mutableFloatStateOf(0f)

    /** Where it took the page, in the switcher's pixels. */
    private var grab = Offset.Zero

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

    /** The gesture under way has the page no more, however far it goes. */
    private var ignoresGesture = false

    private val reach get() = with(density) { REACH.toPx() }
    private val commit get() = with(density) { COMMIT.toPx() }
    private val flick get() = with(density) { FLICK.toPx() }
    private val flickFrom get() = with(density) { FLICK_FROM.toPx() }
    private val sidewaysFrom get() = with(density) { SIDEWAYS_FROM.toPx() }

    /** Where the finger took the page, in the switcher's pixels. */
    internal val grabbedAt: Offset get() = grab

    /** Where the page has the finger: a little behind it until it has caught up. */
    internal val finger: Offset get() = grab + Offset(across, -way) * catchUp.value

    /** How near the finger is to the target, from 0 where nothing shows of it yet to 1 once it is over it. */
    internal val nearness: Float
        get() {
            if (phase != Phase.Held) return 0f
            sides?.let {
                return ((SIDE_NEAR - fingerAt().y / it.area.height) / (SIDE_NEAR - SIDE_AT)).coerceIn(0f, 1f)
            }
            if (splitHeight <= 0f) return 0f
            return ((SPLIT_NEAR - fingerShare()) / (SPLIT_NEAR - SPLIT_AT)).coerceIn(0f, 1f)
        }

    /** How far down the screen the finger is, as a share of its height. */
    private fun fingerShare(): Float = fingerAt().y / splitHeight

    private fun fingerAt(): Offset = Offset(grab.x + across, grab.y - way)

    /** How wide the page is in hand over a target. */
    internal val aimedWidth: Float get() =
        with(density) {
            (
                if (sides !=
                    null
                ) {
                    AIMED_WIDTH_LARGE
                } else {
                    AIMED_WIDTH
                }
            ).toPx()
        }

    val isHeld: Boolean get() = phase == Phase.Held

    /** Neither held nor on its way anywhere. */
    val isIdle: Boolean get() = phase == Phase.Idle

    /** How far in the switcher is, from 0 toward 1, or null while the finger does not move it. */
    internal val fraction: Float? get() = if (isLeading) fractionAt(way * catchUp.value) else null

    /** What the switcher goes back on once the finger has let go. */
    private var goingBack by mutableStateOf<Animatable<Float, AnimationVector1D>?>(null)

    /** How far the page is on its way into the switcher, under the finger or going back after it. */
    val pageAway: Float get() = fraction ?: goingBack?.value ?: 0f

    /**
     * How the pages that are still covered look, by tab. Their heroes take that up where they leave the page or come to
     * it, with a finger or without.
     */
    internal val covers = PageCoverLooks()

    /** [tabId]'s live page as it was last drawn, for the hero to show. */
    internal fun page(tabId: String?): GraphicsLayer? = pages[tabId]?.takeUnless { it.isReleased || showsStills }

    internal fun recorded(
        tabId: String?,
        page: GraphicsLayer,
    ) {
        pages[tabId] = page
    }

    /** What the pages held over a target at a side looked like: a recording changes with the page in it as that is laid out anew. */
    private val stills = HashMap<String?, ImageBitmap>()

    /** Copies what the live pages show, for their heroes once they [freeze] over a target at a side. */
    internal suspend fun takeStills() {
        for ((tabId, page) in pages.toMap()) {
            if (!page.isReleased && page.size.width > 0) stills[tabId] = page.toImageBitmap()
        }
    }

    /** What to show of [tabId]'s page that is laid out anew at a side by now. Without one it is the tab's picture. */
    internal fun still(tabId: String?): ImageBitmap? = stills[tabId].takeIf { showsStills }

    /** State, for the heroes to change over on the very frame that the page is laid out anew. */
    private var showsStills by mutableStateOf(false)

    /** The page goes to another place, laid out for that, and its hero goes on with what it showed until now. */
    internal fun freeze() {
        recordsPage = false
        showsStills = lastTarget.side != null
    }

    /** No hero shows a live page any more. */
    internal fun stopRecording() {
        recordsPage = false
        pages.clear()
        stills.clear()
        showsStills = false
    }

    private fun fractionAt(way: Float): Float = 1f - exp(-way.coerceAtLeast(0f) / reach)

    /**
     * A finger that went down on the bar at [from], in the switcher's pixels, by [downMillis] has come [by] since, up
     * being negative. Below where it began the page is back in place. True as letting go starts to open the switcher.
     */
    internal fun lift(
        by: Offset,
        from: Offset,
        timeMillis: Long,
        downMillis: Long,
    ): Boolean {
        val at = Offset(by.x, (-by.y).coerceAtLeast(0f))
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
            isDropped = false
            recordsPage = canRecord
            showsStills = false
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
        // A little slack, so a finger resting there does not flicker.
        val armed = way >= if (isArmed) commit * DISARM else commit
        return (armed && !isArmed).also {
            isArmed = armed
            reachForTarget()
        }
    }

    /** Takes the finger for the target it is over, unless it only [passes][passedAt], or lets go of that again. */
    private fun reachForTarget() {
        val over = targetUnderFinger()
        val passes = over != null && target == null && speed() >= flick
        passedAt = lastMove.takeIf { passes }
        aimAt(over.takeUnless { passes })
    }

    private fun targetUnderFinger(): DropTarget? {
        sides?.let { return sideUnderFinger(it) }
        if (splitHeight <= 0f) return null
        val share = fingerShare()
        val hasFloat = target == DropTarget.Float
        val aside = if (floatWidth > 0f) abs(fingerAt().x / floatWidth - HALF) else 1f
        val floats =
            share < (if (hasFloat) FLOAT_LEFT_AT else FLOAT_AT) &&
                aside < (if (hasFloat) FLOAT_LEFT_ASIDE else FLOAT_ASIDE)
        return when {
            floats -> DropTarget.Float
            share < (if (target != null) SPLIT_LEFT_AT else SPLIT_AT) -> DropTarget.Split
            else -> null
        }
    }

    private fun sideUnderFinger(sides: SideTargets): DropTarget? {
        val at = fingerAt()
        val now = target
        val area = sides.area
        if (area.width <= 0f || at.y >= area.height * (if (now != null) SIDE_LEFT_AT else SIDE_AT)) return null
        if (sides.floats) {
            val (depth, slack) = with(density) { FLOAT_DEPTH.toPx() to FLOAT_SLACK.toPx() }
            floatApproach(at, area, now?.takeIf { it.floats }?.side, depth, slack)
                ?.let { side -> return DropTarget.of(TabPickPlace.Behind, side).takeIf { isMeant(side, sides) } }
        }
        if (!sides.splits) return null
        val fromMiddle = at.x / area.width - HALF
        val side = if (fromMiddle < 0f) ScreenSide.Left else ScreenSide.Right
        val split = DropTarget.of(TabPickPlace.Pane, side)
        val isThere = abs(fromMiddle) >= if (now == split) SIDE_LEFT_ASIDE else SIDE_ASIDE
        return split.takeIf { isThere && isMeant(side, sides) }
    }

    /** Whether the finger has gone toward [side], where that takes it, rather than straight up from a bar that is over it. */
    private fun isMeant(
        side: ScreenSide,
        sides: SideTargets,
    ): Boolean {
        if (!sides.needsWayAcross) return true
        val toward = if (side == ScreenSide.Left) -across else across
        return toward >= with(density) { (if (target?.side == side) WAY_ACROSS_LEFT else WAY_ACROSS).toPx() }
    }

    private fun aimAt(target: DropTarget?) {
        this.target = target
        if (target != null) lastTarget = target
    }

    /** The finger has stopped over a target that it was too fast for. */
    internal fun rest() {
        if (phase != Phase.Held || passedAt == null) return
        passedAt = null
        aimAt(targetUnderFinger())
    }

    /**
     * The finger lifted if [released], at [timeMillis], or the swipe was cancelled. True if the switcher opens; over
     * its [target] the page is [Phase.Landing] instead.
     */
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
                    else -> speed >= flick && way >= flickFrom
                }
        val lands = opens && target != null && speed < flick
        phase =
            when {
                lands -> Phase.Landing
                opens -> Phase.Opening
                else -> Phase.Returning
            }
        aimAtNothing()
        return opens && !lands
    }

    private fun aimAtNothing() {
        target = null
        passedAt = null
    }

    /**
     * How fast the finger goes on its way, in pixels a second. A few moves in a row say too little of it, and
     * a quick swipe may be nearly over by the first: until then it is how far the finger has come since it went down.
     * A thumb may well have rested on the bar before it flicks up, which is no part of the flick.
     */
    private fun speed(): Float {
        val moved = lastMove - firstMove
        if (moved >= TRACKED_MILLIS) return velocity.calculateVelocity().y
        val sinceDown = way * MILLIS_PER_SECOND / (lastMove - downAt).coerceAtLeast(1L)
        if (moved < MOVE_MILLIS) return sinceDown
        val sinceMoved = (way - firstWay) * MILLIS_PER_SECOND / moved
        return if (sinceMoved < 0f) sinceMoved else maxOf(sinceMoved, sinceDown)
    }

    /** Lets go of the page, for good until the finger lifts; [atOnce] when it has nothing left to go back over. */
    internal fun callOff(atOnce: Boolean = false) {
        ignoresGesture = true
        if (phase != Phase.Held) return
        velocity.resetTracking()
        isDropped = atOnce
        aimAtNothing()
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
        aimAtNothing()
        way = 0f
        across = 0f
    }

    /** Over at once, wherever it is, with a switcher that goes without a way back to the page. */
    internal fun drop() {
        callOff(atOnce = true)
        finish()
        stopRecording()
    }

    /** How fast [fraction] goes as the finger lets go, in a second. */
    internal fun fractionVelocity(): Float =
        ((fractionAt(ahead().y) - fractionAt(way)) / VELOCITY_STEP).takeIf { isLeading } ?: 0f

    /** How fast the finger goes as it lets go, in pixels a second on the screen. */
    internal fun fingerVelocity(): Offset = velocity.calculateVelocity().let { Offset(it.x, -it.y) }

    /** Where the finger would be a moment on, across and on its way. */
    private fun ahead(): Offset {
        val now = velocity.calculateVelocity()
        return Offset(across + now.x * VELOCITY_STEP, way + now.y * VELOCITY_STEP)
    }

    /** How far [held] is to be drawn from its way, for the point the finger took to stay under it. */
    internal fun offsetOf(held: HeldPage): Offset = offsetOf(held, Offset(across, way) * catchUp.value)

    /** How fast that goes as the finger lets go, in pixels a second. */
    internal fun offsetVelocity(held: HeldPage): Offset =
        (offsetOf(held, ahead()) - offsetOf(held, Offset(across, way))) / VELOCITY_STEP

    private fun offsetOf(
        held: HeldPage,
        finger: Offset,
    ): Offset {
        val natural = held.wayAt(fractionAt(finger.y))
        val own = offsetUnder(finger, held.place, natural)
        val leader = held.leader ?: return own
        val lead = leader.wayAt(fractionAt(finger.y)).translate(offsetOf(leader, finger))
        val beside = natural.translate(own).beside(lead, held.place, leader.place)
        // Above the page in hand there is only so much of the screen: from there on it slides in under that page.
        val isAbove = held.place.bottom <= leader.place.top
        val top = if (isAbove) maxOf(beside.top, held.place.top) else beside.top
        return Offset(beside.left, top) - natural.topLeft
    }

    /** What brings [natural], where a page from [page] would be, under the [finger] as it took it. */
    private fun offsetUnder(
        finger: Offset,
        page: Rect,
        natural: Rect,
    ): Offset {
        val scale = if (page.width > 0f) natural.width / page.width else 1f
        // The page loses its end to the card's shape on the way. A finger that has it by that end stays there.
        val scaleY = if (page.height > 0f) natural.height / page.height else scale
        val held = grab - page.topLeft
        // Sideways only once the page has left its place, where it goes back to.
        val sideways = finger.x * ramp(finger.y, sidewaysFrom)
        val up = finger.y.coerceAtLeast(0f)
        return Offset(
            page.left + held.x + sideways - (natural.left + held.x * scale),
            page.top + held.y - up - (natural.top + held.y * scaleY),
        )
    }

    internal companion object {
        /** The way up that takes the switcher 63% in, and as much of what is left again after that. */
        val REACH = 330.dp

        /**
         * Letting go past this opens the switcher. Soon, as nothing else begins on the bar that it could be taken for,
         * but late enough for the page to have visibly left when it does: a quarter in.
         */
        val COMMIT = 96.dp

        /** Taken back to this share of it, letting go does nothing again. */
        private const val DISARM = 0.92f

        /**
         * A flick, in a second, and how far the finger must have come for one: as for any other swipe up on the bar
         * (`PillSwipePolicy`).
         */
        val FLICK = 900.dp
        val FLICK_FROM = 16.dp

        /**
         * The finger is over the upper half above this share of the screen's height, and no longer below the next: a
         * little slack, so that a finger resting on the line does not flicker. The half begins to show from the last.
         */
        private const val SPLIT_AT = 0.5f
        private const val SPLIT_LEFT_AT = 0.54f
        private const val SPLIT_NEAR = 0.62f

        /**
         * And over the middle of the top above this share, and no further from the middle than the other, of the screen's
         * width; no longer beyond the next of each. Within a thumb's reach, as the page hangs above the finger.
         */
        private const val FLOAT_AT = 0.32f
        private const val FLOAT_LEFT_AT = 0.36f
        private const val FLOAT_ASIDE = 0.28f
        private const val FLOAT_LEFT_ASIDE = 0.34f
        private const val HALF = 0.5f

        /**
         * On a large screen the finger is over a side above this share of the height, and this far from the middle, as a
         * share of the width: where a tab dragged out of the strip is, too. The targets begin to show from the last.
         */
        private const val SIDE_AT = 0.58f
        private const val SIDE_LEFT_AT = 0.62f
        private const val SIDE_NEAR = 0.7f
        private const val SIDE_ASIDE = 0.2f
        private const val SIDE_LEFT_ASIDE = 0.17f

        /** How far toward a side the finger has gone where that counts, more than a thumb strays on its way up, and to stay there. */
        private val WAY_ACROSS = 64.dp
        private val WAY_ACROSS_LEFT = 48.dp

        /** How wide the page is in hand over a target: small enough to see where it would go. */
        val AIMED_WIDTH = 132.dp
        val AIMED_WIDTH_LARGE = 220.dp

        /** On its way back at this share of a flick's speed, the page goes back from wherever it is. */
        private const val TURN_BACK = 0.3f
        private val SIDEWAYS_FROM = 48.dp
        const val RESTED_MILLIS = 50L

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
 * Keeps a recording of [tabId]'s page inside for its hero to show, while a [pull] has it. The hero stands where a
 * web page does, so a page that runs on under the system's bars is recorded without its [beyond].
 */
@Composable
internal fun Modifier.recordedFor(
    pull: SwitcherPull,
    tabId: String?,
    beyond: PageInsets = PageInsets(),
): Modifier {
    val layer = rememberGraphicsLayer()
    val within = rememberGraphicsLayer()
    return drawWithContent {
        if (pull.recordsPage) {
            layer.record { this@drawWithContent.drawContent() }
            if (beyond == PageInsets()) {
                pull.recorded(tabId, layer)
            } else {
                val width = layer.size.width - beyond.left - beyond.right
                val height = layer.size.height - beyond.top
                within.record(size = IntSize(width.coerceAtLeast(0), height.coerceAtLeast(0))) {
                    translate(-beyond.left.toFloat(), -beyond.top.toFloat()) { drawLayer(layer) }
                }
                pull.recorded(tabId, within)
            }
            drawLayer(layer)
        } else {
            drawContent()
        }
    }
}
