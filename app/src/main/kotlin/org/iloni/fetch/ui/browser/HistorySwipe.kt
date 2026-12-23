package org.iloni.fetch.ui.browser

import androidx.compose.animation.core.animate
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.ui.BackPreview
import org.iloni.fetch.ui.bar.PillSwipe
import org.iloni.fetch.ui.bar.PillSwipeFollower
import org.iloni.fetch.ui.bar.PillSwipePolicy
import org.iloni.fetch.ui.icons.FetchIcons
import kotlin.math.abs
import kotlin.math.sign

/**
 * The pill's sideways swipes while they go back and forward in the tab. There is no picture of the page to
 * come, so none slides in: the page open leans away with the finger, as it does for Android's Back gesture
 * ([page]), and an arrow comes in from the edge it leaves ([HistorySwipeCue]). Where there is nowhere to
 * go the page only gives a little, and there is no arrow.
 */
@Stable
internal class HistorySwipes(
    private val scope: CoroutineScope,
    private val page: BackPreview,
    /** How far the finger goes to commit, in pixels. */
    private val threshold: Float,
) : PillSwipeFollower {
    var motion = FetchMotion()

    /** Whether there is a page to be had from the screen's left edge, and from its right one. */
    var leadsLeft = false
    var leadsRight = false

    /** How far the arrow is in: 1 where letting go commits, and no further. */
    var pull by mutableFloatStateOf(0f)
        private set

    /** The edge the arrow comes from: the left one, or the right one. */
    var comesFromLeft by mutableStateOf(true)
        private set

    private var leaving: Job? = null

    override fun onDrag(offsetX: Float) {
        page.follow(progress = abs(offsetX) / (threshold * PAGE_REACH), direction = sign(offsetX))
        leaving?.cancel()
        val leads = if (offsetX > 0f) leadsLeft else leadsRight
        if (leads) comesFromLeft = offsetX > 0f
        pull = if (leads) (abs(offsetX) / threshold).coerceAtMost(1f) else 0f
    }

    override fun onRelease(
        swipe: PillSwipe,
        velocityX: Float,
    ) {
        page.settle()
        leaving?.cancel()
        if (pull == 0f) return
        leaving =
            scope.launch {
                animate(pull, 0f, animationSpec = motion.quick(FetchMotion.FRACTION_THRESHOLD)) { value, _ ->
                    pull = value.coerceIn(0f, 1f)
                }
            }
    }

    private companion object {
        /** The page has leaned as far as it does a while after the swipe commits, so it still answers there. */
        const val PAGE_REACH = 2f
    }
}

/** [HistorySwipes] that [canGoBack] and [canGoForward], leaning the page through [page]. */
@Composable
internal fun rememberHistorySwipes(
    page: BackPreview,
    canGoBack: Boolean,
    canGoForward: Boolean,
): HistorySwipes {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val motion = FetchTheme.motion
    val backIsLeft = LocalLayoutDirection.current == LayoutDirection.Ltr
    val swipes = remember(scope, page, density) { HistorySwipes(scope, page, PillSwipePolicy.of(density).sideDistance) }
    SideEffect {
        swipes.motion = motion
        swipes.leadsLeft = if (backIsLeft) canGoBack else canGoForward
        swipes.leadsRight = if (backIsLeft) canGoForward else canGoBack
    }
    return swipes
}

/**
 * The arrow of a swipe through the history, on a glass disc from the edge the page leaves, pointing the way
 * it goes. It takes the accent where letting go commits. With reduced motion it fades in in place. Lay it
 * over the whole screen; assistive technology goes back and forward by the bar's own actions.
 */
@Composable
internal fun HistorySwipeCue(
    swipes: HistorySwipes,
    modifier: Modifier = Modifier,
) {
    val isShown by remember(swipes) { derivedStateOf { swipes.pull > 0f } }
    if (!isShown) return
    val isArmed by remember(swipes) { derivedStateOf { swipes.pull >= 1f } }
    val colors = FetchTheme.colors
    val still = FetchTheme.motion.reducedMotion
    val left = swipes.comesFromLeft
    Box(
        modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        contentAlignment = if (left) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight,
    ) {
        Box(
            Modifier
                .padding(horizontal = FetchTheme.spacing.gutter)
                .graphicsLayer {
                    alpha = swipes.pull
                    if (still) return@graphicsLayer
                    val away = (1f - swipes.pull) * CUE_TRAVEL.toPx()
                    translationX = if (left) -away else away
                }.size(CUE_SIZE)
                .fetchGlass(FetchTheme.glass, CircleShape)
                .testTag(HISTORY_CUE_TAG),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (left) FetchIcons.ArrowBack else FetchIcons.ArrowForward,
                contentDescription = null,
                tint = if (isArmed) colors.accent else colors.content,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

private val CUE_SIZE = 48.dp
private val CUE_TRAVEL = 40.dp

const val HISTORY_CUE_TAG = "history_cue"
