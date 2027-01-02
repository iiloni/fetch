package org.iloni.fetch.ui.browser

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** What a page's cover looks like while there is a page to wait for: its picture blurred, under a loader. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageLoaderTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val picture = stripes()
    private var cover by mutableStateOf(loading(picture))
    private var speaks by mutableStateOf(true)
    private val looks = PageCoverLooks()

    private fun show(
        first: PageCoverState,
        reducedMotion: Boolean = false,
    ) {
        cover = first
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FetchTheme(darkTheme = false, reducedMotion = reducedMotion) {
                PageCover(
                    cover = cover,
                    isPrivate = false,
                    modifier = Modifier.size(SIDE.dp).testTag(AREA),
                    looks = looks,
                    speaks = speaks,
                )
            }
        }
        advance(FRAMES_MS)
    }

    private fun advance(ms: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun become(next: PageCoverState) = compose.runOnUiThread { cover = next }

    private fun loader() = compose.onNodeWithTag(PAGE_LOADER_TAG)

    /** The difference between the lightest and the darkest of what [image] shows along its top. */
    private fun contrast(image: ImageBitmap): Float {
        val pixels = image.toPixelMap()
        val reds = (0 until pixels.width).map { pixels[it, pixels.height / 8].red }
        return reds.max() - reds.min()
    }

    private fun contrast() = contrast(compose.onNodeWithTag(AREA).captureToImage())

    @Test
    fun nothingOnABlurredPictureCanBeToldApart() {
        assertTrue(contrast(picture) > 0.9f)
        val blurred = picture.blurred()
        assertTrue("${contrast(blurred)}", contrast(blurred) < 0.15f)
        // What is left is a slope, without a line in it.
        val pixels = blurred.toPixelMap()
        val steps = (1 until pixels.width).map { abs(pixels[it, 9].red - pixels[it - 1, 9].red) }
        assertTrue("${steps.max()}", steps.max() < 0.02f)
        assertTrue("small: ${blurred.width}", blurred.width < picture.width)
    }

    @Test
    fun anEvenPictureKeepsItsColorUpToItsEdges() {
        val even = Bitmap.createBitmap(480, 960, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) }
        val pixels = even.asImageBitmap().blurred().toPixelMap()
        for ((x, y) in listOf(0 to 0, pixels.width - 1 to pixels.height - 1, pixels.width / 2 to 0)) {
            assertEquals(Color(0xFF336699), pixels[x, y])
        }
    }

    @Test
    fun aPageThatHasToLoadIsBlurredAtOnceAndSoonHasALoader() {
        show(loading(picture))
        advance(LOADER_DELAY_MS / 2)
        assertTrue("${contrast()}", contrast() < 0.15f)
        loader().assertDoesNotExist()
        advance(LOADER_DELAY_MS)
        loader().assertExists().assertContentDescriptionEquals("Loading page")
        loader().assert(POLITE)
    }

    @Test
    fun aPageThatIsOnlyAMomentAwayStaysSharp() {
        show(loading(picture).copy(isBrief = true))
        advance(BRIEF_MS * 3 / 4)
        assertTrue("${contrast()}", contrast() > 0.8f)
        loader().assertDoesNotExist()
        // And is blurred after all if the moment turns out to be a long one.
        advance(BRIEF_MS * 2)
        assertTrue("${contrast()}", contrast() < 0.15f)
        loader().assertExists()
    }

    @Test
    fun aPageThatHasPaintedStaysBlurredWhileItsSurfaceIsBehind() {
        show(loading(picture))
        advance(LOADER_DELAY_MS * 2)
        become(loading(picture).copy(isBrief = true))
        advance(FRAMES_MS)
        assertTrue("${contrast()}", contrast() < 0.15f)
        loader().assertExists()
    }

    @Test
    fun withoutAPictureThereIsTheLoaderAlone() {
        show(loading(null))
        advance(LOADER_DELAY_MS * 2)
        loader().assertExists()
        assertEquals(0f, contrast(), 0.01f)
    }

    @Test
    fun aCoverThatStaysWithNothingToWaitForLosesItsLoader() {
        show(loading(null))
        advance(LOADER_DELAY_MS * 2)
        become(loading(null).copy(isLoading = false))
        advance(SETTLED_MS)
        loader().assertDoesNotExist()
        compose.onNodeWithTag(PAGE_COVER_TAG).assertExists()
    }

    @Test
    fun withReducedMotionTheLoaderStandsStill() {
        show(loading(picture), reducedMotion = true)
        advance(LOADER_DELAY_MS * 2)
        val before = loader().captureToImage().toPixelMap()
        advance(TURNED_MS)
        val after = loader().captureToImage().toPixelMap()
        assertTrue(before.buffer.contentEquals(after.buffer))
    }

    @Test
    fun otherwiseItTurns() {
        show(loading(picture))
        advance(SETTLED_MS)
        val before = loader().captureToImage().toPixelMap()
        advance(TURNED_MS)
        val after = loader().captureToImage().toPixelMap()
        assertTrue(!before.buffer.contentEquals(after.buffer))
    }

    @Test
    fun aPageBesideTheFocusedOneDoesNotSpeakUp() {
        speaks = false
        show(loading(picture))
        advance(LOADER_DELAY_MS * 2)
        loader().assertExists().assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
    }

    @Test
    fun theSwitchersPictureIsAsBlurredAsTheCoverWhereTheyMeetAndSharpAsACard() {
        var fraction by mutableFloatStateOf(0f)
        cover = loading(picture)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FetchTheme(darkTheme = false) {
                PageCover(cover, isPrivate = false, modifier = Modifier.size(SIDE.dp), looks = looks)
                Box(
                    Modifier.size(SIDE.dp).testTag(AREA).drawBehind {
                        drawPagePicture(picture)
                        looks["a"]?.run { drawOnHero(fraction, hasLoader = true) }
                    },
                )
            }
        }
        advance(SETTLED_MS)
        assertTrue("at the page: ${contrast()}", contrast() < 0.15f)
        compose.runOnUiThread { fraction = 0.5f }
        advance(FRAMES_MS)
        assertTrue("on the way: ${contrast()}", contrast() in 0.3f..0.7f)
        compose.runOnUiThread { fraction = 1f }
        advance(FRAMES_MS)
        assertTrue("at the card: ${contrast()}", contrast() > 0.9f)
        // Once the page is there, the picture meets that, and not its blur.
        compose.runOnUiThread { fraction = 0f }
        become(loading(picture).copy(visible = false, isLoading = false))
        advance(SETTLED_MS)
        assertTrue("over the page: ${contrast()}", contrast() > 0.9f)
    }

    private companion object {
        const val AREA = "area"
        const val SIDE = 240
        const val FRAMES_MS = 32L
        const val SETTLED_MS = 1_000L
        const val TURNED_MS = 272L
        val POLITE = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

        fun loading(picture: ImageBitmap?) =
            PageCoverState(
                tabId = "a",
                visible = true,
                picture = picture,
                blurred = picture?.blurred(),
                isLoading = true,
                isBrief = false,
                isSettled = true,
            )

        /** Black on white, as far apart as the lines of a text. */
        fun stripes(): ImageBitmap {
            val pixels = IntArray(480 * 480) { if (it % 480 / 8 % 2 == 0) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
            return Bitmap.createBitmap(pixels, 480, 480, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
    }
}
