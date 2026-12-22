package org.iloni.fetch.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.tabs.TabCard
import org.iloni.fetch.ui.tabs.TabPictures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * What the wave of blur makes of two striped pages, a red one and the blue one to its right.
 * Rendered through Android's hardware pipeline, which runs the wave's shader.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageWaveTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var stack: PageStack

    @Before
    fun hardwareRendering() {
        System.setProperty(PIXEL_COPY, "hardware")
    }

    @After
    fun defaultRendering() {
        System.clearProperty(PIXEL_COPY)
    }

    @Test
    fun eachPageIsSharpOnItsOwnSideAndTheyMeetInABlur() {
        val pixels = swiped(by = 0.5f)
        val middle = pixels.height / 2
        assertTrue("the page leaving, sharp: ${pixels.contrastAt(EDGE)}", pixels.contrastAt(EDGE) > 0.95f)
        assertTrue("the next one, sharp", pixels.contrastAt(pixels.width - EDGE) > 0.95f)
        assertTrue("blurred between: ${pixels.contrastAt(middle)}", pixels.contrastAt(pixels.width / 2) < 0.3f)
        assertTrue(pixels[EDGE, middle].red > pixels[EDGE, middle].blue)
        assertTrue(pixels[pixels.width - EDGE, middle].blue > pixels[pixels.width - EDGE, middle].red)
    }

    @Test
    fun theWaveComesInFromTheEdgeTheNextPageComesFrom() {
        val pixels = swiped(by = 0.25f)
        assertTrue("not reached yet", pixels.contrastAt(pixels.width / 3) > 0.95f)
        assertTrue("under way", pixels.contrastAt(pixels.width - EDGE) < 0.8f)
    }

    @Test
    fun aPageInPlaceIsLeftAlone() {
        val pixels = swiped(by = 0f)
        for (x in EDGE until pixels.width step 20) assertEquals("at $x", 1f, pixels.contrastAt(x), 0.02f)
    }

    /** Between the lightest and the darkest of a column's stripes: 1 when sharp, 0 when blurred away. */
    private fun PixelMap.contrastAt(x: Int): Float {
        val greens = (height / 4 until height * 3 / 4).map { this[x, it].green }
        return greens.max() - greens.min()
    }

    private fun swiped(by: Float): PixelMap {
        compose.setContent {
            FetchTheme {
                val scope = rememberCoroutineScope()
                stack = androidx.compose.runtime.remember { PageStack(scope) }
                stack.show(PageContent("red", null, isPrivate = false, showsNewTabPage = false, opening = false), false)
                Box(
                    Modifier
                        .size(300.dp, 200.dp)
                        .testTag(TAG)
                        .background(Color.Black)
                        .pageWave(stack, enabled = true),
                ) {
                    Box(Modifier.fillMaxSize().stripes(Color.Blue))
                    Box(Modifier.fillMaxSize().wavedPage(stack, slot = 0).stripes(Color.Red))
                }
            }
        }
        compose.runOnIdle {
            stack.slide.measure(width = 1_000f, gap = 0f)
            if (by > 0f) stack.drag(-by * 1_000f, left = null, right = blue, NoPictures)
        }
        compose.waitForIdle()
        return compose.onNodeWithTag(TAG).captureToImage().toPixelMap()
    }

    private fun Modifier.stripes(color: Color) =
        drawBehind {
            drawRect(color)
            for (y in 0 until size.height.toInt() step 2 * STRIPE) {
                drawRect(Color.White, Offset(0f, y.toFloat()), Size(size.width, STRIPE.toFloat()))
            }
        }

    private val blue =
        PageNeighbor(
            tabId = "blue",
            isPrivate = false,
            showsNewTabPage = false,
            card = TabCard("blue", title = "Blue", host = "blue.example", isActive = false),
            topColor = null,
        )

    private object NoPictures : TabPictures {
        override val changes = kotlinx.coroutines.flow.MutableStateFlow(0L)

        override suspend fun load(tabId: String) = null
    }

    private companion object {
        const val TAG = "pages"
        const val STRIPE = 4
        const val EDGE = 5
        const val PIXEL_COPY = "robolectric.pixelCopyRenderMode"
    }
}
