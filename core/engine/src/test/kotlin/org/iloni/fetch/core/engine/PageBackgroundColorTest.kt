package org.iloni.fetch.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageBackgroundColorTest {
    @Test
    fun textOverABackgroundGivesTheBackground() {
        // A dark header with white lettering and a grey antialiased edge along each stroke.
        val pixels = edge(HEADER to 70, WHITE to 20, opaque(0x8A8A8A) to 10)
        assertEquals(hex(HEADER), hex(pageBackgroundColor(pixels)))
    }

    @Test
    fun nearbyShadesCountAsOneBackground() {
        // A gradient or noise a few shades wide is still one background, averaged.
        val pixels = edge(opaque(0x101010) to 25, opaque(0x141414) to 25, WHITE to 30, opaque(0xFF0000) to 20)
        assertEquals(hex(opaque(0x121212)), hex(pageBackgroundColor(pixels)))
    }

    @Test
    fun theLargerOfTwoBackgroundsWins() {
        val pixels = edge(opaque(0x2050A0) to 60, opaque(0xF0F0F0) to 40)
        assertEquals(hex(opaque(0x2050A0)), hex(pageBackgroundColor(pixels)))
    }

    @Test
    fun aBusyImageWithoutABackgroundBlendsIntoItsAverage() {
        // Four colors, none a third of the edge: no background stands out.
        val pixels =
            edge(opaque(0x000000) to 25, opaque(0x404040) to 25, opaque(0x808080) to 25, opaque(0xC0C0C0) to 25)
        assertEquals(hex(opaque(0x606060)), hex(pageBackgroundColor(pixels)))
    }

    @Test
    fun pixelsThePageHasNotPaintedAreIgnored() {
        val pixels = edge(0x00000000 to 80, opaque(0xFAFAFA) to 20)
        assertEquals(hex(opaque(0xFAFAFA)), hex(pageBackgroundColor(pixels)))
    }

    @Test
    fun nothingPaintedHasNoColor() {
        assertNull(pageBackgroundColor(edge(0x00000000 to 100)))
        assertNull(pageBackgroundColor(IntArray(0)))
    }

    @Test
    fun aWideButtonIsNotThePagesBackground() {
        // A blue button fills three quarters of every row, on cream that reaches the sides.
        val cream = opaque(0xFDF0BE)
        val row = List(12) { cream } + List(72) { opaque(0x007AFF) } + List(12) { cream }
        val pixels = List(8) { row }.flatten().toIntArray()
        assertEquals(hex(opaque(0x007AFF)), hex(pageBackgroundColor(pixels)))
        assertEquals(hex(cream), hex(pageSideColor(pixels, width = 96)))
    }

    @Test
    fun aHeaderThatReachesTheSidesIsTheBackgroundThere() {
        val row = List(4) { HEADER } + List(4) { WHITE } + List(88) { HEADER }
        assertEquals(hex(HEADER), hex(pageSideColor(List(8) { row }.flatten().toIntArray(), width = 96)))
        assertNull(pageSideColor(IntArray(96 * 8), width = 96))
    }

    private fun edge(vararg shares: Pair<Int, Int>): IntArray =
        shares
            .flatMap { (color, count) ->
                List(count) {
                    color
                }
            }.toIntArray()

    private fun opaque(rgb: Int): Int = (0xFF shl 24) or rgb

    private fun hex(color: Int?): String? = color?.let { "#%08X".format(it) }

    private companion object {
        val HEADER = (0xFF shl 24) or 0x1F1B16
        val WHITE = (0xFF shl 24) or 0xFFFFFF
    }
}
