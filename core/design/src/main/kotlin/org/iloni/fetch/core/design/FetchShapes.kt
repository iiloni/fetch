package org.iloni.fetch.core.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Corner radii. Nested corners are concentric, as in Catch's dock and sheets: a control
 * inset by `d` inside a container keeps the same center of curvature when its radius is the
 * container's minus `d` ([concentric]), so the gap between the two curves stays even.
 */
@Immutable
data class FetchRadii(
    /** The floating pill and the tab strip. */
    val pill: Dp = 22.dp,
    /** A control inset [FetchSpacing.pillInset] inside the pill. */
    val pillInner: Dp = 18.dp,
    /** A smaller control inset [FetchSpacing.pillInsetWide] inside the pill. */
    val pillInnerSmall: Dp = 16.dp,
    /**
     * A 24 dp badge centered in a [pillInner] control (the tab count): inset 12 dp in a 48 dp
     * button, so concentric with it, a rounded square rather than a circle.
     */
    val pillBadge: Dp = 6.dp,
    /** Sheets, menus and popovers. */
    val sheet: Dp = 16.dp,
    /** A sheet with a [pill] inset [FetchSpacing.sm] at its foot, and concentric with it. */
    val dockedSheet: Dp = 30.dp,
    /** Tab cards and shortcut tiles. */
    val card: Dp = 16.dp,
    /** Buttons, fields and chips outside the pill. */
    val control: Dp = 12.dp,
    /** Dialogs. */
    val dialog: Dp = 24.dp,
) {
    companion object {
        /** The radius of a shape inset by [inset] inside one with radius [outer]. */
        fun concentric(
            outer: Dp,
            inset: Dp,
        ): Dp = (outer - inset).coerceAtLeast(0.dp)
    }
}

/** The shapes built from [FetchRadii], ready for `clip`, `background` and glass. */
@Immutable
data class FetchShapes(
    val radii: FetchRadii = FetchRadii(),
) {
    val pill = RoundedCornerShape(radii.pill)
    val pillInner = RoundedCornerShape(radii.pillInner)
    val pillInnerSmall = RoundedCornerShape(radii.pillInnerSmall)
    val pillBadge = RoundedCornerShape(radii.pillBadge)
    val sheet = RoundedCornerShape(radii.sheet)
    val dockedSheet = RoundedCornerShape(radii.dockedSheet)
    val card = RoundedCornerShape(radii.card)
    val control = RoundedCornerShape(radii.control)
    val dialog = RoundedCornerShape(radii.dialog)

    /** The same radii mapped onto Material 3's shape scale, for Material components. */
    fun toMaterialShapes(): Shapes =
        Shapes(
            extraSmall = RoundedCornerShape(FetchRadii.concentric(radii.control, 4.dp)),
            small = control,
            medium = card,
            large = pill,
            extraLarge = dialog,
        )
}

/** Spacing and sizing on a 4 dp grid. */
@Immutable
data class FetchSpacing(
    val xxs: Dp = 2.dp,
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
    /** The smallest size of anything tappable. */
    val touchTarget: Dp = 48.dp,
    /** The floating pill's height: a touch target plus the inset around its controls. */
    val pillHeight: Dp = 56.dp,
    /** Gap between the pill's edge and the controls inside it. */
    val pillInset: Dp = 4.dp,
    /** The wider gap around the pill's smaller controls. */
    val pillInsetWide: Dp = 6.dp,
    /** Gap between the floating pill and the screen edges. */
    val pillMargin: Dp = 12.dp,
    /** Horizontal gutter for content on phones. */
    val gutter: Dp = 16.dp,
)
