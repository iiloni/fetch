package org.iloni.fetch.ui.browser

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.SiteBarStyle
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.ui.bar.BarMode
import kotlin.math.roundToInt

/**
 * Tells the engine how much of the bottom of the page the bar takes, so `position: fixed`
 * content at the bottom stays above it: the full bar at most, with the Back / Forward pill
 * above it while that shows ([navigation]), less while collapsed. With both on the bar there is no
 * such pill ([navigationFloats]), and the page need never leave room for it. A page that is not
 * [under the bar][isUnderBar] has nothing to stay above. As the bar shrinks, hides and comes back, what
 * is at the page's foot goes along with it ([FootFollower]).
 *
 * The keyboard of the page takes the bar away too ([behindKeyboard]), but the page's foot stays as it is until the page makes
 * room for the keyboard ([overKeyboard]), and is back in its place as soon as the page is as tall as before. It would otherwise drop
 * behind the keyboard and come up again, each way ([EngineSession.setToolbarBehindKeyboard]).
 */
@Composable
internal fun ToolbarGeometry(
    session: EngineSession,
    isUnderBar: Boolean,
    barHeight: Dp,
    navigationFloats: Boolean,
    mode: BarMode,
    strategy: CollapseStrategy,
    hidden: Boolean,
    behindKeyboard: Boolean,
    overKeyboard: Boolean,
    navigation: Boolean,
    siteBar: SiteBar? = null,
) {
    val density = LocalDensity.current
    val spacing = FetchTheme.spacing
    val motion = FetchTheme.motion
    val navigationBars = WindowInsets.navigationBars
    val covered by rememberUpdatedState { navigationBar: Int ->
        fun bar(withPill: Boolean) = density.barOverPage(spacing, navigationBar = 0, barHeight, withPill)
        val isKeyboardOverBar = behindKeyboard && overKeyboard
        CoveredFoot(
            most = if (isUnderBar) navigationBar + bar(navigationFloats) else 0,
            // The page then ends above the keyboard, and the system's navigation bar is under it.
            system = if (!isUnderBar || (overKeyboard && !isKeyboardOverBar)) 0 else navigationBar,
            bar =
                when {
                    !isUnderBar || hidden -> 0
                    siteBar?.isAtBottom(mode) == true -> 0
                    siteBar != null && mode != BarMode.Collapsed -> bar(withPill = false)
                    mode != BarMode.Collapsed -> bar(navigation)
                    strategy == CollapseStrategy.Hide -> 0
                    else -> with(density) { (spacing.touchTarget + spacing.pillMargin * 2).roundToPx() }
                },
            isBehindKeyboard = isKeyboardOverBar,
            layout = listOf(isUnderBar, hidden, overKeyboard),
        )
    }
    val spec by rememberUpdatedState(
        if (strategy == CollapseStrategy.Hide) motion.pane<Float>() else motion.bar<Float>(),
    )
    LaunchedEffect(session, navigationBars, density) {
        val follower = FootFollower(session::setVisibleToolbarHeight)
        // Android tells of its bars after the first composition: read there, a page would first hear of a bar without them.
        snapshotFlow { covered(navigationBars.getBottom(density)) }.collectLatest { foot ->
            session.setDynamicToolbarMaxHeight(foot.most)
            session.setToolbarBehindKeyboard(foot.isBehindKeyboard)
            follower.follow(foot) { spec }
        }
    }
}

/** PROTOTYPE (FET-242): a bar [height] tall that the page fixes to its foot, and how it and Fetch's own stand there. */
internal data class SiteBar(
    val style: SiteBarStyle,
    val height: Dp,
) {
    fun isAtBottom(mode: BarMode): Boolean =
        style == SiteBarStyle.Under || (style == SiteBarStyle.Swap && mode == BarMode.Collapsed)

    /** How much higher Fetch's bar is for it. */
    fun barLift(
        mode: BarMode,
        strategy: CollapseStrategy,
    ): Dp {
        val isGone = mode == BarMode.Collapsed && strategy == CollapseStrategy.Hide
        return if (isAtBottom(mode) && mode != BarMode.Editing && !isGone) height else 0.dp
    }

    /** How much higher what floats over the full bar is. */
    fun pillsLift(mode: BarMode): Dp = if (isAtBottom(mode) || mode != BarMode.Browsing) 0.dp else height
}

/** The bar of [session]'s page that is [width] pixels wide, or null without a clear one or with everything as today. */
@Composable
internal fun rememberSiteBar(
    session: EngineSession?,
    style: SiteBarStyle,
    width: Float,
): SiteBar? {
    val share by (session?.footBar ?: NoBar).collectAsStateWithLifecycle()
    if (style == SiteBarStyle.AsToday || share <= 0f || width <= 0f) return null
    return SiteBar(style, with(LocalDensity.current) { (share * width).toDp() }.coerceAtMost(SITE_BAR_MAX))
}

private val NoBar = MutableStateFlow(0f)
private val SITE_BAR_MAX = 120.dp

/** What covers a page's foot, in pixels: the [system]'s navigation bar and Fetch's [bar] over it, of at [most] so much together. */
internal data class CoveredFoot(
    val most: Int,
    val system: Int,
    val bar: Int,
    /** All of that is behind the keyboard of the page, which ends above it. */
    val isBehindKeyboard: Boolean,
    /** What the page is laid out by besides. With another one it is in its place at once. */
    val layout: Any,
)

/**
 * Takes what is at a page's foot along with the bar, on the bar's own spring.
 *
 * The engine draws it where it is told [LEAD_FRAMES] later (ADR 0001), so it is told where the bar will be by then. Without that the two
 * come apart by as much as the bar moves in that time.
 */
internal class FootFollower(
    private val tell: (Int) -> Unit,
) {
    private var shown: CoveredFoot? = null
    private var bar = 0f
    private var velocity = 0f

    suspend fun follow(
        foot: CoveredFoot,
        spec: () -> FiniteAnimationSpec<Float>,
    ) {
        val last = shown
        shown = foot
        val scale = currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f
        if (last == null || last.layout != foot.layout || last.most != foot.most || scale == 0f) {
            bar = foot.bar.toFloat()
            velocity = 0f
            tell(foot.system + foot.bar)
            return
        }
        val way = TargetBasedAnimation(spec(), Float.VectorConverter, bar, foot.bar.toFloat(), velocity)
        var start = 0L
        var before = 0L
        do {
            val isThere =
                withFrameNanos { now ->
                    if (start == 0L) start = now
                    val frame = if (before == 0L) FRAME_NANOS else (now - before).coerceAtMost(FRAME_NANOS)
                    before = now

                    fun at(nanos: Long) = way.getValueFromNanos((nanos / scale).toLong())
                    val played = now - start
                    bar = at(played)
                    velocity = way.getVelocityVectorFromNanos((played / scale).toLong()).value
                    val ahead = at(played + LEAD_FRAMES * frame)
                    tell(foot.system + ahead.roundToInt().coerceAtLeast(0))
                    way.isFinishedFromNanos((played / scale).toLong())
                }
        } while (!isThere)
        bar = foot.bar.toFloat()
        velocity = 0f
        tell(foot.system + foot.bar)
    }

    private companion object {
        /** As measured on an emulator, by the page's pixels in each frame. */
        const val LEAD_FRAMES = 2

        /** At 60 Hz. A frame that took longer says nothing about the next ones. */
        const val FRAME_NANOS = 16_666_667L
    }
}
