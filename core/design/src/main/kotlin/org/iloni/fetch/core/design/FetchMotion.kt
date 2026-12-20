package org.iloni.fetch.core.design

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Immutable

/**
 * Motion tokens. Every animation in the app takes its spring from here so that the bar,
 * tab switcher and sheets move as one system (ADR 0002). Springs, not durations: they
 * retarget smoothly when a gesture interrupts them.
 */
@Immutable
data class FetchMotion(
    /** Bar morphs: browsing, collapsed, editing and find-in-page. */
    val barStiffness: Float = Spring.StiffnessMediumLow,
    val barDampingRatio: Float = 0.82f,
    /** Sheets and the tab switcher, which carry more mass. */
    val sheetStiffness: Float = Spring.StiffnessLow,
    val sheetDampingRatio: Float = 0.9f,
    /** Small state changes: pressed controls, toggles, progress. */
    val quickStiffness: Float = Spring.StiffnessMedium,
    val quickDampingRatio: Float = Spring.DampingRatioNoBouncy,
) {
    fun <T> bar(): FiniteAnimationSpec<T> = spring(barDampingRatio, barStiffness)

    fun <T> sheet(): FiniteAnimationSpec<T> = spring(sheetDampingRatio, sheetStiffness)

    fun <T> quick(): FiniteAnimationSpec<T> = spring(quickDampingRatio, quickStiffness)
}
