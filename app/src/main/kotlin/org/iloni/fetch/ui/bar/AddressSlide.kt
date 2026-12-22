package org.iloni.fetch.ui.bar

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.sign

/**
 * The addresses a sideways swipe slides through the pill, which itself stays where it is: the
 * active tab's, and those of the tabs to its [left] and [right] as they lie on the screen.
 *
 * [offset] is how far the active tab's address is to the right of its place, 1 being out of the
 * pill. It comes from the strip the pages are on, so as the next tab becomes the active one,
 * each address goes on from where it is.
 */
@Immutable
class AddressSlide(
    val left: PageChrome? = null,
    val right: PageChrome? = null,
    val offset: () -> Float = { 0f },
) {
    companion object {
        /** Nothing to slide. */
        val Still = AddressSlide()
    }
}

/**
 * [page]'s [address], and while [slide] is under way the one coming in beside it. They fade out
 * over [feather] at either end, which an address at rest keeps clear of.
 */
@Suppress("ktlint:compose:content-slot-reused") // Two addresses at once, with no state of their own.
@Composable
internal fun SlidingAddress(
    page: PageChrome,
    slide: AddressSlide,
    feather: Dp,
    modifier: Modifier = Modifier,
    address: @Composable (PageChrome) -> Unit,
) {
    val offset = slide.offset
    val way by remember(offset) { derivedStateOf { sign(offset()) } }
    val from = way
    val coming =
        when {
            from > 0f -> slide.left
            from < 0f -> slide.right
            else -> null
        }
    var room by remember { mutableFloatStateOf(0f) }
    val startsLeft = LocalLayoutDirection.current == LayoutDirection.Ltr

    // Addresses stand at the start of the pill. On that side one is out of sight its own width
    // away, and any further would leave the pill empty for most of the swipe; on the other side
    // it is out the whole width of the pill.
    fun Modifier.slid(by: () -> Float) =
        graphicsLayer {
            val part = by()
            translationX = part * if ((part < 0f) == startsLeft) size.width else room
        }
    Box(
        modifier
            .onSizeChanged { room = it.width.toFloat() }
            .then(if (from != 0f) Modifier.featheredSides(feather) else Modifier),
    ) {
        Box(Modifier.align(Alignment.CenterStart).slid(offset).testTag(ADDRESS_LABEL_TAG)) { address(page) }
        if (coming != null) {
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterStart) {
                Box(
                    Modifier
                        .slid { offset() - from }
                        // The active tab's address is the pill's until the swipe has changed tabs.
                        .clearAndSetSemantics { testTag = COMING_ADDRESS_TAG },
                ) { address(coming) }
            }
        }
    }
}

private fun Modifier.featheredSides(width: Dp): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val edge = (width.toPx() / size.width).coerceIn(0f, 0.5f)
            drawRect(
                Brush.horizontalGradient(
                    0f to Color.Transparent,
                    edge to Color.Black,
                    1f - edge to Color.Black,
                    1f to Color.Transparent,
                ),
                blendMode = BlendMode.DstIn,
            )
        }

const val ADDRESS_LABEL_TAG = "address_label"
const val COMING_ADDRESS_TAG = "coming_address"
