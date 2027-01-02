package org.iloni.fetch.ui.browser

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import kotlin.math.roundToInt

/**
 * How much of a page's cover is blurred and how much of its loader is there. Apart from the cover, as the tab
 * switcher's hero, which carries the same picture to the page and away from it, has to look the same where the two meet.
 */
@Stable
internal class PageCoverLook(
    startsBlurred: Boolean,
) {
    /** The blurred picture over the sharp one, from 0 to 1. */
    val haze = Animatable(if (startsBlurred) 1f else 0f)
    val loader = Animatable(0f)

    /** The loader is there, or coming in or going. */
    val hasLoader: Boolean by derivedStateOf { loader.value > 0f }

    /** The picture, as it comes in once it has been read. */
    internal var shown: State<Float>? by mutableStateOf(null)

    /** The cover itself, for the hero: the cover fades as a whole. */
    internal var stays: State<Float>? by mutableStateOf(null)
    internal var turn: State<Float>? by mutableStateOf(null)
    internal var blurred: ImageBitmap? by mutableStateOf(null)
    internal var colors: LoaderColors? by mutableStateOf(null)

    /**
     * Draws the cover's blur over its picture on the way between the page and a card, [fraction] of the way from the page,
     * and its loader if the hero [hasLoader].
     */
    fun DrawScope.drawOnHero(
        fraction: Float,
        hasLoader: Boolean,
    ) {
        val near = (1f - fraction).coerceIn(0f, 1f) * (stays?.value ?: 0f)
        if (near <= 0f) return
        val hazed = near * haze.value * (shown?.value ?: 0f)
        blurred?.takeIf { hazed > 0f }?.let { drawCropped(it, hazed) }
        if (hasLoader) drawPageLoader(this@PageCoverLook, near * near)
    }
}

/** The looks of the covers on the stage, by tab. */
@Stable
internal class PageCoverLooks {
    private val looks = mutableStateMapOf<String?, PageCoverLook>()

    operator fun get(tabId: String?): PageCoverLook? = looks[tabId]

    fun add(
        tabId: String?,
        look: PageCoverLook,
    ) {
        looks[tabId] = look
    }

    /** Unless another cover of the tab has come in its place. */
    fun remove(
        tabId: String?,
        look: PageCoverLook,
    ) {
        if (looks[tabId] === look) looks.remove(tabId)
    }
}

internal data class LoaderColors(
    val ground: Color,
    val edge: Color,
    val arc: Color,
)

/**
 * The look of [cover]. A page that has to load is blurred from the first frame of its picture, and has the loader if it
 * takes longer than a moment. One that is loaded, and only waits for its surface, gets both only if that takes unusually long.
 */
@Composable
internal fun rememberPageCoverLook(
    cover: PageCoverState,
    isPrivate: Boolean,
    motion: FetchMotion,
): PageCoverLook {
    val look = remember { PageCoverLook(startsBlurred = !cover.isBrief) }
    val latest by rememberUpdatedState(cover)
    // Once the cover goes both stay as they are, and fade with it.
    LaunchedEffect(cover.visible) {
        if (!cover.visible) return@LaunchedEffect
        if (!latest.isBrief) {
            look.haze.snapTo(1f)
            return@LaunchedEffect
        }
        look.haze.snapTo(0f)
        withTimeoutOrNull(BRIEF_MS) { snapshotFlow { latest.isBrief }.first { !it } }
        look.haze.show(1f, motion)
    }
    LaunchedEffect(cover.visible, cover.isLoading) {
        if (!cover.visible) return@LaunchedEffect
        if (cover.isLoading) {
            if (look.loader.value == 0f) delay(if (latest.isBrief) BRIEF_MS else LOADER_DELAY_MS)
            look.loader.show(1f, motion)
        } else {
            look.loader.show(0f, motion)
        }
    }
    val colors = FetchTheme.colors
    val shown =
        animateFloatAsState(if (cover.picture != null) 1f else 0f, motion.quick(), label = "pagePicture")
    val stays = animateFloatAsState(if (cover.visible) 1f else 0f, motion.quick(), label = "pageCover")
    val turn =
        if (look.hasLoader && !motion.reducedMotion) {
            rememberInfiniteTransition(label = "pageLoader").animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec = infiniteRepeatable(tween(TURN_MS, easing = LinearEasing)),
                label = "pageLoaderTurn",
            )
        } else {
            null
        }
    SideEffect {
        look.shown = shown
        look.stays = stays
        look.turn = turn
        look.blurred = cover.blurred
        look.colors =
            LoaderColors(
                ground = colors.surfaceElevated,
                edge = colors.border,
                arc = if (isPrivate) colors.privateAccent else colors.accent,
            )
    }
    return look
}

private suspend fun Animatable<Float, *>.show(
    target: Float,
    motion: FetchMotion,
) {
    if (motion.reducedMotion) snapTo(target) else animateTo(target, motion.quick())
}

/** The loader in the middle: an arc going round on a disc of its own, which any page's colors leave legible. */
internal fun DrawScope.drawPageLoader(
    look: PageCoverLook,
    alpha: Float = 1f,
) {
    val colors = look.colors ?: return
    val opacity = look.loader.value.coerceIn(0f, 1f) * alpha
    if (opacity <= 0f) return
    val radius = LOADER_SIZE.toPx() / 2
    drawCircle(colors.ground, radius, alpha = opacity)
    val edge = 1.dp.toPx()
    drawCircle(colors.edge, radius - edge / 2, alpha = opacity, style = Stroke(edge))
    val arc = ARC_SIZE.toPx()
    drawArc(
        color = colors.arc,
        startAngle = -90f + (look.turn?.value ?: 0f),
        sweepAngle = ARC_SWEEP,
        useCenter = false,
        topLeft = Offset(center.x - arc / 2, center.y - arc / 2),
        size = Size(arc, arc),
        alpha = opacity,
        style = Stroke(ARC_STROKE.toPx(), cap = StrokeCap.Round),
    )
}

/** Fills this with [picture] from its top, its sides cut off where it is too wide, as a card shows it. */
private fun DrawScope.drawCropped(
    picture: ImageBitmap,
    alpha: Float,
) {
    val scale = maxOf(size.width / picture.width, size.height / picture.height)
    val width = picture.width * scale
    drawImage(
        image = picture,
        dstOffset = IntOffset(((size.width - width) / 2f).roundToInt(), 0),
        dstSize = IntSize(width.roundToInt(), (picture.height * scale).roundToInt()),
        alpha = alpha,
        filterQuality = FilterQuality.Medium,
    )
}

/** How long a loaded page's surface may take before its picture is blurred: nearly all are there by then. */
internal const val BRIEF_MS = 500L

/** How long a page that has to load may take before it gets a loader, which would only flash for a quick one. */
internal const val LOADER_DELAY_MS = 300L

internal val LOADER_SIZE = 48.dp
private val ARC_SIZE = 24.dp
private val ARC_STROKE = 2.5.dp
private const val ARC_SWEEP = 270f
private const val TURN_MS = 1_000
