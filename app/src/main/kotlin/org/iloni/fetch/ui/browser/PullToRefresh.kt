package org.iloni.fetch.ui.browser

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.ui.icons.FetchIcons

/**
 * Pull-to-refresh as plain state: the engine reports how far the finger pulled the top of
 * the page (only when the page could not scroll up), and this decides when that is a refresh.
 * The pull meets more resistance the further it goes, so the indicator lags the finger.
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

    /** Released past the threshold; stays true until the page reports the reload finished. */
    var isRefreshing by mutableStateOf(false)
        private set

    val progress: Float get() = (distance / thresholdPx).coerceIn(0f, 1f)

    val isArmed: Boolean get() = distance >= thresholdPx

    /** The finger is [pulledPx] below where the pull started. True when this pull just armed. */
    fun onPull(pulledPx: Float): Boolean {
        if (isRefreshing) return false
        val wasArmed = isArmed
        isPulling = true
        distance = resist(pulledPx)
        return isArmed && !wasArmed
    }

    /** The pull ended; true when it should refresh. */
    fun onPullEnd(released: Boolean): Boolean {
        if (!isPulling) return false
        val refresh = released && isArmed
        isPulling = false
        distance = 0f
        if (refresh) isRefreshing = true
        return refresh
    }

    fun onRefreshFinished() {
        isRefreshing = false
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

    private companion object {
        const val DRAG_RATE = 0.5f
        const val MAX_TRAVEL = 1.6f
    }
}

/** The refresh indicator: a small glass disc that follows the pull down from the top edge. */
@Composable
fun PullRefreshIndicator(
    state: PullRefreshState,
    modifier: Modifier = Modifier,
) {
    val motion = FetchTheme.motion
    val restingTravel = state.thresholdPx * REFRESHING_TRAVEL
    val target =
        when {
            state.isRefreshing -> restingTravel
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
    Box(
        modifier =
            modifier
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                .graphicsLayer { translationY = travel - INDICATOR_SIZE.toPx() }
                .alpha(visibility)
                .size(INDICATOR_SIZE)
                .fetchGlass(FetchTheme.glass, CircleShape)
                .testTag(PULL_INDICATOR_TAG),
        contentAlignment = Alignment.Center,
    ) {
        if (state.isRefreshing) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = FetchTheme.colors.accent,
                strokeWidth = 2.dp,
            )
        } else {
            Icon(
                imageVector = FetchIcons.Refresh,
                contentDescription = stringResource(R.string.pull_refresh),
                tint = if (state.isArmed) FetchTheme.colors.accent else FetchTheme.colors.content,
                modifier = Modifier.size(20.dp).rotate(state.progress * 270f),
            )
        }
    }
}

private val INDICATOR_SIZE = 40.dp
private const val REFRESHING_TRAVEL = 0.75f

const val PULL_INDICATOR_TAG = "pull_indicator"
