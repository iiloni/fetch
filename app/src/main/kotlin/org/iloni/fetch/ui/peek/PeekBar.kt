package org.iloni.fetch.ui.peek

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.flow.first
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.bar.BarAnchor
import org.iloni.fetch.ui.tabs.ramp
import org.iloni.fetch.ui.tabs.standsAt
import org.iloni.fetch.ui.window.FloatingWindow

/**
 * The preview's address on its way to being the bar's, along with the page that grows to its own size: one piece
 * of glass from the one place to the other, on which the site stays readable all the way. The bar is in its
 * place from the first frame but drawn only here ([BarAnchor.carried]), so whatever form it has, and whatever a fold makes of
 * it meanwhile, this ends as exactly that and hands over unseen.
 */
@Stable
internal class PeekBarMorph(
    private val window: FloatingWindow,
    val bar: BarAnchor,
) {
    /** The glass around the site, and the site on it, in the root's pixels. */
    var siteBounds by mutableStateOf(Rect.Zero)
    var labelBounds by mutableStateOf(Rect.Zero)

    /** The site with what stands before it there and has no place in the bar: the mark of a private preview. */
    var markedBounds by mutableStateOf(Rect.Zero)

    /** The site as the preview's controls show it. */
    var siteFace: GraphicsLayer? = null

    /** What holds the window is this far into the root. */
    var origin by mutableStateOf(Offset.Zero)

    val progress: Float get() = window.fillProgress

    /** How far what is on the glass has turned into the bar: with reduced motion it is that from the start. */
    val way: Float get() = if (isStill) 1f else progress

    /** Whether this is what shows the bar, rather than the bar itself or the tab switcher. */
    val isShown: Boolean get() = bar.showsAddressApart

    /** With reduced motion nothing moves: the bar fades in where it is, as the controls fade out. */
    val isStill: Boolean get() = window.motion.reducedMotion

    /** Whether the preview's controls are without their site, which is here instead. */
    val hasSite: Boolean get() = isShown && !isStill

    /** Until it knows where the bar is, the site stays where it was. */
    private val target: Rect get() = bar.bounds.takeIf { it != Rect.Zero } ?: siteBounds

    /** In the root's pixels. */
    val bounds: Rect get() = if (isStill) target else lerp(siteBounds, target, progress)

    /** How far the site is from where the bar has the address, or null where the bar has none. */
    fun addressAt(fromRight: Boolean): Offset? {
        val address = bar.addressBounds.takeIf { it != Rect.Zero } ?: return null
        if (isStill) return address.start(fromRight)
        return lerp(labelBounds.start(fromRight), address.start(fromRight), progress)
    }

    fun begin() {
        bar.carried = true
        bar.crossing = !isStill
    }

    /** Returns once it is as good as there, and lets what is beside the pill come in. */
    suspend fun awaitPassed() {
        snapshotFlow { progress }.first { it >= PASSED }
        bar.crossing = false
    }

    fun end() {
        bar.carried = false
        bar.crossing = false
    }
}

/** Lay it over the window and its controls. It is there, unseen, before it is needed, for its glass to have a picture of the page. */
@Composable
internal fun PeekBar(
    morph: PeekBarMorph,
    modifier: Modifier = Modifier,
) {
    val glass = FetchTheme.glass
    val bar = morph.bar
    val shape = bar.shape ?: FetchTheme.shapes.pill
    val labelScale = siteScale()
    val fromRight = LocalLayoutDirection.current == LayoutDirection.Rtl

    fun thinness() = if (morph.isStill) morph.progress else ramp(morph.progress, GLASS_CHANGE)

    fun thickness() = if (morph.isStill) 0f else 1f - ramp(morph.progress - GLASS_CHANGE, 1f - GLASS_CHANGE)
    Box(
        modifier
            .standsAt { morph.bounds.translate(-morph.origin) }
            .graphicsLayer { alpha = if (morph.isShown) 1f else 0f }
            // A picture of the bar, which is there itself for whoever does not see this.
            .clearAndSetSemantics { testTag = PEEK_BAR_TAG },
    ) {
        Box(Modifier.matchParentSize().fetchGlassFade(::thinness).fetchGlass(glass, shape))
        Box(Modifier.matchParentSize().fetchGlassFade(::thickness).fetchGlassThick(glass, shape))
        Box(
            Modifier.matchParentSize().graphicsLayer {
                this.shape = shape
                clip = true
                alpha = if (morph.isStill) morph.progress else 1f
            },
        ) {
            // A layer for each: they are the bar's and the controls' own faces, which must not be left faded.
            Face({ ramp(morph.way - BAR_FROM, BAR_TO - BAR_FROM) }) { drawBar(morph, fromRight) }
            Face({ ramp(morph.way, TEXT_CHANGE) }) { drawAddress(morph, labelScale, fromRight) }
            Face({ 1f - ramp(morph.way, TEXT_CHANGE) }) { drawSite(morph, labelScale, fromRight) }
        }
    }
}

@Composable
private fun BoxScope.Face(
    opacity: () -> Float,
    onDraw: DrawScope.() -> Unit,
) = Box(Modifier.matchParentSize().graphicsLayer { alpha = opacity() }.drawBehind(onDraw))

/** How large the preview's site is beside the bar's address: all of it, so that the one can turn into the other. */
@Composable
internal fun siteScale(): Float =
    FetchTheme.typography.label.fontSize.value / FetchTheme.typography.address.fontSize.value

/** The bar without its address. All of it goes with that, which it is laid out around. */
private fun DrawScope.drawBar(
    morph: PeekBarMorph,
    fromRight: Boolean,
) {
    val bar = morph.bar
    val face = bar.face ?: return
    val at = morph.addressAt(fromRight)
    val shift =
        if (at != null) {
            bar.bounds.topLeft + (at - bar.addressBounds.start(fromRight)) - morph.bounds.topLeft
        } else {
            Offset((size.width - face.size.width) / 2, (size.height - face.size.height) / 2)
        }
    translate(shift.x, shift.y) { drawLayer(face) }
}

private fun DrawScope.drawAddress(
    morph: PeekBarMorph,
    labelScale: Float,
    fromRight: Boolean,
) {
    val at = morph.addressAt(fromRight) ?: return
    val address = morph.bar.addressFace ?: return
    drawFrom(address, at - morph.bounds.topLeft, lerp(labelScale, 1f, morph.way), fromRight)
}

private fun DrawScope.drawSite(
    morph: PeekBarMorph,
    labelScale: Float,
    fromRight: Boolean,
) {
    val site = morph.siteFace ?: return
    val scale = lerp(1f, 1f / labelScale, morph.way)
    val at = morph.addressAt(fromRight)
    val from =
        if (at != null) {
            val mark = morph.markedBounds.start(fromRight).x - morph.labelBounds.start(fromRight).x
            at - morph.bounds.topLeft + Offset(mark * scale, 0f)
        } else {
            center + Offset(site.size.width / 2f * if (fromRight) 1 else -1, 0f)
        }
    drawFrom(site, from, scale, fromRight)
}

/** Draws [layer] at [scale] with the middle of the side it starts on [at] a point. */
private fun DrawScope.drawFrom(
    layer: GraphicsLayer,
    at: Offset,
    scale: Float,
    fromRight: Boolean,
) = translate(at.x - if (fromRight) layer.size.width else 0, at.y - layer.size.height / 2f) {
    scale(scale, Offset(if (fromRight) layer.size.width.toFloat() else 0f, layer.size.height / 2f)) { drawLayer(layer) }
}

private fun Rect.start(fromRight: Boolean) = if (fromRight) centerRight else centerLeft

/** The bar's thin glass is there by this much of the way, and only then does the preview's thick glass go. */
private const val GLASS_CHANGE = 0.3f

/** The one lettering of the site has gone over into the other by here. */
private const val TEXT_CHANGE = 0.35f

/** It is clear of the tab strip by here: the last of the way takes the longest. */
private const val PASSED = 0.9f

/** The bar's buttons come in from here to here. */
private const val BAR_FROM = 0.3f
private const val BAR_TO = 0.8f

const val PEEK_BAR_TAG = "peek_bar"
