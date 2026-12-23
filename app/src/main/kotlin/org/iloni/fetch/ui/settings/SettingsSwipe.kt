package org.iloni.fetch.ui.settings

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.SwipeAway
import org.iloni.fetch.ui.SwipeFeel
import org.iloni.fetch.ui.contentSwipes
import org.iloni.fetch.ui.rememberSwipeAway
import kotlin.math.abs

/**
 * Leaving the phone's Settings by pulling its page down from its top or up from its bottom (spec:
 * Settings). The page comes off the browser as a rounded card, while the dock stays where the bar
 * is. Let go downward, the card goes into the dock as the dock turns into the bar, the way a new tab's
 * page grows out of it; upward, it leaves over the top. A page opened from another only gives way to
 * that one, as for Back. With reduced motion nothing moves, and Settings fades out.
 */
@Stable
internal class SettingsSwipe(
    /** Takes Settings off the browser. */
    val screen: SwipeAway,
    /** Takes a page opened from another back to it. */
    val page: SwipeAway,
) {
    var still = false

    private var size by mutableStateOf(Size.Zero)
    private var pages: LayoutCoordinates? = null

    /** The dock, in the pages' own coordinates. */
    private var dock by mutableStateOf(Rect.Zero)

    fun of(shown: SettingsPage): SwipeAway = if (shown.parent != null) page else screen

    fun onPages(coordinates: LayoutCoordinates) {
        pages = coordinates
        size = coordinates.size.toSize()
        screen.place = coordinates
        page.place = coordinates
    }

    fun onDock(coordinates: LayoutCoordinates) {
        dock = pages?.takeIf { it.isAttached }?.localBoundingBoxOf(coordinates, clipBounds = false) ?: return
    }

    /** How far the card goes on from [offset] to be in the dock; null if it leaves the screen instead. */
    fun wayIntoDock(
        offset: Float,
        density: Density,
    ): Float? = if (offset > 0f && !dock.isEmpty) dock.top - density.heldAt(offset).top else null

    /** Whether the card is on its way into the dock, rather than over the top. */
    private val folds: Boolean get() = screen.offset > 0f && !dock.isEmpty

    /** How far the card is on its way out once let go, from 0 to 1. */
    private val left: Float get() = if (still) 0f else screen.left

    private val offset: Float get() = if (still) 0f else screen.offset

    /** 0 at rest, 1 once the card has clearly come off the browser. */
    fun lift(density: Density): Float = with(density) { (abs(offset) / LIFTED_BY.toPx()).coerceAtMost(1f) }

    /** The card under the finger: smaller the further it goes, the edge it leaves behind keeping up with the finger. */
    private fun Density.heldAt(offset: Float): Rect {
        val scale = 1f - SHRINK * (abs(offset) / SwipeFeel.Screen.reach.toPx()).coerceAtMost(1f)
        val held = size * scale
        val top = if (offset > 0f) offset else size.height + offset - held.height
        return Rect(Offset((size.width - held.width) / 2, top), held)
    }

    /** Where the card is, in the pages' own coordinates; null while Settings has the whole screen. */
    fun card(density: Density): Rect? {
        if (offset == 0f || size.isEmpty()) return null
        val left = left
        return with(density) {
            if (left > 0f && folds) lerp(heldAt(screen.leftFrom), dock, left) else heldAt(offset)
        }
    }

    /** The card's corners at [lift], from [round] to the dock's own. */
    fun corner(
        round: Float,
        dock: Float,
        lift: Float,
    ): Float = if (folds) lerp(round * lift, dock, left) else round * lift

    /** What is on the card is gone before the card is as small as the dock. */
    val contentAlpha: Float get() = if (folds) 1f - ramp(left, CONTENT_LEAVES, CONTENT_GONE) else 1f

    /** The card itself is there until it is behind the dock. */
    val cardAlpha: Float get() = if (folds) 1f - ramp(left, CARD_LEAVES, 1f) else 1f

    /** The dock gives way to the bar behind it. */
    val dockAlpha: Float get() = 1f - ramp(left, DOCK_LEAVES, DOCK_GONE)

    private fun ramp(
        at: Float,
        from: Float,
        to: Float,
    ): Float = ((at - from) / (to - from)).coerceIn(0f, 1f)
}

/**
 * The swipes of Settings while it is [open] on [page], calling [onDismiss], which goes [page]'s way back. Null in the
 * Expanded [tier], which has none. A pull under way ends at once with its page, the tier or the window's size.
 */
@Composable
internal fun rememberSettingsSwipe(
    open: Boolean,
    page: SettingsPage,
    tier: LayoutTier,
    onDismiss: () -> Unit,
): SettingsSwipe? {
    val still = FetchTheme.motion.reducedMotion
    val focusManager = LocalFocusManager.current
    val compact = open && tier == LayoutTier.Compact
    val nested = page.parent != null
    val dismiss = {
        // The keyboard is not to outlast the search it was up for.
        focusManager.clearFocus()
        onDismiss()
    }
    val screenSwipe =
        rememberSwipeAway(
            open = compact && !nested,
            onDismiss = dismiss,
            feel = SwipeFeel.Screen,
            leavesScreen = !still,
        )
    val pageSwipe =
        rememberSwipeAway(
            open = compact && nested,
            onDismiss = dismiss,
            feel = SwipeFeel.Screen,
            leavesScreen = false,
        )
    val swipe = remember(screenSwipe, pageSwipe) { SettingsSwipe(screenSwipe, pageSwipe) }
    SideEffect {
        swipe.still = still
        screenSwipe.wayOut = { offset -> swipe.wayIntoDock(offset, screenSwipe.density) }
    }
    val window = LocalWindowInfo.current.containerSize
    LaunchedEffect(swipe, page, tier, window) {
        screenSwipe.drop()
        pageSwipe.drop()
    }
    return swipe.takeIf { tier == LayoutTier.Compact }
}

/**
 * Lets the page inside be pulled by [swipe]. Not by a mouse, whose wheel would count as the finger's, nor
 * while TalkBack explores by touch, which scrolls with two fingers that arrive here as one. A swipe
 * from the edge that goes home or opens the notifications is Android's, not the page's.
 */
@Composable
internal fun Modifier.pullsSettings(swipe: SwipeAway): Modifier {
    val context = LocalContext.current
    val accessibility = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    val edges = WindowInsets.mandatorySystemGestures
    return contentSwipes(swipe) { down ->
        down.type != PointerType.Mouse &&
            accessibility?.isTouchExplorationEnabled != true &&
            down.position.y >= edges.getTop(this) &&
            down.position.y < size.height - edges.getBottom(this)
    }
}

/** Draws Settings' pages on their background, as a card once [swipe] has pulled them off the browser. */
@Composable
internal fun Modifier.settingsCard(swipe: SettingsSwipe?): Modifier {
    val background = FetchTheme.colors.background
    if (swipe == null) return background(background)
    val edge = FetchTheme.colors.border
    val round = FetchTheme.shapes.radii.dialog
    val dockRound = FetchTheme.shapes.radii.pill
    return onPlaced(swipe::onPages)
        .graphicsLayer {
            val card = swipe.card(this)
            clip = card != null
            if (card == null) {
                shape = RectangleShape
            } else {
                // Scaled to the card's width, and cut to its height.
                val scale = card.width / size.width
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = scale
                scaleY = scale
                translationX = card.left
                translationY = card.top
                alpha = swipe.cardAlpha
                shape =
                    CardShape(
                        height = card.height / scale,
                        radius = swipe.corner(round.toPx(), dockRound.toPx(), swipe.lift(this)) / scale,
                    )
            }
        }.background(background)
        .drawWithContent {
            drawContent()
            // As on a new tab's page: half of the line falls outside the card, which cuts it off.
            val card = swipe.card(this) ?: return@drawWithContent
            val scale = card.width / size.width
            drawRoundRect(
                color = edge,
                size = Size(size.width, card.height / scale),
                cornerRadius = CornerRadius(swipe.corner(round.toPx(), dockRound.toPx(), swipe.lift(this)) / scale),
                alpha = swipe.lift(this),
                style = Stroke(EDGE_WIDTH.toPx() * 2 / scale),
            )
        }.graphicsLayer { alpha = swipe.contentAlpha }
}

/**
 * The dock [swipe]'s card goes into, over the bar it turns into. Its glass has nothing behind it once the card is
 * off, so it gets a ground of its own, or the bar would show through.
 */
@Composable
internal fun Modifier.settingsCardDock(swipe: SettingsSwipe?): Modifier {
    if (swipe == null) return this
    val ground = FetchTheme.colors.background
    val round = FetchTheme.shapes.radii.pill
    return onGloballyPositioned(swipe::onDock)
        .fetchGlassFade { swipe.dockAlpha }
        .drawWithContent {
            drawRoundRect(ground, cornerRadius = CornerRadius(round.toPx()), alpha = swipe.lift(this))
            drawContent()
        }
}

/** The top [height] of what it shapes, rounded. */
private class CardShape(
    private val height: Float,
    private val radius: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline = Outline.Rounded(RoundRect(size.copy(height = height).toRect(), CornerRadius(radius)))
}

/** How much smaller the card is at the end of a pull. */
private const val SHRINK = 0.1f

/** How far the card has come once its corners are round. */
private val LIFTED_BY = 32.dp
private val EDGE_WIDTH = 1.dp

// Of the card's way out:
private const val CONTENT_LEAVES = 0.25f
private const val CONTENT_GONE = 0.8f
private const val CARD_LEAVES = 0.85f
private const val DOCK_LEAVES = 0.35f
private const val DOCK_GONE = 0.85f
