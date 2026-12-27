package org.iloni.fetch.ui.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.ui.icons.FetchIcons

/** What letting go of a pull does. */
enum class PullRelease {
    /** Not pulled far enough: the indicator goes back. */
    Nothing,

    Refresh,

    /** Held long enough past the threshold: a reload that bypasses the cache. */
    HardRefresh,
}

/**
 * Pull-to-refresh as plain state: the engine reports how far the finger pulled the top of
 * the page (only when the page could not scroll up), and this decides what letting go does.
 * Past the threshold that is a refresh, and once held there for [HOLD_MILLIS] a hard refresh.
 * The pull meets more resistance the further it goes, so the indicator lags the finger. A page
 * still loading from the last refresh can be pulled again: a slow one is the likeliest to be.
 */
@Stable
class PullRefreshState(
    /** How far the indicator must travel, after resistance, to refresh on release. */
    val thresholdPx: Float,
) {
    /** The indicator's travel, after resistance. */
    var distance by mutableFloatStateOf(0f)
        private set

    var isPulling by mutableStateOf(false)
        private set

    /** What letting go now would do. */
    var release by mutableStateOf(PullRelease.Nothing)
        private set

    /** How much of the hold that makes this a hard refresh has passed, from 0 to 1. */
    var holdProgress by mutableFloatStateOf(0f)
        private set

    /** Released past the threshold; stays true until the page reports the reload finished. */
    var isRefreshing by mutableStateOf(false)
        private set

    /** How many refreshes were let go, to tell one from the next while the page still loads. */
    var refreshes by mutableIntStateOf(0)
        private set

    /** The gesture under way is not a pull any more, or never was one, however far it goes. */
    private var ignoresGesture = false

    val isArmed: Boolean get() = release != PullRelease.Nothing

    /** The finger is [pulledPx] below where the pull started. True when this pull just armed. */
    fun onPull(pulledPx: Float): Boolean {
        if (ignoresGesture) return false
        isPulling = true
        distance = resist(pulledPx)
        if (!isArmed && distance >= thresholdPx) {
            release = PullRelease.Refresh
            return true
        }
        // A little slack, so a finger resting at the threshold neither flickers nor loses its hold.
        if (isArmed && distance < thresholdPx * DISARM) disarm()
        return false
    }

    /** The pull has been armed for [millis]. True when that just made it a hard refresh. */
    fun onHeld(millis: Long): Boolean {
        if (release != PullRelease.Refresh) return false
        holdProgress = (millis / HOLD_MILLIS.toFloat()).coerceIn(0f, 1f)
        if (holdProgress < 1f) return false
        release = PullRelease.HardRefresh
        return true
    }

    /** The pull ended, by the finger lifting if [released]; returns what it should do. */
    fun onPullEnd(released: Boolean): PullRelease {
        val result = if (released && isPulling) release else PullRelease.Nothing
        ignoresGesture = false
        letGo()
        if (result != PullRelease.Nothing) {
            isRefreshing = true
            refreshes++
        }
        return result
    }

    /** The page cannot be pulled now: lets go of it, and ignores the finger until it lifts. */
    fun ignoreGesture() {
        ignoresGesture = true
        letGo()
    }

    fun onRefreshFinished() {
        isRefreshing = false
    }

    /** Another page is showing: the pull or refresh belonged to the last one. */
    fun reset() {
        ignoresGesture = false
        isRefreshing = false
        letGo()
    }

    private fun letGo() {
        isPulling = false
        distance = 0f
        disarm()
    }

    private fun disarm() {
        release = PullRelease.Nothing
        holdProgress = 0f
    }

    private fun resist(pulledPx: Float): Float {
        val max = thresholdPx * MAX_TRAVEL
        val pulled = pulledPx.coerceAtLeast(0f) * DRAG_RATE
        // Linear up to the threshold, then easing toward the maximum.
        return if (pulled <= thresholdPx) {
            pulled
        } else {
            val over = pulled - thresholdPx
            val room = max - thresholdPx
            thresholdPx + room * (over / (over + room))
        }
    }

    companion object {
        /**
         * How long an armed pull is held to become a hard refresh: longer than letting go of an
         * ordinary pull takes, short enough to wait out with a finger on the glass.
         */
        const val HOLD_MILLIS = 600L

        private const val DRAG_RATE = 0.5f
        private const val MAX_TRAVEL = 1.6f

        /** Pulled back under this share of the threshold, an armed pull is not one any more. */
        private const val DISARM = 0.92f
    }
}

/** A page's pull-to-refresh: takes the engine's pull, plays its haptics and asks for the reload. */
@Stable
internal class PullToRefresh(
    val state: PullRefreshState,
    private val isEnabled: () -> Boolean,
    private val haptics: () -> FetchHaptics,
    private val onRefresh: (bypassCache: Boolean) -> Unit,
) {
    /**
     * The finger is [distancePx] below where the pull started. True while that is a pull to refresh, which has the
     * finger to itself: the page would scroll as it goes back up.
     */
    fun onPull(distancePx: Float): Boolean {
        if (!isEnabled()) state.ignoreGesture()
        if (state.onPull(distancePx)) haptics().pillSnap()
        return state.isPulling
    }

    fun onPullEnd(released: Boolean) {
        when (state.onPullEnd(released && isEnabled())) {
            PullRelease.Nothing -> Unit
            PullRelease.Refresh -> onRefresh(false)
            PullRelease.HardRefresh -> onRefresh(true)
        }
    }
}

/**
 * Pull-to-refresh for [page], whichever object stands for the one showing: a pull or a refresh
 * never carries over to another. While not [enabled] nothing can be pulled, and a pull under way
 * is let go. [isLoading] says when the reload [onRefresh] asked for is over.
 */
@Composable
internal fun rememberPullToRefresh(
    page: Any?,
    enabled: Boolean,
    isLoading: Boolean,
    onRefresh: (bypassCache: Boolean) -> Unit,
): PullToRefresh {
    val density = LocalDensity.current
    val state = remember(density) { PullRefreshState(thresholdPx = with(density) { PULL_THRESHOLD.toPx() }) }
    val haptics by rememberUpdatedState(FetchTheme.haptics)
    val currentEnabled by rememberUpdatedState(enabled)
    val currentLoading by rememberUpdatedState(isLoading)
    val currentOnRefresh by rememberUpdatedState(onRefresh)

    LaunchedEffect(state, page) { state.reset() }
    LaunchedEffect(state, enabled) { if (!enabled && state.isPulling) state.ignoreGesture() }
    // A resting finger sends no events, so frames count the hold. They are also what the
    // indicator's ring fills by, whatever the system's animation scale.
    LaunchedEffect(state) {
        snapshotFlow { state.release }.collectLatest { release ->
            if (release != PullRelease.Refresh) return@collectLatest
            val armedAt = withFrameMillis { it }
            while (state.release == PullRelease.Refresh) {
                withFrameMillis { if (state.onHeld(it - armedAt)) haptics.holdArm() }
            }
        }
    }
    LaunchedEffect(state, state.isRefreshing, state.refreshes) {
        if (!state.isRefreshing) return@LaunchedEffect
        // A reload that never starts (nothing to reload) must not leave the spinner up.
        withTimeoutOrNull(RELOAD_START_TIMEOUT_MS) { snapshotFlow { currentLoading }.first { it } }
        snapshotFlow { currentLoading }.first { !it }
        state.onRefreshFinished()
    }
    return remember(state) {
        PullToRefresh(
            state = state,
            isEnabled = { currentEnabled },
            haptics = { haptics },
            onRefresh = { currentOnRefresh(it) },
        )
    }
}

/**
 * The refresh indicator: a small glass disc that follows the pull down from the top edge. Armed,
 * its arrow takes the accent and a ring fills around it for as long as the hold takes; then the
 * ring closes into an accent bead and the disc opens into a pill of accent-washed glass that says
 * "Hard refresh". With reduced motion there is no ring, and the pill replaces the disc at once.
 */
@Composable
fun PullRefreshIndicator(
    state: PullRefreshState,
    modifier: Modifier = Modifier,
) {
    val motion = FetchTheme.motion
    val colors = FetchTheme.colors
    val restingTravel = state.thresholdPx * REFRESHING_TRAVEL
    val target =
        when {
            state.isRefreshing -> maxOf(restingTravel, state.distance)
            state.isPulling -> state.distance
            else -> 0f
        }
    // Follow the finger exactly; spring everywhere else.
    val travel by animateFloatAsState(
        target,
        if (state.isPulling) snap() else motion.bar(),
        label = "pullTravel",
    )
    if (travel <= 0.5f && !state.isRefreshing && !state.isPulling) return
    val visibility = (travel / restingTravel).coerceIn(0f, 1f)
    val isHard = state.release == PullRelease.HardRefresh
    val hardness by animateFloatAsState(
        if (isHard) 1f else 0f,
        if (motion.reducedMotion) snap() else motion.quick(),
        label = "pullHardness",
    )
    val tint =
        when (state.release) {
            PullRelease.Nothing -> colors.content
            PullRelease.Refresh -> colors.accent
            PullRelease.HardRefresh -> colors.onAccent
        }
    Row(
        modifier =
            modifier
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                .graphicsLayer { translationY = travel - size.height }
                .alpha(visibility)
                .heightIn(min = INDICATOR_SIZE)
                .fetchGlass(FetchTheme.glass, CircleShape)
                // The label is in the content color, which the wash leaves legible over any page; the
                // accent is the bead's, where the arrows have it all to themselves.
                .drawBehind { drawRect(colors.accentSubtle, alpha = hardness) }
                .border(1.dp, colors.accent.copy(alpha = RIM_ALPHA * hardness), CircleShape)
                .testTag(PULL_INDICATOR_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(INDICATOR_SIZE)
                    .drawBehind { drawCircle(colors.accent, BEAD_SIZE.toPx() / 2, alpha = hardness) }
                    .then(
                        if (state.release == PullRelease.Refresh && !motion.reducedMotion) {
                            Modifier.holdRing(state, colors.accent)
                        } else {
                            Modifier
                        },
                    ),
            contentAlignment = Alignment.Center,
        ) {
            // Pulled again meanwhile, it shows what letting go does once that is something.
            if (state.isRefreshing && !state.isArmed) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = colors.accent,
                    strokeWidth = 2.dp,
                )
            } else {
                Icon(
                    imageVector = if (isHard) FetchIcons.HardRefresh else FetchIcons.Refresh,
                    // The label says it.
                    contentDescription = if (isHard) null else stringResource(R.string.pull_refresh),
                    tint = tint,
                    // By the indicator's own travel, so the arrow unwinds as it goes back up.
                    modifier = Modifier.size(20.dp).rotate((travel / state.thresholdPx).coerceIn(0f, 1f) * 270f),
                )
            }
        }
        AnimatedVisibility(
            visible = isHard,
            enter =
                if (motion.reducedMotion) {
                    EnterTransition.None
                } else {
                    expandHorizontally(motion.quick(IntSize.VisibilityThreshold), expandFrom = Alignment.Start) +
                        fadeIn(motion.quick())
                },
            exit =
                if (motion.reducedMotion) {
                    ExitTransition.None
                } else {
                    shrinkHorizontally(motion.quick(IntSize.VisibilityThreshold), shrinkTowards = Alignment.Start) +
                        fadeOut(motion.quick())
                },
        ) {
            Text(
                text = stringResource(R.string.pull_hard_refresh),
                color = colors.content,
                style = FetchTheme.typography.label,
                softWrap = false,
                maxLines = 1,
                modifier = Modifier.padding(start = FetchTheme.spacing.xs, end = FetchTheme.spacing.lg),
            )
        }
    }
}

/** The hold so far, closing clockwise from the top just inside the disc's edge. */
private fun Modifier.holdRing(
    state: PullRefreshState,
    color: Color,
): Modifier =
    drawBehind {
        val stroke = RING_STROKE.toPx()
        val inset = RING_INSET.toPx() + stroke / 2
        drawArc(
            color = color,
            startAngle = -90f,
            sweepAngle = state.holdProgress * 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2, size.height - inset * 2),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }

private val PULL_THRESHOLD = 72.dp
private val INDICATOR_SIZE = 40.dp
private val BEAD_SIZE = 32.dp
private val RING_STROKE = 2.5.dp
private val RING_INSET = 2.dp
private const val RIM_ALPHA = 0.35f
private const val REFRESHING_TRAVEL = 0.75f
private const val RELOAD_START_TIMEOUT_MS = 2_000L

const val PULL_INDICATOR_TAG = "pull_indicator"
