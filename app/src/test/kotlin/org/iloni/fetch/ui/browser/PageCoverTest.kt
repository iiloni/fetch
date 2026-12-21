package org.iloni.fetch.ui.browser

import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageCoverTest {
    private val area = Size(1080f, 2340f)

    @Test
    fun aPictureOfTheSameLayoutFitsWhateverItsScale() {
        assertTrue(pictureFits(480, 1040, area))
        assertTrue("rounded while it was scaled", pictureFits(480, 1041, area))
        assertTrue(pictureFits(1080, 2340, area))
    }

    @Test
    fun aPictureFromAnotherLayoutDoesNot() {
        assertFalse("unfolded", pictureFits(480, 520, area))
        assertFalse("rotated", pictureFits(480, 221, area))
        assertFalse(pictureFits(0, 0, area))
        assertFalse("nothing laid out yet", pictureFits(480, 1040, Size.Zero))
    }
}
