package org.iloni.fetch.ui.browser

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PageCoverTest {
    private val area = Size(1080f, 2340f)

    private fun picture(
        width: Int,
        height: Int,
    ) = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).asImageBitmap()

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

    @Test
    fun theUpperPartOfAWholePageStandsInForItInAPane() {
        val pane = Size(1060f, 1100f)
        val whole = picture(480, 1040)
        assertFalse(whole.fits(pane, whole = Size.Zero))
        assertTrue(whole.fits(pane, whole = area))
        assertTrue("and one of the pane itself", picture(480, 498).fits(pane, whole = area))
        assertFalse("rotated", picture(480, 221).fits(pane, whole = area))
    }
}
