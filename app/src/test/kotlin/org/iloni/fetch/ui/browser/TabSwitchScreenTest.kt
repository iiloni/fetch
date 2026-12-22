package org.iloni.fetch.ui.browser

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ENGINE_SURFACE_TAG
import org.iloni.fetch.core.engine.RenderBackend
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.TAB_CHIP_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Switching tabs in the Expanded strip, frame by frame: a tab coming back has an empty surface
 * until the engine draws in it ([FakeEngineSession.emptySurface]), which must never be seen.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w1280dp-h800dp")
class TabSwitchScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)

    @After
    fun stopController() {
        scope.cancel()
    }

    @Test
    fun aLoadedTabComesInWithoutACoverOnceItsSurfaceHasDrawn() {
        show()
        val one = open("One")
        open("Two")
        compose.waitForIdle()

        select("One", emptying = one)
        repeat(10) {
            frame()
            compose.onNodeWithTag(PAGE_COVER_TAG).assertDoesNotExist()
        }
        compose.runOnUiThread { one.paintSurface() }
        repeat(20) {
            frame()
            compose.onNodeWithTag(PAGE_COVER_TAG).assertDoesNotExist()
        }
        compose.onAllNodesWithTag(ENGINE_SURFACE_TAG).assertCountEquals(1)
    }

    @Test
    fun theBarNamesTheNewTabFromItsFirstFrame() {
        show()
        val one = open("One")
        open("Two")
        compose.waitForIdle()

        select("One", emptying = one)
        frame()
        compose.onNodeWithTag(ADDRESS_TAG).assertTextContains("one.example", substring = true)
    }

    @Test
    fun aSurfaceThatTakesTooLongIsCoveredByTheTabsPicture() {
        show()
        val one = open("One")
        one.thumbnail = Bitmap.createBitmap(480, 300, Bitmap.Config.ARGB_8888)
        open("Two")
        compose.waitForIdle()

        select("One", emptying = one)
        // Not before the hold is over: a loaded page is worth the wait.
        repeat(12) {
            frame()
            compose.onNodeWithTag(PAGE_COVER_TAG).assertDoesNotExist()
        }
        compose.mainClock.advanceTimeBy(PageStack.HOLD_MS)
        compose.onNodeWithTag(PAGE_COVER_TAG).assertIsDisplayed()
        // However slow the surface is, it is not seen empty.
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNodeWithTag(PAGE_COVER_TAG).assertIsDisplayed()

        compose.runOnUiThread { one.paintSurface() }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag(PAGE_COVER_TAG).assertDoesNotExist()
    }

    @Test
    fun theNewTabPageIsThereFromTheFirstFrame() {
        show()
        compose.runOnIdle { controller.openTab() }
        open("One")
        compose.waitForIdle()

        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            controller.selectTab(
                controller.tabs.value.normalTabs
                    .first { it.isBlank }
                    .id,
            )
        }
        frame()
        compose.onNodeWithTag(NEW_TAB_TAG).assertExists()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag(NEW_TAB_TAG).assertIsDisplayed()
    }

    @Test
    fun aNewTabPageOnItsWayOutTakesNoTaps() {
        show()
        compose.runOnIdle { controller.openTab() }
        val one = open("One")
        compose.runOnIdle {
            controller.selectTab(
                controller.tabs.value.normalTabs
                    .first { it.isBlank }
                    .id,
            )
        }
        compose.waitForIdle()
        val add =
            compose
                .onNodeWithTag(ADD_SHORTCUT_TAG)
                .fetchSemanticsNode()
                .boundsInRoot.center

        select("One", emptying = one)
        frame()
        compose.onNodeWithTag(NEW_TAB_TAG).assertDoesNotExist()
        compose.onRoot().performTouchInput { click(Offset(add.x, add.y)) }
        frame()
        compose.onNodeWithTag(SHORTCUT_DIALOG_TAG).assertDoesNotExist()
        compose.runOnUiThread { one.paintSurface() }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag(NEW_TAB_TAG).assertDoesNotExist()
        compose.onNodeWithTag(ENGINE_SURFACE_TAG).assertExists()
    }

    @Test
    fun quickTapsAcrossTheStripEndOnTheLastTabAlone() {
        show()
        val sessions = listOf("One", "Two", "Three", "Four").associateWith(::open)
        compose.waitForIdle()

        for (title in listOf("One", "Two", "Three", "One", "Three", "Two")) {
            select(title, emptying = sessions.getValue(title))
            frame()
            compose.onNodeWithTag(PAGE_COVER_TAG).assertDoesNotExist()
        }
        compose.runOnUiThread { sessions.getValue("Two").paintSurface() }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag(ADDRESS_TAG).assertTextContains("two.example", substring = true)
        compose.onNodeWithTag(PAGE_COVER_TAG).assertDoesNotExist()
        compose.onAllNodesWithTag(ENGINE_SURFACE_TAG).assertCountEquals(1)
        assertEquals(sessions["Two"], controller.session.value)
    }

    @Test
    fun aSurfaceViewCannotBeHeldSoTheNewPageIsCoveredInstead() {
        show(renderBackend = RenderBackend.SurfaceView)
        val one = open("One")
        open("Two")
        compose.waitForIdle()

        select("One", emptying = one)
        frame()
        compose.onNodeWithTag(PAGE_COVER_TAG).assertIsDisplayed()
        compose.runOnUiThread { one.paintSurface() }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag(PAGE_COVER_TAG).assertDoesNotExist()
    }

    private fun show(renderBackend: RenderBackend = RenderBackend.Default) {
        compose.setContent {
            FetchTheme(reducedMotion = false) {
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(),
                    window = WindowGeometry(widthDp = 1280f, heightDp = 800f),
                    renderBackend = renderBackend,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                )
            }
        }
    }

    private fun open(title: String): FakeEngineSession {
        lateinit var session: FakeEngineSession
        compose.runOnIdle {
            controller.openTab("https://${title.lowercase()}.example/")
            session = engine.session
            session.finishLoading(title = title)
        }
        return session
    }

    /** Taps [title]'s chip, whose page then needs a new surface; time stands still from here. */
    private fun select(
        title: String,
        emptying: FakeEngineSession,
    ) {
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { emptying.emptySurface() }
        compose.onNode(hasText(title) and hasTestTag(TAB_CHIP_TAG)).performClick()
    }

    private fun frame() = compose.mainClock.advanceTimeByFrame()
}
