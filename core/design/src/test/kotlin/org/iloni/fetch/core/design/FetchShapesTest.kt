package org.iloni.fetch.core.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FetchShapesTest {
    private val radii = FetchRadii()
    private val spacing = FetchSpacing()
    private val shapes = FetchShapes()

    @Test
    fun theScaleMatchesTheDesign() {
        assertEquals(22.dp, radii.pill)
        assertEquals(18.dp, radii.pillInner)
        assertEquals(16.dp, radii.pillInnerSmall)
        assertEquals(16.dp, radii.sheet)
        assertEquals(16.dp, radii.card)
        assertEquals(12.dp, radii.control)
        assertEquals(24.dp, radii.dialog)
        assertEquals(48.dp, spacing.touchTarget)
    }

    @Test
    fun controlsInsideThePillAreConcentric() {
        assertEquals(radii.pillInner, FetchRadii.concentric(radii.pill, spacing.pillInset))
        assertEquals(radii.pillInnerSmall, FetchRadii.concentric(radii.pill, spacing.pillInsetWide))
        assertEquals(0.dp, FetchRadii.concentric(8.dp, 12.dp))
    }

    @Test
    fun aPillAtTheFootOfASheetIsConcentricWithIt() {
        assertEquals(radii.pill, FetchRadii.concentric(radii.dockedSheet, spacing.sm))
        assertEquals(RoundedCornerShape(radii.dockedSheet), shapes.dockedSheet)
    }

    @Test
    fun theTabBadgeIsARoundedSquareConcentricWithItsButton() {
        val badge = 24.dp
        assertEquals(radii.pillBadge, FetchRadii.concentric(radii.pillInner, (spacing.touchTarget - badge) / 2))
        // Less than half its side: a rounded square, never a circle.
        assertTrue(radii.pillBadge < badge / 2)
        assertEquals(RoundedCornerShape(radii.pillBadge), shapes.pillBadge)
    }

    @Test
    fun controlsInsideThePillAreFullTouchTargets() {
        assertTrue(spacing.pillHeight - spacing.pillInset * 2 >= spacing.touchTarget)
    }

    @Test
    fun shapesUseTheirRadii() {
        assertEquals(RoundedCornerShape(22.dp), shapes.pill)
        assertEquals(RoundedCornerShape(18.dp), shapes.pillInner)
        assertEquals(RoundedCornerShape(24.dp), shapes.dialog)
        val material = shapes.toMaterialShapes()
        assertEquals(shapes.control, material.small)
        assertEquals(shapes.card, material.medium)
        assertEquals(shapes.pill, material.large)
        assertEquals(shapes.dialog, material.extraLarge)
    }
}
