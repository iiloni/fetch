package org.iloni.fetch.ui.browser

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import org.iloni.fetch.ui.BackPreview

/**
 * The page, or what goes with it, giving way to a Back gesture that will take a step in its tab:
 * a little with the finger, drawn back into a card as a swipe between tabs does ([slidingPage]). A
 * page [inPane] of the split view only moves, within the gap around it. Null, it stays where it is.
 * The element must be as large as the page area.
 */
internal fun Modifier.pageBack(
    back: BackPreview?,
    inPane: Boolean = false,
): Modifier =
    graphicsLayer {
        if (back == null || back.progress == 0f) return@graphicsLayer
        val progress = back.progress
        translationX = back.direction * progress * (if (inPane) PANE_SHIFT else PAGE_SHIFT).toPx()
        if (inPane) return@graphicsLayer
        val scale = 1f - CARD_INSET * progress
        scaleX = scale
        scaleY = scale
        shape = RoundedCornerShape(CARD_CORNER * progress)
        clip = true
    }

private val PAGE_SHIFT = 24.dp
private val PANE_SHIFT = 8.dp
