package org.iloni.fetch.ui.browser

import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.engine.EngineSession
import kotlin.math.abs

/**
 * Brings a hidden bar back, with [onRecall], once a finger drags down on [page] while it is within [topZone] of its
 * top, or a wheel turns that way: what scrolls any other page up. There the page may have nothing to
 * scroll, or scroll only a part of itself, and so never report it. It is read from the touches
 * themselves, which the page still gets whole, as one that handles them says nothing of a pull either.
 */
internal fun Modifier.recallsBar(
    page: EngineSession?,
    topZone: Int,
    onRecall: () -> Unit,
): Modifier =
    pointerInput(page, topZone) {
        fun isAtTop() = (page?.scroll?.value?.scrollY ?: 0) <= topZone
        val distance = RECALL_DISTANCE.toPx()
        awaitPointerEventScope {
            var counts = false
            var dragged = Offset.Zero
            while (true) {
                // Ahead of the page, whose view takes what it is given.
                val event = awaitPointerEvent(PointerEventPass.Initial)
                when (event.type) {
                    PointerEventType.Press -> {
                        if (event.changes.none { it.previousPressed }) {
                            counts = isAtTop()
                            dragged = Offset.Zero
                        }
                    }

                    PointerEventType.Move -> {
                        // Of all fingers together: a screen reader's scroll has two, and a pinch goes nowhere.
                        dragged += event.calculatePan()
                        if (counts && dragged.y >= distance && dragged.y > abs(dragged.x)) {
                            counts = false
                            onRecall()
                        }
                    }

                    PointerEventType.Scroll -> {
                        if (isAtTop() && event.changes.any { it.scrollDelta.y < 0f }) onRecall()
                    }
                }
            }
        }
    }

private val RECALL_DISTANCE = 24.dp
