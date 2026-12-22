package org.iloni.fetch.ui.tabs

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performSemanticsAction

/** Scrolls the switcher's grid to its end, or back to its start. */
internal fun SemanticsNodeInteraction.scrollFar(down: Boolean = true) {
    performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, if (down) FAR else -FAR) }
}

private const val FAR = 100_000f
