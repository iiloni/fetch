package org.iloni.fetch.ui.tabs

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performSemanticsAction

/** Scrolls the switcher's grid to its bottom, or to its top. It scrolls from the bottom, so up is on. */
internal fun SemanticsNodeInteraction.scrollFar(down: Boolean = true) {
    performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, if (down) -FAR else FAR) }
}

private const val FAR = 100_000f
