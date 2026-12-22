package org.iloni.fetch.ui.split

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.TAB_CHIP_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_NEW_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** What is on screen between letting a tab go over a side and its page standing there. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp")
class SplitLandingTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private var ink = Color.Unspecified

    @After
    fun stopController() {
        scope.cancel()
    }

    /** Drops the first of two tabs on the right, its page drawn already if [painted], and stops the clock there. */
    private fun drop(painted: Boolean) {
        compose.setContent {
            FetchTheme {
                ink = FetchTheme.colors.content
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(),
                    window = WindowGeometry(widthDp = 1280f, heightDp = 800f),
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                    downloads = testDownloadManager(scope),
                )
            }
        }
        compose.runOnIdle {
            for (title in listOf("One", "Two")) {
                controller.openTab("https://${title.lowercase()}.example/")
                engine.session.finishLoading(title = title)
            }
            controller.tabs.value.tabs
                .filter { it.title.isEmpty() }
                .forEach { controller.closeTab(it.id) }
            if (!painted) engine.sessions.first { it.state.value.title == "One" }.emptySurface()
        }
        compose.waitForIdle()
        val chip = compose.onNode(CHIP)
        val from = chip.fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val to = Offset(root.width * 0.92f, root.height * 0.4f)
        chip.performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(STEPS) { moveBy((to - from.center) / STEPS.toFloat()) }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onRoot().performTouchInput { up() }
    }

    private fun cardIsUp() =
        compose.onAllNodes(hasTestTag(LIFTED_TAB_TAG), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun shots() =
        listOf(CHIP, hasTestTag(ADDRESS_TAG), hasTestTag(TAB_STRIP_NEW_TAG)).map {
            compose.onNode(it, useUnmergedTree = it != CHIP).captureToImage().toPixelMap()
        }

    private fun PixelMap.isInk(
        x: Int,
        y: Int,
    ): Boolean {
        val at = this[x, y]
        return maxOf(abs(at.red - ink.red), abs(at.green - ink.green), abs(at.blue - ink.blue)) < 0.15f
    }

    @Test
    fun theBarIsWholeWhileTheCardLands() {
        drop(painted = false)
        compose.mainClock.advanceTimeBy(500)
        assertTrue("the page has not drawn, so the card is still there", cardIsUp())
        val during = shots()

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertFalse(cardIsUp())
        shots().zip(during).forEachIndexed { index, (after, then) ->
            assertEquals("the bar does not move", after.width to after.height, then.width to then.height)
            var drawn = 0
            var covered = 0
            for (x in 0 until after.width) {
                for (y in 0 until after.height) {
                    if (!after.isInk(x, y)) continue
                    drawn++
                    if (!then.isInk(x, y)) covered++
                }
            }
            assertTrue("something is written there: $index", drawn > 20)
            assertTrue("covered or missing in $index: $covered of $drawn", covered < drawn / 20)
        }
    }

    @Test
    fun theCardMakesWayAsSoonAsItIsInPlace() {
        drop(painted = true)
        compose.mainClock.advanceTimeBy(100)
        assertTrue(cardIsUp())
        compose.mainClock.advanceTimeBy(450)
        assertFalse("still there over a page that has drawn", cardIsUp())
    }

    private companion object {
        val CHIP = hasText("One") and hasTestTag(TAB_CHIP_TAG)
        const val STEPS = 8
    }
}
