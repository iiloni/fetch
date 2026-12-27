package org.iloni.fetch.core.design

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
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
 * target. The eased curves ([emphasized], [zoom]) never overshoot. Haptics are unaffected.
 */
@Immutable
data class FetchMotion(
    val reducedMotion: Boolean = false,
    /** Bar morphs: browsing, collapsed, editing and find-in-page. */
    private val barSpring: FetchSpring = FetchSpring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
    /** Sheets, which carry more mass. */
    private val sheetSpring: FetchSpring = FetchSpring(dampingRatio = 0.9f, stiffness = Spring.StiffnessLow),
    /** Small state changes: pressed controls, toggles, progress. */
    private val quickSpring: FetchSpring =
        FetchSpring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
    /**
     * Clipped containers and anything pinned to a screen edge. Critically damped: an
     * overshoot would pull the surface off its edge or reveal what its clip hides.
     */
    private val paneSpring: FetchSpring = FetchSpring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 300f),
    /**
     * Menus and popovers growing out of the control that opened them ([FetchPopover]): there in
     * about a sixth of a second, with one light bounce as they land. They leave on [quick].
     */
    private val menuSpring: FetchSpring = FetchSpring(dampingRatio = 0.65f, stiffness = 700f),
) {
    val bar: FetchSpring get() = barSpring.forMotion()
    val sheet: FetchSpring get() = sheetSpring.forMotion()
    val quick: FetchSpring get() = quickSpring.forMotion()
    val pane: FetchSpring get() = paneSpring
    val menu: FetchSpring get() = menuSpring.forMotion()

    /**
     * The bar's spring as a spec. Like the others, it settles once within [visibilityThreshold]
     * of its target, in the animated value's unit (Compose's default when null); a fraction that
     * moves something across the screen passes [FRACTION_THRESHOLD].
     */
    fun <T> bar(visibilityThreshold: T? = null): FiniteAnimationSpec<T> = bar.spec(visibilityThreshold)

    fun <T> sheet(visibilityThreshold: T? = null): FiniteAnimationSpec<T> = sheet.spec(visibilityThreshold)

    fun <T> quick(visibilityThreshold: T? = null): FiniteAnimationSpec<T> = quick.spec(visibilityThreshold)

    fun <T> pane(visibilityThreshold: T? = null): FiniteAnimationSpec<T> = pane.spec(visibilityThreshold)

    fun <T> menu(visibilityThreshold: T? = null): FiniteAnimationSpec<T> = menu.spec(visibilityThreshold)

    /**
     * An eased curve for transitions a spring must not overshoot and that no gesture drives:
     * full-screen changes and surfaces folding to nothing. Prefer a spring everywhere else.
     */
    fun <T> emphasized(durationMillis: Int = EMPHASIZED_DURATION_MILLIS): FiniteAnimationSpec<T> =
        tween(durationMillis = durationMillis, easing = EmphasizedEasing)

    /**
     * The tab switcher zooming out of a tab and back into it, and a new tab's page growing out of
     * the control that opened it: a full-screen change no gesture drives, which must land on its target rather than overshoot it. It eases out of the start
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

    /**
     * Coming down into a place that a surface on [bar] is only just leaving: slow off the mark, so that one even curve
     * is enough to stay clear of it, and there right after it.
     */
    fun <T> land(): FiniteAnimationSpec<T> = tween(durationMillis = LAND_DURATION_MILLIS, easing = LandEasing)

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

        const val ZOOM_DURATION_MILLIS = 320

        /** [land]'s curve, which has hardly set off when the bar's spring is halfway. */
        val LandEasing: Easing = CubicBezierEasing(0.6f, 0f, 0.35f, 1f)

        const val LAND_DURATION_MILLIS = 340

        /** The size a menu or popover grows from, and shrinks back to, as it fades. */
        const val MENU_SCALE = 0.9f

        /**
         * The visibility threshold for a spring on a fraction (0 to 1, or a -1 to 1 bias) that
         * moves something across the screen. Compose's default for a Float, 0.01, suits pixels
         * and alpha, but on a fraction it ends the spring with a jump of 1% of the distance,
         * several pixels on a large screen, which a 120 Hz display shows as a hitch on the last
         * frame. Half a thousandth keeps it to about a pixel across a tablet. With
         * `animateFloatAsState`, use [animateFractionAsState], which passes it where it counts.
         */
        const val FRACTION_THRESHOLD = 0.0005f
    }
}

/**
 * A fraction (0 to 1, or a -1 to 1 bias) that moves something across the screen, following
 * [targetValue] on [spring] and settling within [FetchMotion.FRACTION_THRESHOLD]. The threshold
 * goes to `animateFloatAsState` as well as to the spec, since `animateFloatAsState` documents its
 * own (0.01 unless told otherwise) as the one that applies to a spring.
 */
@Composable
fun animateFractionAsState(
    targetValue: Float,
    spring: FetchSpring,
    label: String,
): State<Float> =
    animateFloatAsState(
        targetValue = targetValue,
        animationSpec = spring.spec(FetchMotion.FRACTION_THRESHOLD),
        visibilityThreshold = FetchMotion.FRACTION_THRESHOLD,
        label = label,
    )
