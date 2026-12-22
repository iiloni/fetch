package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** How the overflow menu comes out of its button and goes back into it, frame by frame. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class OverflowMenuMotionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository()

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(
        window: WindowGeometry = PHONE,
        side: UrlPillSide = UrlPillSide.Right,
        reducedMotion: Boolean = false,
    ) {
        settings.current.value = BrowserSettings(urlPillSide = side)
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = window,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                )
            }
        }
        compose.runOnIdle {
            controller.openSession().loadUrl("https://example.com/")
            engine.session.finishLoading(title = "Example")
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun bounds(tag: String): Rect =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun frames(count: Int) = repeat(count) { compose.mainClock.advanceTimeByFrame() }

    private fun openMenu() {
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        frames(OPENING)
    }

    private fun tap(
        at: Offset,
        times: Int = 1,
    ) = compose.onRoot().performTouchInput { repeat(times) { click(at) } }

    // Where it comes from

    @Test
    fun onAPhoneItGrowsOutOfTheButton() {
        show()
        assertGrowsOutOfTheButton()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun besideTheStripItGrowsOutOfTheButtonOnTheRight() {
        show(TABLET)
        assertGrowsOutOfTheButton()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun besideTheStripItGrowsOutOfTheButtonOnTheLeft() {
        show(TABLET, UrlPillSide.Left)
        assertGrowsOutOfTheButton()
    }

    @Test
    @Config(qualifiers = "w840dp-h1100dp")
    fun aMenuWiderThanItsPillStillGrowsOutOfTheButton() {
        show(WindowGeometry(widthDp = 840f, heightDp = 1100f), UrlPillSide.Left)
        assertGrowsOutOfTheButton()
        // Kept in the window, the menu reaches past the button here.
        assertTrue(bounds(MENU_TAG).right > bounds(BAR_TAG).right)
    }

    private fun assertGrowsOutOfTheButton() {
        val button = bounds(MENU_BUTTON_TAG).center.x
        openMenu()
        val growing = bounds(MENU_TAG)
        frames(SETTLED)
        val rest = bounds(MENU_TAG)

        assertTrue("smaller at first: $growing, then $rest", growing.width < rest.width * 0.99f)
        assertTrue("rises from the bar", growing.bottom > rest.bottom && growing.bottom < bounds(BAR_TAG).top)
        assertTrue(button in rest.left..rest.right)
        // The point over the button is the one that stays put.
        val along = (button - rest.left) / rest.width
        assertEquals(button, growing.left + growing.width * along, 1.5f)
    }

    // Closing

    @Test
    fun aHurriedSecondTapOnARowDoesNothing() {
        show()
        openMenu()
        frames(SETTLED)
        val row = bounds(MENU_NEW_TAB_TAG).center
        val before = controller.tabs.value.tabs.size

        // A quick double tap, then another on the menu as it goes.
        tap(row, times = 2)
        frames(2)
        compose.onNodeWithTag(MENU_TAG).assertExists()
        tap(row)
        frames(1)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        assertEquals(before + 1, controller.tabs.value.tabs.size)
        compose.onNodeWithTag(MENU_TAG).assertDoesNotExist()
    }

    @Test
    fun aHurriedSecondTapOnAnIconDoesNothing() {
        show()
        openMenu()
        frames(SETTLED)
        val reload = bounds(MENU_RELOAD_TAG).center
        // Twice before the menu can draw itself closed, then again on it as it goes.
        val click =
            compose
                .onNodeWithTag(MENU_RELOAD_TAG)
                .fetchSemanticsNode()
                .config[SemanticsActions.OnClick]
                .action!!
        compose.runOnUiThread { repeat(2) { click() } }
        frames(2)
        tap(reload)
        frames(SETTLED)
        assertEquals(1, engine.session.reloads)
        compose.onNodeWithTag(MENU_TAG).assertDoesNotExist()
    }

    @Test
    fun aTapOutsideFadesItOutInPlaceWithNothingLeftToTap() {
        show()
        openMenu()
        frames(SETTLED)
        val rest = bounds(MENU_TAG)
        tap(Offset(rest.left / 2, rest.top / 2))
        frames(3)

        val leaving = bounds(MENU_TAG)
        assertTrue("shrinks back: $leaving from $rest", leaving.width < rest.width)
        // Its rows are gone for accessibility, which reads this tree.
        compose.onNodeWithTag(MENU_NEW_TAB_TAG).assertDoesNotExist()
        frames(SETTLED)
        compose.onNodeWithTag(MENU_TAG).assertDoesNotExist()
    }

    @Test
    fun itKeepsItsPlaceAndRowsWhileWhatItDidChangesTheScreen() {
        show(reducedMotion = true)
        openMenu()
        frames(SETTLED)
        val rest = bounds(MENU_TAG)
        // Private browsing adds a row to the menu, and the pill goes off to edit an address.
        tap(bounds(MENU_NEW_PRIVATE_TAB_TAG).center)
        repeat(4) {
            frames(1)
            assertEquals(rest, bounds(MENU_TAG))
        }
    }

    @Test
    fun theButtonOpensItAgainWhileItIsStillClosing() {
        show()
        openMenu()
        frames(SETTLED)
        val rest = bounds(MENU_TAG)
        tap(Offset(rest.left / 2, rest.top / 2))
        frames(3)
        tap(bounds(MENU_BUTTON_TAG).center)
        frames(SETTLED)
        assertEquals(rest, bounds(MENU_TAG))
        compose.onNodeWithTag(MENU_NEW_TAB_TAG).assertExists()
    }

    // Reduced motion

    @Test
    fun withReducedMotionItNeverMoves() {
        show(reducedMotion = true)
        openMenu()
        val first = bounds(MENU_TAG)
        frames(SETTLED)
        assertEquals(bounds(MENU_TAG), first)

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        frames(3)
        assertEquals(first, bounds(MENU_TAG))
        frames(SETTLED)
        compose.onNodeWithTag(MENU_TAG).assertDoesNotExist()
    }

    private companion object {
        /** A few frames in: the menu is laid out and on its way. */
        const val OPENING = 4
        const val SETTLED = 60
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
    }
}
