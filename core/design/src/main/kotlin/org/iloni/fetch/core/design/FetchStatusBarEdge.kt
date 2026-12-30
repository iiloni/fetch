package org.iloni.fetch.core.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset

/**
 * The page as it last drew, shared by [FetchTopSafeArea], which records the page into it, and
 * [FetchStatusBarEdge], which draws it again under the status bar. A recording holds the page's
 * drawing commands rather than its pixels, so drawing it again follows every frame of the page
 * (a scroll, a video) at no more cost than drawing it: nothing is read back, and nothing lags.
 */
@Stable
class FetchPageEdge internal constructor(
    internal val layer: GraphicsLayer,
)

/** A [FetchPageEdge] for one screen, released with it. */
@Composable
fun rememberFetchPageEdge(): FetchPageEdge {
    val layer = rememberGraphicsLayer()
    return remember(layer) { FetchPageEdge(layer) }
}

/**
 * Keeps [content] (the page) clear of the status bar, so the top of the page is always in full
 * view. [FetchStatusBarEdge] fills the status bar above it.
 *
 * It also keeps the page clear of what stands at its sides: in landscape, a navigation bar's
 * buttons or a camera cutout, which would hide the page's edge and take its taps (and, on the
 * rare screen that curves over its sides, its waterfall edges, in any orientation). Fetch's
 * background shows beside it there, as the bar and the new tab page already keep clear of them.
 *
 * With an [edge], the page is recorded into it as it draws, for [FetchStatusBarEdge] to show.
 * That takes a page Compose can draw again, as a live blur does, so it is recorded only in
 * [FetchGlassMode.Blur] (a `TextureView` engine). The recording spans the whole width, so the
 * status bar's glass lines up with the page beneath it.
 *
 * While [enabled] is false, as in fullscreen and picture-in-picture, the content takes the whole
 * area. The top comes from [insets] and the sides from [sides], both ignoring the system bars'
 * visibility, so the page keeps its size while the bars animate in and out. The default top, the
 * system bars, covers a desktop window's caption bar as well as the status bar.
 */
@Composable
fun FetchTopSafeArea(
    enabled: Boolean,
    modifier: Modifier = Modifier,
    edge: FetchPageEdge? = null,
    insets: WindowInsets = WindowInsets.systemBarsIgnoringVisibility,
    sides: WindowInsets = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout),
    content: @Composable () -> Unit,
) {
    val top = if (enabled) insets.topDp() else 0.dp
    val recording = edge?.takeIf { top > 0.dp && FetchTheme.glass.mode == FetchGlassMode.Blur }
    Box(
        modifier
            .clearOf(if (enabled) insets.only(WindowInsetsSides.Top) else NoInsets)
            .then(if (recording != null) Modifier.recordInto(recording.layer) else Modifier),
    ) {
        Box(Modifier.clearOf(if (enabled) sides.only(WindowInsetsSides.Horizontal) else NoInsets)) { content() }
    }
}

private val NoInsets = WindowInsets(0, 0, 0, 0)

/**
 * Padding of [insets], read only as this is laid out. Android tells of them between the first composition and the first
 * layout, so a page would otherwise have the whole window for its first frames, and be laid out twice.
 */
private fun Modifier.clearOf(insets: WindowInsets): Modifier =
    layout { measurable, constraints ->
        val left = insets.getLeft(this, layoutDirection)
        val top = insets.getTop(this)
        val across = left + insets.getRight(this, layoutDirection)
        val down = top + insets.getBottom(this)
        val placeable = measurable.measure(constraints.offset(-across, -down))
        layout(
            constraints.constrainWidth(placeable.width + across),
            constraints.constrainHeight(placeable.height + down),
        ) { placeable.place(left, top) }
    }

/**
 * Fills the status bar above a page kept clear of it ([FetchTopSafeArea]), as if the page ran on
 * up under it.
 *
 * At the very top of the page nothing of it is under the status bar, so the status bar is
 * [pageColor], the page's own background along its top, flat. As the page's content scrolls up
 * under the status bar, [covered] going from 0 to 1, glass fades in over it: the top of [page]
 * mirrored up from the page's top edge, so whatever color is there continues without a seam, then
 * blurred far enough that its text and pictures become color alone, under a veil of
 * [backgroundColor], the page's background now at its top. Without the veil a button nearing the
 * top poured its color into the status bar. The theme has no part in it: its tint would lay a dark
 * band over a light page. The glass follows the page frame by frame, the veil fades between
 * backgrounds, and both feather out over the
 * first [FetchStatusBarEdgeDefaults.Feather] of the page, so it has no hard edge. Until the page's
 * color is known the glass stays, and a color that becomes known fades in.
 *
 * Without a live blur, or without a [page], the glass is flat [backgroundColor], feathered alike; with reduced transparency it is opaque, with
 * a crisp edge and nothing over the page. Until that is known they are the theme's
 * [FetchColors.glassFallbackTint] and [FetchColors.surfaceElevated]. It takes no touches and says nothing to accessibility
 * services. It draws nothing while [insets] have no top.
 *
 * [feather] is how much of that feather there is, from 0 to 1: with something in front of the status bar that has an edge of
 * its own, it would show as a second one below that.
 *
 * [covered] and [feather] are read only while drawing, so following a scroll redraws the edge alone. Place it
 * over the page, at the top, and under anything that should stay crisp.
 */
@Composable
fun FetchStatusBarEdge(
    visible: Boolean,
    modifier: Modifier = Modifier,
    page: FetchPageEdge? = null,
    pageColor: Color? = null,
    backgroundColor: Color? = null,
    covered: () -> Float = { 1f },
    feather: () -> Float = { 1f },
    insets: WindowInsets = WindowInsets.systemBarsIgnoringVisibility,
) {
    val motion = FetchTheme.motion
    val glass = FetchTheme.glass
    val top = insets.topDp()
    // A page whose color is not known yet keeps the last one under its glass, so nothing flashes.
    var lastColor by remember { mutableStateOf(Color.Transparent) }
    LaunchedEffect(pageColor) { pageColor?.let { lastColor = it } }
    val color = animateColorAsState(pageColor ?: lastColor, motion.quick(), label = "statusBarColor")
    val known = animateFloatAsState(if (pageColor != null) 1f else 0f, motion.quick(), label = "statusBarColorKnown")
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(motion.quick()),
        exit = fadeOut(motion.quick()),
    ) {
        Box {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(top)
                    .drawBehind { drawRect(color.value, alpha = known.value) },
            )
            StatusBarFill(
                glass = glass,
                top = top,
                page = page,
                backgroundColor = backgroundColor,
                feathered = feather,
                modifier =
                    Modifier.graphicsLayer {
                        alpha = 1f - known.value * (1f - covered().coerceIn(0f, 1f))
                    },
            )
        }
    }
}

/** The sizes of [FetchStatusBarEdge]. */
object FetchStatusBarEdgeDefaults {
    /** How far the status bar's fill feathers out over the top of the page. */
    val Feather: Dp = 12.dp

    /** The blur over the page's top edge: enough that text and pictures become color alone. */
    val Blur: Dp = 32.dp

    /** How much of the page's background covers that blur: what moves under it stays a hint. */
    const val VEIL = 0.8f
}

/** The glass over the status bar: the page's top edge blurred, or flat without a live blur. */
@Composable
private fun StatusBarFill(
    glass: FetchGlass,
    top: Dp,
    page: FetchPageEdge?,
    backgroundColor: Color?,
    feathered: () -> Float,
    modifier: Modifier = Modifier,
) {
    val colors = glass.colors
    val live = page?.takeIf { glass.mode == FetchGlassMode.Blur }
    // Nothing to feather without a status bar, or with a solid one.
    val feather =
        if (top == 0.dp || glass.mode == FetchGlassMode.Solid) 0.dp else FetchStatusBarEdgeDefaults.Feather
    val flat =
        animateColorAsState(
            if (glass.mode == FetchGlassMode.Solid) {
                backgroundColor ?: colors.surfaceElevated
            } else {
                backgroundColor?.let(glass::flat) ?: colors.glassFallbackTint
            },
            FetchTheme.motion.quick(),
            label = "statusBarFlat",
        )
    Box(
        modifier
            .fillMaxWidth()
            .height(top + feather)
            // Drawn apart, so the feather fades only this, not the page under it.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val seam = top.toPx()
                val end = seam + (size.height - seam) * feathered().coerceIn(0f, 1f)
                val mask = featherMask(seam, end, size.height)
                onDrawWithContent {
                    drawContent()
                    mask?.let { drawRect(it, blendMode = BlendMode.DstIn) }
                }
            },
    ) {
        if (live != null) {
            Box(
                Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        val radius = FetchStatusBarEdgeDefaults.Blur.toPx()
                        renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
                        clip = true
                    }.drawBehind { drawMirrored(live.layer, seam = top.toPx()) },
            )
            val veil = rememberVeil(backgroundColor)
            Box(Modifier.matchParentSize().drawBehind { drawRect(veil()) })
        } else {
            Box(Modifier.matchParentSize().drawBehind { drawRect(flat.value) })
        }
    }
}

/**
 * [color] at [FetchStatusBarEdgeDefaults.VEIL], read while drawing: it fades from one color to the
 * next, in from nothing as the first becomes known, and out while none is.
 */
@Composable
private fun rememberVeil(color: Color?): () -> Color {
    val motion = FetchTheme.motion
    var last by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(color) { color?.let { last = it } }
    val target = color ?: last
    // The first color is there from the start of its fade, rather than arriving through black.
    val shown = key(target != null) { animateColorAsState(target ?: Color.Transparent, motion.quick(), label = "veil") }
    val alpha =
        animateFloatAsState(
            if (color != null) FetchStatusBarEdgeDefaults.VEIL else 0f,
            motion.quick(),
            label = "veilAlpha",
        )
    return { shown.value.copy(alpha = alpha.value) }
}

/** Draws the content as usual and keeps a recording of it in [layer], to draw again elsewhere. */
private fun Modifier.recordInto(layer: GraphicsLayer): Modifier =
    drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        drawLayer(layer)
    }

/**
 * Draws [page] from [seam] down, and mirrored above it: the page's top row sits at the seam
 * and the rows below it rise up from there, so the status bar continues whatever the page shows
 * at its top edge. Stretching the top row up instead drew its text as streaks.
 */
private fun DrawScope.drawMirrored(
    page: GraphicsLayer,
    seam: Float,
) {
    clipRect(top = seam) {
        translate(top = seam) { drawLayer(page) }
    }
    clipRect(bottom = seam) {
        translate(top = seam) {
            scale(scaleX = 1f, scaleY = -1f, pivot = Offset.Zero) { drawLayer(page) }
        }
    }
}

/**
 * Opaque over the status bar, easing out to clear between the [seam] and [end], and clear from there to [height]. Null
 * when there is nothing below the status bar.
 */
private fun featherMask(
    seam: Float,
    end: Float,
    height: Float,
): Brush? {
    if (height <= seam) return null
    val stops =
        (0..FEATHER_STOPS).map { step ->
            val t = step / FEATHER_STOPS.toFloat()
            (seam + (end - seam) * t) / height to Color.Black.copy(alpha = 1f - EaseInOut.transform(t))
        }
    return Brush.verticalGradient(0f to Color.Black, *stops.toTypedArray(), startY = 0f, endY = height)
}

/** Enough stops that the eased feather shows no bands. */
private const val FEATHER_STOPS = 8

@Composable
private fun WindowInsets.topDp(): Dp = with(LocalDensity.current) { getTop(this).toDp() }
