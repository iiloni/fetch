package org.iloni.fetch.ui.browser

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import org.iloni.fetch.core.engine.EngineSession

/**
 * How many pixels at the window's foot the keyboard takes from the pages. It changes once as the keyboard comes, when it
 * is all the way up, and once as it goes, as it sets off: a page is never laid out on the way, and what it does not reach
 * is always behind the keyboard.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberKeyboardHeight(): State<Int> {
    val density = LocalDensity.current
    val from = WindowInsets.imeAnimationSource
    val to = WindowInsets.imeAnimationTarget
    return remember(from, to, density) {
        derivedStateOf { minOf(from.getBottom(density), to.getBottom(density)) }
    }
}

/** What a [keyboard] at the window's foot takes of a page that ends [below] pixels above it and is [height] tall. */
internal fun keyboardOver(
    keyboard: Int,
    below: Int,
    height: Int,
): Int = (keyboard - below).coerceIn(0, height.coerceAtLeast(0))

/**
 * Whether [session]'s page keeps its height behind a keyboard that has [covered] pixels of it, or is made that much shorter. One that fits
 * the screen, as a chat does, keeps it: such a page takes the keyboard for a change of its own size, which has to come in one step
 * (ADR 0001). Any other is better shorter, as the engine scrolls to a field by the height of the view. That stays as it is until the keyboard goes.
 */
@Composable
internal fun keepsHeight(
    session: EngineSession,
    covered: Int,
    isFinding: Boolean,
): Boolean = remember(session, covered > 0) { covered > 0 && !isFinding && session.fitsScreen }

/** Lays this out [pixels] shorter, with the room left free at its foot. */
internal fun Modifier.shorterBy(pixels: Int): Modifier =
    layout { measurable, constraints ->
        val height = (constraints.maxHeight - pixels).coerceAtLeast(0)
        val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
        layout(placeable.width, constraints.maxHeight) { placeable.place(0, 0) }
    }
