package org.iloni.fetch.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource

/**
 * The backdrop glass blurs. The screen that owns the page remembers a state
 * (`rememberHazeState()`), provides it here around both the page and its glass, and marks the
 * page with [fetchGlassSource]. Without one, glass has nothing to blur and uses its tint.
 */
val LocalFetchGlassState = staticCompositionLocalOf<HazeState?> { null }

/**
 * Whether the backdrop can be blurred live. Off unless the screen that owns the page opts in:
 * the browser screen sets it from the engine, `true` only while GeckoView renders to a
 * `TextureView` (a `SurfaceView`'s frames cannot be sampled, ADR 0002). Failing safe keeps
 * glass on its legible tint when a screen forgets.
 */
val LocalFetchGlassBlurEnabled = compositionLocalOf { false }

/** How glass is drawn, from the backdrop and accessibility settings ([fetchGlassMode]). */
enum class FetchGlassMode {
    /** A live blur of the page under the tint. */
    Blur,

    /** No live blur: a crisp, nearly opaque tint. Never a fake or muddy blur. */
    Tint,

    /** Reduced transparency: an opaque elevated surface. */
    Solid,
}

fun fetchGlassMode(
    hasBackdrop: Boolean,
    blurEnabled: Boolean,
    reducedTransparency: Boolean,
): FetchGlassMode =
    when {
        reducedTransparency -> FetchGlassMode.Solid
        hasBackdrop && blurEnabled -> FetchGlassMode.Blur
        else -> FetchGlassMode.Tint
    }

/**
 * Everything glass needs from the theme, resolved at the call site: read it with
 * [FetchTheme.glass] and pass it to [fetchGlass] or [fetchGlassThick].
 */
@Stable
class FetchGlass internal constructor(
    val mode: FetchGlassMode,
    internal val state: HazeState?,
    internal val colors: FetchColors,
    internal val styles: FetchGlassStyles,
    /** The open site's color over the fill ([LocalFetchGlassWash]), read only while drawing. */
    internal val wash: State<Color>? = null,
) {
    // Equal by value, so composables taking a FetchGlass can skip when nothing changed.
    override fun equals(other: Any?): Boolean =
        other is FetchGlass &&
            mode == other.mode &&
            state === other.state &&
            colors == other.colors &&
            styles === other.styles &&
            wash === other.wash

    override fun hashCode(): Int {
        var result = mode.hashCode()
        result = 31 * result + System.identityHashCode(state)
        result = 31 * result + colors.hashCode()
        result = 31 * result + System.identityHashCode(styles)
        return 31 * result + System.identityHashCode(wash)
    }
}

/**
 * The Haze styles for each glass weight, built once per color scheme: Haze compares styles
 * by identity, so a style rebuilt on every composition would reset every glass surface.
 */
@Immutable
class FetchGlassStyles internal constructor(
    colors: FetchColors,
) {
    val thin: HazeBlurStyle = blurStyle(colors.glassTint, colors.glassFallbackTint, blurRadius = 24)
    val thick: HazeBlurStyle = blurStyle(colors.glassThickTint, colors.glassFallbackTint, blurRadius = 32)

    /** Thin glass feathered out from the top of the screen ([fetchGlassEdge]). */
    val topEdge: HazeBlurStyle = thin.then { mask(edgeBrush(Color.Black, FetchGlassEdge.Top)) }

    /** Thin glass feathered out from the bottom of the screen ([fetchGlassEdge]). */
    val bottomEdge: HazeBlurStyle = thin.then { mask(edgeBrush(Color.Black, FetchGlassEdge.Bottom)) }

    /**
     * The bottom of a web page blurred and nothing more, feathered out ([fetchPageBottomEdge]):
     * a tint, or more saturation, would set it apart from the page it continues.
     */
    val pageBottomEdge: HazeBlurStyle =
        HazeBlurStyle {
            blurRadius(24.dp)
            noiseFactor(0f)
            colorEffects(emptyList())
            mask(edgeBrush(Color.Black, FetchGlassEdge.Bottom))
        }

    private fun blurStyle(
        tint: Color,
        fallback: Color,
        blurRadius: Int,
    ) = HazeBlurStyle {
        blurRadius(blurRadius.dp)
        // A little grain hides banding in the blur's gradients; more reads as dirt.
        noiseFactor(0.05f)
        // Saturation first so the tint lands on top; a blur alone washes colors to grey.
        colorEffects(
            listOf(
                HazeColorEffect.colorFilter(ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.8f) })),
                HazeColorEffect.tint(tint),
            ),
        )
        // If Haze cannot blur on this device after all, stay as legible as the Tint mode.
        fallbackColorEffect(HazeColorEffect.tint(fallback))
    }
}

/**
 * Marks the page as what glass blurs. The page is recorded into a layer only while glass can
 * blur it: with a `SurfaceView` engine or reduced transparency nothing would read the
 * recording, so this leaves the page untouched.
 */
fun Modifier.fetchGlassSource(glass: FetchGlass): Modifier {
    val state = glass.state
    return if (glass.mode == FetchGlassMode.Blur && state != null) hazeSource(state) else this
}

/**
 * Thin glass for the floating pill and the tab strip: a 24 dp blur under [FetchColors.glassTint].
 * Over a web page it carries [FetchColors.content]-colored text only; muted or accent text
 * over a page belongs on [fetchGlassThick].
 */
fun Modifier.fetchGlass(
    glass: FetchGlass,
    shape: Shape,
): Modifier = glassSurface(glass, shape, thick = false)

/**
 * Thick glass for menus, popovers and sheets holding text over busy content: a 32 dp blur
 * under [FetchColors.glassThickTint], legible for every text role over any page. Without [castsShadow] it is part of
 * something larger that has one, by [fetchGlassShadow].
 */
fun Modifier.fetchGlassThick(
    glass: FetchGlass,
    shape: Shape,
    castsShadow: Boolean = true,
): Modifier = glassSurface(glass, shape, thick = true, castsShadow)

/** The shadow of [fetchGlassThick] alone, for a surface of that [shape] that only has glass on part of it. */
fun Modifier.fetchGlassShadow(
    glass: FetchGlass,
    shape: Shape,
): Modifier = softShadow(shape, glass.thickShadow)

private val FetchGlass.thickShadow: SoftShadow
    get() = SoftShadow(blur = 40.dp, color = colors.glassShadow, spread = (-12).dp, offsetY = 16.dp)

/**
 * Glass in every mode shares the same craft, after Catch's glass: a soft drop shadow, a
 * hairline border and a 1 dp specular highlight along the top inside edge. Only the fill
 * changes, so losing the blur changes the material, not the shape or the lighting. The open
 * site's wash ([LocalFetchGlassWash]), if any, lies over the fill in every mode.
 */
private fun Modifier.glassSurface(
    glass: FetchGlass,
    shape: Shape,
    thick: Boolean,
    castsShadow: Boolean = true,
): Modifier {
    val colors = glass.colors
    val shadow =
        if (thick) {
            glass.thickShadow
        } else {
            SoftShadow(blur = 30.dp, color = colors.glassShadow, spread = (-10).dp, offsetY = 10.dp)
        }
    val fill =
        when (glass.mode) {
            FetchGlassMode.Blur -> {
                glass.state?.let { state ->
                    Modifier.hazeBlur(
                        input = HazeInput.Sources(state),
                        style = if (thick) glass.styles.thick else glass.styles.thin,
                    )
                } ?: Modifier.background(colors.glassFallbackTint)
            }

            FetchGlassMode.Tint -> {
                Modifier.background(colors.glassFallbackTint)
            }

            FetchGlassMode.Solid -> {
                Modifier.background(colors.surfaceElevated)
            }
        }
    val wash = glass.wash
    return this
        .then(if (castsShadow) Modifier.softShadow(shape, shadow) else Modifier)
        .clip(shape)
        .then(fill)
        .then(if (wash != null) Modifier.drawBehind { drawRect(wash.value) } else Modifier)
        // The highlight band is the hairline plus 1 dp, so it shows just inside the border, as
        // CSS draws an inset shadow inside the border box.
        .innerShadow(
            shape,
            Shadow(radius = 0.dp, color = colors.glassHighlight, offset = DpOffset(0.dp, HAIRLINE + 1.dp)),
        ).border(HAIRLINE, colors.glassBorder, shape)
        .then(GlassBoundaryElement)
}

private val HAIRLINE = 1.dp

/**
 * Ends glass with a layout step of its own, so its fill, highlight and border always draw in a
 * layer the glass owns.
 *
 * Compose draws a draw modifier in the layer of the next layout modifier after it. Without
 * this boundary, glass would draw in a layer owned by whatever the caller's chain puts after
 * it. A container that adds and removes layout modifiers would then move the glass into
 * another layer without re-recording that layer. `AnimatedContent` is one: it adds
 * `clipToBounds()` while its size animates and removes it when the animation settles. The
 * glass would vanish until something else redrew that layer (FET-23).
 */
internal data object GlassBoundaryElement : ModifierNodeElement<GlassBoundaryNode>() {
    override fun create() = GlassBoundaryNode()

    override fun update(node: GlassBoundaryNode) = Unit

    override fun InspectorInfo.inspectableProperties() {
        name = "fetchGlassBoundary"
    }
}

internal class GlassBoundaryNode :
    Modifier.Node(),
    LayoutModifierNode {
    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(
        measurable: IntrinsicMeasurable,
        height: Int,
    ) = measurable.minIntrinsicWidth(height)

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(
        measurable: IntrinsicMeasurable,
        height: Int,
    ) = measurable.maxIntrinsicWidth(height)

    override fun IntrinsicMeasureScope.minIntrinsicHeight(
        measurable: IntrinsicMeasurable,
        width: Int,
    ) = measurable.minIntrinsicHeight(width)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(
        measurable: IntrinsicMeasurable,
        width: Int,
    ) = measurable.maxIntrinsicHeight(width)
}
