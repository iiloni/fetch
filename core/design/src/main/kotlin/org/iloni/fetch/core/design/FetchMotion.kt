package org.iloni.fetch.core.design

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Immutable
import kotlin.math.roundToInt

/** One spring: its damping ratio (1 is critically damped, below 1 overshoots) and stiffness. */
@Immutable
data class FetchSpring(
    val dampingRatio: Float,
    val stiffness: Float,
) {
    fun <T> spec(visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
        spring(dampingRatio, stiffness, visibilityThreshold)

    /** The same speed without overshoot, for reduced motion. */
    fun settled(): FetchSpring = copy(dampingRatio = maxOf(dampingRatio, Spring.DampingRatioNoBouncy))
}

/**
 * Motion tokens. Every animation in the app takes its spring from here so that the bar,
 * tab switcher and sheets move as one system (ADR 0002). Springs, not durations: they
 * retarget smoothly when a gesture interrupts them.
 *
 * With [reducedMotion] (the system's "Remove animations", or a future in-app setting) every
 * spring keeps its speed but loses its overshoot, so nothing bounces or swings past its
 * target; the hero transition also drops to the pane's critically damped spring. The eased
 * curves ([emphasized], [zoom]) never overshoot. Haptics are unaffected.
 */
@Immutable
data class FetchMotion(
    val reducedMotion: Boolean = false,
    /** Bar morphs: browsing, collapsed, editing and find-in-page. */
    private val barSpring: FetchSpring = FetchSpring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
    /** Sheets and menus, which carry more mass. */
    private val sheetSpring: FetchSpring = FetchSpring(dampingRatio = 0.9f, stiffness = Spring.StiffnessLow),
    /** Small state changes: pressed controls, toggles, progress. */
    private val quickSpring: FetchSpring =
        FetchSpring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
    /** The tab switcher opening from and closing into the pill: expressive, a little overshoot. */
    private val heroSpring: FetchSpring = FetchSpring(dampingRatio = 0.76f, stiffness = 320f),
    /**
     * Clipped containers and anything pinned to a screen edge. Critically damped: an
     * overshoot would pull the surface off its edge or reveal what its clip hides.
     */
    private val paneSpring: FetchSpring = FetchSpring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 300f),
) {
    val bar: FetchSpring get() = barSpring.forMotion()
    val sheet: FetchSpring get() = sheetSpring.forMotion()
    val quick: FetchSpring get() = quickSpring.forMotion()
    val hero: FetchSpring get() = if (reducedMotion) paneSpring else heroSpring
    val pane: FetchSpring get() = paneSpring

    fun <T> bar(): FiniteAnimationSpec<T> = bar.spec()

    fun <T> sheet(): FiniteAnimationSpec<T> = sheet.spec()

    fun <T> quick(): FiniteAnimationSpec<T> = quick.spec()

    fun <T> hero(): FiniteAnimationSpec<T> = hero.spec()

    fun <T> pane(): FiniteAnimationSpec<T> = pane.spec()

    /**
     * An eased curve for transitions a spring must not overshoot and that no gesture drives:
     * full-screen changes and surfaces folding to nothing. Prefer a spring everywhere else.
     */
    fun <T> emphasized(durationMillis: Int = EMPHASIZED_DURATION_MILLIS): FiniteAnimationSpec<T> =
        tween(durationMillis = durationMillis, easing = EmphasizedEasing)

    /**
     * The tab switcher zooming out of a tab and back into it: a full-screen change no gesture
     * drives, which must land on its target rather than overshoot it. It eases out of the start
     * and keeps moving until its last frames, so the switcher arrives rather than drifts in: a
     * critically damped spring, or [emphasized]'s long landing, crawls through its last few
     * percent and then reads as a snap. [distance] (of 0 to 1) takes that share of the time,
     * so turning back midway is no slower than the way there.
     */
    fun <T> zoom(distance: Float = 1f): FiniteAnimationSpec<T> =
        tween(
            durationMillis = (ZOOM_DURATION_MILLIS * distance.coerceIn(0f, 1f)).roundToInt(),
            easing = ZoomEasing,
        )

    private fun FetchSpring.forMotion() = if (reducedMotion) settled() else this

    companion object {
        /**
         * A brief, gentle acceleration, then a long soft landing with no overshoot
         * (Material's emphasized curve). Calmer off the mark than a plain ease-out.
         */
        val EmphasizedEasing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

        const val EMPHASIZED_DURATION_MILLIS = 450

        /** Out of the start and through to the end, nearly symmetric: [zoom]'s curve. */
        val ZoomEasing: Easing = CubicBezierEasing(0.4f, 0f, 0.4f, 1f)

        const val ZOOM_DURATION_MILLIS = 400
    }
}
