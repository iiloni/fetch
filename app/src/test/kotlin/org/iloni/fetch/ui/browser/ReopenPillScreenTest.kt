package org.iloni.fetch.ui.browser

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.NAV_PILL_TAG
import org.iloni.fetch.ui.bar.REOPEN_PILL_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.barButtonTag
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.peek.PEEK_MENU_TAG
import org.iloni.fetch.ui.tabs.TAB_DONE_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The pill that offers a closed tab (where it stands, when it goes, what a tap does), and the menu's way to it. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class ReopenPillScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private var window by mutableStateOf(PHONE)
    private var covered by mutableStateOf(false)
    private var pictureInPicture by mutableStateOf(false)

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(
        geometry: WindowGeometry = PHONE,
        settings: BrowserSettings = BrowserSettings(),
        reducedMotion: Boolean = false,
    ) {
        window = geometry
        val repository = FakeSettingsRepository(settings)
        val shortcuts = FakeShortcutRepository()
        val library = fakeLibrary()
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                BrowserScreen(
                    controller = controller,
                    settings = repository,
                    window = window,
                    shortcuts = shortcuts,
                    library = library,
                    covered = covered,
                    pictureInPicture = pictureInPicture,
                )
            }
        }
    }

    private fun open(vararg names: String) {
        for (name in names) {
            compose.runOnIdle {
                val blank =
                    controller.tabs.value.normalTabs
                        .firstOrNull { it.isBlank }
                controller.openTab("https://${name.lowercase()}.example/")
                engine.session.finishLoading(title = name)
                blank?.let { controller.closeTab(it.id) }
            }
            compose.waitForIdle()
        }
    }

    private val tabs get() = controller.tabs.value

    private fun rect(tag: String): Rect? =
        compose
            .onAllNodesWithTag(tag)
            .fetchSemanticsNodes()
            .singleOrNull()
            ?.let { Rect(it.positionInRoot, it.size.toSize()) }

    private fun isOffered() = rect(REOPEN_PILL_TAG) != null

    private fun px(dp: Int) = with(compose.density) { dp.dp.toPx() }

    /** Closes the tab on screen and lets its pill land, the clock then the test's. */
    private fun close() {
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { controller.closeTab(tabs.activeTabId!!) }
        pass(LANDING_MS)
    }

    private fun pass(millis: Long) {
        // What the test has just done reaches the screen before the time passes.
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }

    @Test
    fun itStandsBesideBackAndForwardAndATapBringsTheTabBack() {
        show()
        open("One", "Two")
        val closed = tabs.activeTabId
        close()
        val pill = rect(REOPEN_PILL_TAG)!!
        val navigation = rect(NAV_PILL_TAG)!!
        assertEquals("in line with it", navigation.center.y, pill.center.y, 1f)
        assertTrue("right after it: $navigation $pill", pill.left - navigation.right in 1f..px(16))
        assertTrue("above the bar", pill.bottom < rect(BAR_TAG)!!.top)
        assertTrue("a touch target", pill.height >= px(48))

        compose
            .onNodeWithTag(REOPEN_PILL_TAG)
            .assertHasClickAction()
            .assert(hasText("Reopen tab"))
            .assertContentDescriptionEquals("Reopen tab, Two")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .performClick()
        pass(LANDING_MS)
        assertEquals(closed, tabs.activeTabId)
        assertFalse("and it is gone", isOffered())
    }

    @Test
    fun itLeavesByItself() {
        show()
        open("One", "Two")
        close()
        pass(REOPEN_MS - LANDING_MS - 200)
        assertTrue(isOffered())
        pass(200 + LANDING_MS)
        assertFalse(isOffered())
        assertNull(controller.reopenOffer.value)
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp")
    fun exploringByTouchLeavesTimeToReachIt() {
        val accessibility = compose.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(accessibility).setTouchExplorationEnabled(true)
        show()
        open("One", "Two")
        close()
        pass(REOPEN_MS + 1_000)
        assertTrue(isOffered())
        pass(REOPEN_EXPLORING_MS - REOPEN_MS)
        assertFalse(isOffered())
    }

    @Test
    fun severalClosedInARowComeBackOneByOneWithTimeForEach() {
        show()
        open("One", "Two", "Three")
        close()
        close()
        compose.onNodeWithTag(REOPEN_PILL_TAG).assertContentDescriptionEquals("Reopen tab, Two")
        pass(REOPEN_MS - LANDING_MS - 500)
        compose.onNodeWithTag(REOPEN_PILL_TAG).performClick()
        pass(1_000)
        compose.onNodeWithTag(REOPEN_PILL_TAG).assertContentDescriptionEquals("Reopen tab, Three").performClick()
        pass(LANDING_MS)
        assertFalse(isOffered())
        assertEquals(listOf("One", "Two", "Three"), tabs.normalTabs.map { it.title })
    }

    @Test
    fun onTheNewTabPageLeftByTheLastTabItTakesTheEdge() {
        show()
        open("One")
        val edge = rect(NAV_PILL_TAG)!!.left
        close()
        assertNull("there is nowhere to go back to", rect(NAV_PILL_TAG))
        assertEquals("in the place of Back and Forward", edge, rect(REOPEN_PILL_TAG)!!.left, 1f)
        compose.onNodeWithTag(REOPEN_PILL_TAG).performClick()
        pass(LANDING_MS)
        assertEquals(listOf("One"), tabs.normalTabs.map { it.title })
    }

    @Test
    fun withBackAndForwardOnTheBarItTakesTheirPlace() {
        val buttons = BarButtons(after = listOf(BarAction.Back, BarAction.Forward, BarAction.Tabs))
        show(settings = BrowserSettings(customBarButtons = mapOf(BarForm.Pill to buttons)))
        open("One", "Two")
        close()
        assertNull(rect(NAV_PILL_TAG))
        assertEquals(rect(BAR_TAG)!!.left, rect(REOPEN_PILL_TAG)!!.left, 1f)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun aNarrowPhoneHasRoomForIt() {
        show(WindowGeometry(widthDp = 320f, heightDp = 640f))
        open("One", "Two")
        close()
        val pill = rect(REOPEN_PILL_TAG)!!
        assertTrue("$pill", pill.right <= rect(BAR_TAG)!!.right + 1f)
        assertTrue(pill.left > rect(NAV_PILL_TAG)!!.right)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun unfoldedTheStripsCloseControlOffersItAtTheEdgeAwayFromTheUrlPill() {
        show(TABLET, BrowserSettings(urlPillSide = UrlPillSide.Left))
        open("One", "Two")
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Close Two").performClick()
        pass(LANDING_MS)
        val pill = rect(REOPEN_PILL_TAG)!!
        val navigation = rect(NAV_PILL_TAG)!!
        assertTrue("on its inner side: $pill $navigation", navigation.left - pill.right in 1f..px(16))
    }

    @Test
    fun theMenusCloseTabOffersIt() {
        show()
        open("One", "Two")
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(MENU_CLOSE_TAB_TAG).performClick()
        pass(LANDING_MS)
        assertTrue(isOffered())
    }

    private fun openMenu() {
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.waitForIdle()
    }

    @Test
    fun theMenuStillBringsItBackOnceThePillIsGone() {
        show()
        open("One", "Two", "Three")
        val two = tabs.tabs[1].id
        openMenu()
        compose.onNodeWithTag(MENU_REOPEN_TAB_TAG).assertIsNotEnabled()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.runOnUiThread {
            controller.selectTab(tabs.tabs[2].id)
            controller.closeTab(two)
        }
        compose.mainClock.advanceTimeBy(REOPEN_MS + LANDING_MS)
        compose.waitForIdle()
        assertFalse(isOffered())

        openMenu()
        compose
            .onNodeWithTag(MENU_REOPEN_TAB_TAG)
            .assertIsEnabled()
            .assertContentDescriptionEquals("Reopen closed tab, Two")
            .performClick()
        compose.waitForIdle()
        assertEquals("on screen, though it closed behind another", two, tabs.activeTabId)
        openMenu()
        compose.onNodeWithTag(MENU_REOPEN_TAB_TAG).assertIsNotEnabled()
    }

    @Test
    fun theMenuNamesNoRegularTabInPrivateBrowsing() {
        show()
        open("One", "Two")
        compose.runOnUiThread {
            controller.closeTab(tabs.activeTabId!!)
            controller.openTab("https://secret.example/", isPrivate = true)
            engine.session.finishLoading(title = "Secret")
        }
        compose.waitForIdle()
        openMenu()
        compose.onNodeWithTag(MENU_REOPEN_TAB_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MENU_CLOSE_PRIVATE_TABS_TAG).assertIsDisplayed()
        compose.onNode(hasText("Two")).assertDoesNotExist()
    }

    @Test
    fun asAButtonOfTheBarItIsInTheMenuToo() {
        val buttons = BarButtons(after = listOf(BarAction.ReopenTab, BarAction.Tabs, BarAction.Menu))
        show(settings = BrowserSettings(customBarButtons = mapOf(BarForm.Pill to buttons)))
        open("One", "Two")
        compose.onNodeWithTag(barButtonTag(BarAction.ReopenTab)).assertIsNotEnabled()
        val two = tabs.activeTabId
        compose.runOnUiThread { controller.closeTab(two!!) }
        compose.waitForIdle()
        openMenu()
        compose.onNodeWithTag(MENU_REOPEN_TAB_TAG).assertIsEnabled()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithTag(barButtonTag(BarAction.ReopenTab)).assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(two, tabs.activeTabId)
    }

    @Test
    fun typingTheSwitcherAndSettingsSendItAway() {
        show()
        open("One", "Two", "Three")
        close()
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        pass(LANDING_MS)
        assertFalse("in the switcher", isOffered())
        compose.onNodeWithTag(TAB_DONE_TAG).performClick()
        pass(LANDING_MS)
        assertTrue("back while its time lasts", isOffered())
        compose.runOnUiThread { covered = true }
        pass(LANDING_MS)
        assertFalse("under Settings", isOffered())
    }

    @Test
    fun itGoesWithTheBar() {
        show()
        open("One", "Two")
        close()
        val page = engine.sessions.first { it.state.value.title == "One" }
        for (y in listOf(200, 400)) {
            compose.runOnUiThread { page.scrollTo(y) }
            pass(LANDING_MS / 2)
        }
        assertFalse("as the page is scrolled", isOffered())
        compose.runOnUiThread { page.scrollTo(0) }
        pass(LANDING_MS)
        assertTrue(isOffered())
        compose.runOnUiThread { page.update { it.copy(isFullScreen = true) } }
        pass(LANDING_MS)
        assertFalse("in fullscreen", isOffered())
    }

    @Test
    fun pictureInPictureHasNoRoomForIt() {
        show()
        open("One", "Two")
        close()
        compose.runOnUiThread { pictureInPicture = true }
        pass(LANDING_MS)
        assertFalse(isOffered())
    }

    @Test
    fun privateBrowsingNeitherOffersItsTabsNorARegularOne() {
        show()
        open("One", "Two")
        close()
        compose.runOnUiThread { controller.openTab("https://secret.example/", isPrivate = true) }
        pass(LANDING_MS)
        assertFalse("not over a private page", isOffered())
        compose.runOnUiThread { controller.closeTab(tabs.activeTabId!!) }
        pass(LANDING_MS)
        compose.onNodeWithTag(REOPEN_PILL_TAG).assertContentDescriptionEquals("Reopen tab, Two")
    }

    // Held, for where it comes back

    private fun hold() {
        compose.onNodeWithTag(REOPEN_PILL_TAG).performTouchInput { longClick() }
        pass(LANDING_MS)
    }

    @Test
    fun heldItOffersAWindow() {
        show()
        open("One", "Two")
        val (one, two) = tabs.tabs.map { it.id }
        close()
        hold()
        val menu = rect(PEEK_MENU_TAG)!!
        assertTrue("over the pill", menu.bottom <= rect(REOPEN_PILL_TAG)!!.top)
        compose.onNodeWithTag(REOPEN_SPLIT_TAG).assertIsDisplayed()
        compose.onNodeWithTag(REOPEN_FLOAT_TAG).performClick()
        pass(LANDING_MS)
        assertEquals(two, tabs.floating?.tabId)
        assertEquals(one, tabs.stageTabId)
        assertNull("the choice is gone", rect(PEEK_MENU_TAG))
        assertFalse(isOffered())
    }

    @Test
    fun andSplitView() {
        show()
        open("One", "Two")
        val (one, two) = tabs.tabs.map { it.id }
        close()
        hold()
        compose.onNodeWithTag(REOPEN_SPLIT_TAG).performClick()
        pass(LANDING_MS)
        assertEquals(SplitPair(one, two), tabs.split)
        assertFalse(isOffered())
    }

    @Test
    fun theOfferStaysAsLongAsTheChoiceIsOpenAndALittleLonger() {
        show()
        open("One", "Two")
        close()
        hold()
        pass(REOPEN_MS * 3)
        assertTrue(isOffered())
        compose.onNodeWithTag(REOPEN_FLOAT_TAG).assertIsDisplayed()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        pass(LANDING_MS)
        assertNull(rect(PEEK_MENU_TAG))
        assertTrue("not snatched away", isOffered())
        assertEquals("nothing was chosen", listOf("One"), tabs.tabs.map { it.title })
        pass(REOPEN_MS)
        assertFalse(isOffered())
    }

    @Test
    fun theChoiceClosesOnceTheTabIsNoLongerOffered() {
        show()
        open("One", "Two")
        close()
        hold()
        compose.runOnUiThread { controller.onBackground() }
        pass(LANDING_MS)
        assertNull(rect(PEEK_MENU_TAG))
        assertFalse(isOffered())
    }

    @Test
    fun overTheNewTabPageLeftByTheLastTabHoldingOffersNothing() {
        show()
        open("One")
        close()
        compose
            .onNodeWithTag(REOPEN_PILL_TAG)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        assertEquals(emptyList<String>(), actions().map { it.label })
        hold()
        assertNull(rect(PEEK_MENU_TAG))
    }

    @Test
    @Config(qualifiers = "w411dp-h400dp")
    fun whatHasNoRoomIsNotOffered() {
        show(WindowGeometry(widthDp = 411f, heightDp = 400f))
        open("One", "Two")
        close()
        assertFalse("two pages don't fit", tabs.hasRoomForTwo)
        hold()
        compose.onNodeWithTag(REOPEN_SPLIT_TAG).assertDoesNotExist()
        assertEquals(tabs.hasRoomToFloat, rect(REOPEN_FLOAT_TAG) != null)
    }

    private fun actions() =
        compose
            .onNodeWithTag(REOPEN_PILL_TAG)
            .fetchSemanticsNode()
            .config
            .getOrElse(SemanticsActions.CustomActions) { emptyList() }

    @Test
    fun assistiveTechnologyHasBothOnThePill() {
        show()
        open("One", "Two")
        val two = tabs.activeTabId
        close()
        assertEquals(listOf("Floating window", "Split view"), actions().map { it.label })
        compose.runOnUiThread { actions().first().action() }
        pass(LANDING_MS)
        assertEquals(two, tabs.floating?.tabId)
    }

    @Test
    fun asTwoIconsBesideAWindowsPillAndAParkedPreviewItHasRoomForTheChoice() {
        show()
        open("One", "Two", "Three")
        compose.runOnUiThread {
            controller.floatTab(tabs.tabs[1].id, ScreenSide.Left)
            controller.selectTab(tabs.tabs[2].id)
            controller.peekAt("https://preview.example/")
            engine.session.finishLoading(title = "Preview")
            controller.parkPeek()
        }
        compose.waitForIdle()
        close()
        assertTrue("without its name", rect(REOPEN_PILL_TAG)!!.width < px(120))
        assertChoiceFits()
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp")
    fun thereIsRoomForTheChoiceOnAPhoneOnItsSide() {
        show(WindowGeometry(widthDp = 914f, heightDp = 411f))
        open("One", "Two")
        close()
        assertChoiceFits()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun andAtTheEdgeOfALargeScreen() {
        show(TABLET)
        open("One", "Two")
        close()
        assertChoiceFits()
    }

    private fun assertChoiceFits() {
        hold()
        val menu = rect(PEEK_MENU_TAG)!!
        val screen = compose.onRoot().fetchSemanticsNode().size
        assertTrue("$menu", menu.left >= 0f && menu.right <= screen.width && menu.top >= 0f)
        assertTrue("$menu", menu.bottom <= rect(REOPEN_PILL_TAG)!!.top)
        compose.onNodeWithTag(REOPEN_FLOAT_TAG).assertIsDisplayed()
        compose.onNodeWithTag(REOPEN_SPLIT_TAG).assertIsDisplayed()
    }

    @Test
    fun itRisesOutOfTheBarAndWithReducedMotionOnlyFades() {
        show(reducedMotion = true)
        open("One", "Two")
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { controller.closeTab(tabs.activeTabId!!) }
        val tops = mutableListOf<Float>()
        repeat(40) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            rect(REOPEN_PILL_TAG)?.let { tops += it.top }
        }
        assertNotNull(tops.firstOrNull())
        assertEquals("it never moves", 1, tops.distinct().size)
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)

        /** Longer than its spring takes. */
        const val LANDING_MS = 800L
    }
}
