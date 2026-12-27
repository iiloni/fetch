package org.iloni.fetch.ui.browser

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.appicon.AppIcons
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ENGINE_SURFACE_TAG
import org.iloni.fetch.core.engine.PageHold
import org.iloni.fetch.core.engine.PageLink
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.BackGestures
import org.iloni.fetch.testing.FakeLauncherEntries
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.LayoutTierPolicy
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.floating.FLOATING_ROW_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.peek.LINK_MENU_TAG
import org.iloni.fetch.ui.peek.LINK_PEEK_TAG
import org.iloni.fetch.ui.peek.PEEK_WINDOW_TAG
import org.iloni.fetch.ui.settings.AboutInfo
import org.iloni.fetch.ui.settings.SETTINGS_PAGE_SELECTOR_TAG
import org.iloni.fetch.ui.settings.SETTINGS_PICKER_TAG
import org.iloni.fetch.ui.settings.SETTINGS_TAG
import org.iloni.fetch.ui.settings.SettingsHost
import org.iloni.fetch.ui.split.SPLIT_DIVIDER_TAG
import org.iloni.fetch.ui.split.SPLIT_MENU_TAG
import org.iloni.fetch.ui.tabs.TAB_HERO_TAG
import org.iloni.fetch.ui.tabs.TAB_PICK_BAR_TAG
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Android's predictive Back gesture over each of the browser's surfaces: followed, called off and gone through. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class PredictiveBackScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val back = BackGestures(compose)
    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository()
    private var settingsOpen by mutableStateOf(false)
    private var returnedToApp = 0

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(
        reducedMotion: Boolean = false,
        window: WindowGeometry = PHONE,
        hasSettings: Boolean = true,
    ) {
        val library = fakeLibrary()
        val shortcuts = FakeShortcutRepository()
        val downloads = testDownloadManager(scope)
        val icons = AppIcons(ReleaseChannel.Dev, FakeLauncherEntries(AppIcon.Dev))
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                Box {
                    BrowserScreen(
                        controller = controller,
                        settings = settings,
                        window = window,
                        onReturnToApp = { returnedToApp++ },
                        shortcuts = shortcuts,
                        library = library,
                        downloads = downloads,
                        covered = settingsOpen,
                    )
                    if (hasSettings) {
                        SettingsHost(
                            open = settingsOpen,
                            onClose = { settingsOpen = false },
                            settings = settings,
                            extensions = engine.extensions,
                            cleaner = library.cleaner,
                            about = AboutInfo("0.1.0", 1, ReleaseChannel.Dev, engine.info),
                            appIcons = icons,
                            onOpenLink = {},
                            tier = LayoutTierPolicy.tier(window),
                        )
                    }
                }
            }
        }
    }

    /** A tab that has been to [urls], the last of them on screen. */
    private fun load(vararg urls: String = arrayOf(ONE, TWO)) {
        compose.runOnIdle {
            val session = controller.openSession()
            urls.forEach {
                session.loadUrl(it)
                engine.session.finishLoading(title = it)
            }
        }
        compose.waitForIdle()
    }

    private val url: String
        get() =
            controller.session.value!!
                .state.value.url

    private fun bounds(tag: String): Rect =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().let {
            Rect(it.positionInRoot, it.boundsInRoot.size)
        }

    private fun drawn(tag: String): Rect =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun exists(tag: String) =
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun click(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun openMenu() = click(MENU_BUTTON_TAG)

    private fun openHistory() {
        openMenu()
        click(MENU_HISTORY_TAG)
    }

    private fun openSwitcher() = click(TAB_COUNT_TAG)

    private fun holdLink() {
        compose.runOnIdle {
            (controller.session.value as FakeEngineSession)
                .longPress(PageHold(PageLink("https://link.example/page", "The link"), x = 200f, y = 400f))
        }
        compose.waitForIdle()
    }

    private fun openPeek() {
        holdLink()
        click(LINK_PEEK_TAG)
        assertTrue(exists(PEEK_WINDOW_TAG))
    }

    private fun assertSame(
        expected: Rect,
        actual: Rect,
    ) {
        assertEquals("$actual", expected.left, actual.left, 1f)
        assertEquals("$actual", expected.top, actual.top, 1f)
        assertEquals("$actual", expected.right, actual.right, 1f)
        assertEquals("$actual", expected.bottom, actual.bottom, 1f)
    }

    /** [tag] frame by frame from here until it is gone. */
    private fun leaving(tag: String): List<Rect> {
        compose.mainClock.autoAdvance = false
        back.commit()
        val seen = mutableListOf<Rect>()
        repeat(MAX_FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            if (!exists(tag)) {
                compose.mainClock.autoAdvance = true
                compose.waitForIdle()
                return seen
            }
            seen += drawn(tag)
        }
        throw AssertionError("$tag is still there: ${seen.last()}")
    }

    /**
     * A surface that shrinks as a gesture goes on, further as it gets further, comes back to its
     * place when it is called off, and leaves from where it is once it goes through.
     */
    private fun assertFollowsBack(tag: String) {
        val rest = drawn(tag)
        back.swipe(0.2f)
        val early = drawn(tag)
        back.move(0.8f)
        val late = drawn(tag)
        assertTrue("$tag gives way: $rest, then $early", early.width < rest.width - 1f)
        assertTrue("and further with the finger: $early, then $late", late.width < early.width - 1f)
        back.cancel()
        compose.waitForIdle()
        assertSame(rest, drawn(tag))

        back.swipe(0.8f)
        assertSame(late, drawn(tag))
        val exit = leaving(tag)
        assertTrue("$tag has a way out", exit.size > 2)
        assertTrue("no jump: $late, then ${exit.first()}", late.width - exit.first().width in -1f..late.width * 0.1f)
        (listOf(late) + exit).zipWithNext { a, b -> assertTrue("never back: $a, $b", b.width <= a.width + 1f) }
        assertFalse(exists(tag))
        assertEquals("the page is not touched", TWO, url)
    }

    /** With reduced motion, a surface that stays where it is until Back goes through. */
    private fun assertStaysPut(tag: String) {
        val rest = drawn(tag)
        back.swipe(0.8f)
        assertSame(rest, drawn(tag))
        back.cancel()
        compose.waitForIdle()
        assertSame(rest, drawn(tag))
        back.swipe(0.8f)
        back.commit()
        compose.waitForIdle()
        assertFalse(exists(tag))
        assertEquals(TWO, url)
    }

    // The menu, the sheets and the link's menu and preview

    @Test
    fun theMenuGoesBackTowardItsButton() {
        show()
        load()
        openMenu()
        val rest = drawn(MENU_TAG)
        back.swipe(0.6f)
        val shrunk = drawn(MENU_TAG)
        assertTrue("it keeps to its button's end", rest.right - shrunk.right < shrunk.left - rest.left)
        back.cancel()
        compose.waitForIdle()
        assertFollowsBack(MENU_TAG)
        // The next time, it opens as ever.
        openMenu()
        assertSame(rest, drawn(MENU_TAG))
    }

    @Test
    fun aSheetFollowsBack() {
        show()
        load()
        openHistory()
        val rest = drawn(HISTORY_SHEET_TAG)
        assertFollowsBack(HISTORY_SHEET_TAG)
        openHistory()
        assertSame(rest, drawn(HISTORY_SHEET_TAG))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun aSheetAtTheSideGoesBackTowardItsSide() {
        show(window = TABLET)
        load()
        openHistory()
        val rest = drawn(HISTORY_SHEET_TAG)
        back.swipe(0.6f)
        val shrunk = drawn(HISTORY_SHEET_TAG)
        assertTrue("it keeps to its side: $shrunk", rest.right - shrunk.right < shrunk.left - rest.left)
        back.cancel()
        compose.waitForIdle()
        assertFollowsBack(HISTORY_SHEET_TAG)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun withReducedMotionASheetAtTheSideOnlyFades() {
        show(reducedMotion = true, window = TABLET)
        load()
        openHistory()
        assertStaysPut(HISTORY_SHEET_TAG)
    }

    @Test
    fun aSheetHeldAsBackGoesThroughLeavesOnce() {
        show()
        load()
        openHistory()
        val rest = drawn(HISTORY_SHEET_TAG)
        compose.onNodeWithTag(HISTORY_SHEET_TAG).performTouchInput {
            down(Offset(60.dp.toPx(), 36.dp.toPx()))
            repeat(6) { moveBy(Offset(0f, 10.dp.toPx())) }
        }
        back.swipe(0.6f)
        back.commit()
        compose.waitForIdle()
        assertFalse(exists(HISTORY_SHEET_TAG))
        assertEquals(TWO, url)
        compose.onRoot().performTouchInput { up() }

        openHistory()
        assertSame(rest, drawn(HISTORY_SHEET_TAG))
    }

    @Test
    fun aSheetSwipedAwayUnderAGestureLeavesItWithNothingToDo() {
        show()
        load()
        openHistory()
        back.swipe(0.6f)
        compose.onNodeWithTag(HISTORY_SHEET_TAG).performTouchInput {
            down(Offset(60.dp.toPx(), 36.dp.toPx()))
            repeat(12) { moveBy(Offset(0f, 20.dp.toPx())) }
            repeat(10) { move(delayMillis = 20) }
            up()
        }
        compose.waitForIdle()
        assertFalse(exists(HISTORY_SHEET_TAG))
        val page = drawn(ENGINE_SURFACE_TAG)
        back.move(0.8f)
        assertSame(page, drawn(ENGINE_SURFACE_TAG))
        back.commit()
        compose.waitForIdle()
        assertEquals("the page was never shown to go back", TWO, url)
        // The next Back is the page's.
        back.commit()
        compose.waitForIdle()
        assertEquals(ONE, url)
    }

    @Test
    fun aHeldLinksMenuFollowsBack() {
        show()
        load()
        holdLink()
        assertFollowsBack(LINK_MENU_TAG)
        assertNull(controller.linkMenu.value)
    }

    @Test
    fun aPeekFollowsBackAndIsClosedOnce() {
        show()
        load()
        openPeek()
        val preview = engine.session
        assertFollowsBack(PEEK_WINDOW_TAG)
        assertTrue(preview.isClosed)
        assertNull(controller.peek.value)

        // The page underneath is next.
        back.commit()
        compose.waitForIdle()
        assertEquals(ONE, url)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun splitViewsPillGoesBackIntoItsHandle() {
        show(window = TABLET)
        load(TWO)
        compose.runOnIdle { controller.openLinkInSplit(ONE) }
        compose.waitForIdle()
        click(SPLIT_DIVIDER_TAG)
        val rest = drawn(SPLIT_MENU_TAG)
        back.swipe(0.5f)
        assertTrue(drawn(SPLIT_MENU_TAG).height < rest.height - 1f)
        back.cancel()
        compose.waitForIdle()
        assertSame(rest, drawn(SPLIT_MENU_TAG))
        back.swipe(0.5f)
        back.commit()
        compose.waitForIdle()
        assertFalse(exists(SPLIT_MENU_TAG))
        assertNotNull("the split stays", controller.tabs.value.split)
    }

    // The tab switcher

    @Test
    fun theSwitcherZoomsPartOfTheWayBackIntoTheTab() {
        show()
        load()
        val page = drawn(ENGINE_SURFACE_TAG)
        openSwitcher()
        assertFalse(exists(TAB_HERO_TAG))
        back.swipe(0.2f)
        val early = bounds(TAB_HERO_TAG).width
        back.move(0.8f)
        val late = bounds(TAB_HERO_TAG).width
        assertTrue("the card grows with the finger: $early, $late", late > early + 1f)
        assertTrue("short of the page (${page.width}): $late", late < page.width * 0.9f)

        back.cancel()
        compose.waitForIdle()
        assertFalse("it lands on its card again", exists(TAB_HERO_TAG))
        assertTrue(exists(TAB_SWITCHER_TAG))
        assertEquals(TWO, url)

        back.swipe(0.8f)
        val left = bounds(TAB_HERO_TAG).width
        assertEquals(late, left, 1f)
        val exit = leaving(TAB_HERO_TAG).map { it.width }
        assertTrue("no jump: $left, then ${exit.first()}", exit.first() - left in -1f..page.width * 0.1f)
        (listOf(left) + exit).zipWithNext { a, b -> assertTrue("only grows: $a, $b", b >= a - 1f) }
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertEquals(TWO, url)
        assertSame(page, drawn(ENGINE_SURFACE_TAG))
    }

    @Test
    fun aGestureWhileTheSwitcherOpensTakesItFromThere() {
        show()
        load()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        repeat(12) { compose.mainClock.advanceTimeByFrame() }
        val opening = bounds(TAB_HERO_TAG).width
        back.swipe(0.1f)
        assertTrue("on back toward the page", bounds(TAB_HERO_TAG).width >= opening * 0.9f)
        back.cancel()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertFalse(exists(TAB_HERO_TAG))
        assertTrue(exists(TAB_SWITCHER_TAG))
    }

    /** On its side, where a page is scaled on its way rather than only cut off. */
    @Test
    @Config(qualifiers = "w914dp-h411dp")
    fun whileATabIsChosenBackLetsThePageGrowOutOfItsHalf() {
        show(window = SIDEWAYS)
        load()
        compose.runOnIdle { controller.openTab(ONE, select = false) }
        compose.waitForIdle()
        val page = drawn(ENGINE_SURFACE_TAG)
        openMenu()
        click(MENU_SPLIT_TAG)
        assertTrue(exists(TAB_PICK_BAR_TAG))
        val half = drawn(ENGINE_SURFACE_TAG)
        assertTrue("$page, $half", half.width in page.width * 0.4f..page.width * 0.5f)
        back.swipe(0.2f)
        val early = bounds(ENGINE_SURFACE_TAG).width
        back.move(0.8f)
        val late = bounds(ENGINE_SURFACE_TAG).width
        assertTrue("$half, $early, $late", half.width < early && early < late)
        assertTrue("short of the whole page", late < page.width)

        back.cancel()
        compose.waitForIdle()
        assertTrue(exists(TAB_PICK_BAR_TAG))
        assertSame(half, drawn(ENGINE_SURFACE_TAG))

        back.swipe(0.8f)
        back.commit()
        compose.waitForIdle()
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertNull(controller.tabs.value.split)
        assertEquals("the page is not touched", TWO, url)
        assertSame(page, drawn(ENGINE_SURFACE_TAG))
    }

    // The page

    @Test
    fun thePageLeansWithTheFingerFromEitherEdge() {
        show()
        load()
        val rest = drawn(ENGINE_SURFACE_TAG)
        back.swipe(0.5f)
        val right = bounds(ENGINE_SURFACE_TAG)
        assertTrue("to the right, from the left edge: $right", right.left > rest.left + 1f)
        assertTrue("only a little", right.left < rest.width * 0.15f)
        back.cancel()
        compose.waitForIdle()
        assertSame(rest, drawn(ENGINE_SURFACE_TAG))
        assertEquals(TWO, url)

        back.swipe(0.5f, BackEventCompat.EDGE_RIGHT)
        val left = bounds(ENGINE_SURFACE_TAG)
        assertTrue("to the left, from the right edge: $left", left.left < rest.left - 1f)
        back.commit()
        compose.waitForIdle()
        assertEquals(ONE, url)
        assertSame(rest, drawn(ENGINE_SURFACE_TAG))
        assertFalse("nothing left to go back to: Android has Back", back.isTaken)
    }

    @Test
    fun aTabsFirstPageGivesWayToItsOpener() {
        show()
        load(ONE)
        compose.runOnIdle { (controller.session.value as FakeEngineSession).openInNewTab(TWO) }
        compose.waitForIdle()
        back.swipe(0.5f)
        assertTrue(bounds(ENGINE_SURFACE_TAG).left > 1f)
        back.commit()
        compose.waitForIdle()
        assertEquals(1, controller.tabs.value.tabs.size)
        assertEquals(ONE, url)
        assertEquals(0f, drawn(ENGINE_SURFACE_TAG).left, 1f)
        assertFalse(back.isTaken)
    }

    @Test
    fun aTabAnotherAppSentGivesWayToThatApp() {
        show()
        load(ONE)
        compose.runOnIdle { controller.openFromApp(TWO) }
        compose.waitForIdle()
        back.swipe(0.5f)
        assertTrue(bounds(ENGINE_SURFACE_TAG).left > 1f)
        back.cancel()
        compose.waitForIdle()
        assertEquals(0, returnedToApp)
        back.swipe(0.5f)
        back.commit()
        compose.waitForIdle()
        assertEquals(1, returnedToApp)
    }

    @Test
    fun atTheRootAndroidHasTheGesture() {
        show()
        load(ONE)
        assertFalse(back.isTaken)
        val rest = drawn(ENGINE_SURFACE_TAG)
        back.swipe(0.5f)
        assertSame(rest, drawn(ENGINE_SURFACE_TAG))
        back.cancel()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun inSplitViewOnlyTheFocusedPaneGivesWay() {
        show(window = TABLET)
        load()
        compose.runOnIdle {
            val tab = controller.tabs.value.activeTabId!!
            controller.openLinkInSplit(OTHER)
            controller.selectTab(tab)
        }
        compose.waitForIdle()

        fun panes() =
            compose
                .onAllNodesWithTag(ENGINE_SURFACE_TAG, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .map { it.positionInRoot.x }
                .sorted()
        val rest = panes()
        assertEquals(2, rest.size)
        val focused =
            if (controller.tabs.value.split!!
                    .firstId == controller.tabs.value.activeTabId
            ) {
                0
            } else {
                1
            }
        assertTrue(back.isTaken)
        back.swipe(0.5f)
        val moved = panes()
        assertTrue("the focused pane moves", moved[focused] > rest[focused] + 1f)
        assertEquals("the other stays", rest[1 - focused], moved[1 - focused], 0.5f)
        back.cancel()
        compose.waitForIdle()
        assertEquals(rest, panes())
    }

    // Settings over the browser

    @Test
    fun aFloatingTabsWindowLeansOutAndParks() {
        show()
        load()
        compose.runOnIdle {
            controller.openTab("https://three.example/")
            engine.session.finishLoading(title = "Three")
            controller.floatTab(controller.tabs.value.activeTabId!!, ScreenSide.Left)
        }
        compose.waitForIdle()
        val rest = drawn(FLOATING_ROW_TAG)
        back.swipe(0.5f)
        assertTrue("toward its edge: ${drawn(FLOATING_ROW_TAG)}", drawn(FLOATING_ROW_TAG).bottom < rest.bottom - 10f)
        assertEquals(
            false,
            controller.tabs.value.floating
                ?.isParked,
        )
        back.cancel()
        compose.waitForIdle()
        assertSame(rest, drawn(FLOATING_ROW_TAG))

        back.swipe(0.5f)
        back.commit()
        compose.waitForIdle()
        assertEquals(
            true,
            controller.tabs.value.floating
                ?.isParked,
        )
        compose.onNodeWithTag(FLOATING_ROW_TAG).assertDoesNotExist()
        assertTrue("then Back is the page's under it", back.isTaken)
        assertEquals(TWO, url)
    }

    @Test
    fun settingsHasBackWhileItCoversTheBrowser() {
        show()
        load()
        openPeek()
        settingsOpen = true
        compose.waitForIdle()
        val rest = drawn(SETTINGS_TAG)

        click(SETTINGS_PAGE_SELECTOR_TAG)
        val picker = drawn(SETTINGS_PICKER_TAG)
        back.swipe(0.5f)
        assertTrue("its picker first", drawn(SETTINGS_PICKER_TAG).width < picker.width - 1f)
        assertSame(rest, drawn(SETTINGS_TAG))
        back.cancel()
        compose.waitForIdle()
        assertSame(picker, drawn(SETTINGS_PICKER_TAG))
        back.commit()
        compose.waitForIdle()
        assertFalse(exists(SETTINGS_PICKER_TAG))

        back.swipe(0.5f)
        assertTrue("then the screen itself", drawn(SETTINGS_TAG).width < rest.width - 1f)
        back.cancel()
        compose.waitForIdle()
        assertSame(rest, drawn(SETTINGS_TAG))
        back.swipe(0.5f)
        back.commit()
        compose.waitForIdle()
        assertFalse(exists(SETTINGS_TAG))
        assertNotNull("nothing underneath moved", controller.peek.value)
        assertEquals(TWO, url)
    }

    @Test
    fun aCoveredBrowserNeverTakesBack() {
        show(hasSettings = false)
        load()
        openPeek()
        assertTrue(back.isTaken)
        settingsOpen = true
        compose.waitForIdle()
        assertFalse(back.isTaken)
        settingsOpen = false
        compose.waitForIdle()
        assertTrue(back.isTaken)
    }

    // Reduced motion

    @Test
    fun withReducedMotionTheMenuOnlyFades() {
        show(reducedMotion = true)
        load()
        openMenu()
        assertStaysPut(MENU_TAG)
    }

    @Test
    fun withReducedMotionASheetOnlyFades() {
        show(reducedMotion = true)
        load()
        openHistory()
        assertStaysPut(HISTORY_SHEET_TAG)
    }

    @Test
    fun withReducedMotionAPeekOnlyFades() {
        show(reducedMotion = true)
        load()
        openPeek()
        assertStaysPut(PEEK_WINDOW_TAG)
    }

    @Test
    fun withReducedMotionTheSwitcherWaitsForBack() {
        show(reducedMotion = true)
        load()
        openSwitcher()
        back.swipe(0.8f)
        assertFalse(exists(TAB_HERO_TAG))
        back.cancel()
        compose.waitForIdle()
        assertTrue(exists(TAB_SWITCHER_TAG))
        back.swipe(0.8f)
        back.commit()
        compose.waitForIdle()
        assertFalse(exists(TAB_SWITCHER_TAG))
    }

    @Test
    fun withReducedMotionSettingsStaysPut() {
        show(reducedMotion = true)
        load()
        settingsOpen = true
        compose.waitForIdle()
        assertStaysPut(SETTINGS_TAG)
    }

    @Test
    fun withReducedMotionThePageStaysPut() {
        show(reducedMotion = true)
        load()
        val rest = drawn(ENGINE_SURFACE_TAG)
        back.swipe(0.8f)
        assertSame(rest, drawn(ENGINE_SURFACE_TAG))
        back.commit()
        compose.waitForIdle()
        assertEquals(ONE, url)
    }

    private companion object {
        const val ONE = "https://one.example/"
        const val TWO = "https://two.example/"
        const val OTHER = "https://other.example/"
        const val MAX_FRAMES = 120
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val SIDEWAYS = WindowGeometry(widthDp = 914f, heightDp = 411f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
    }
}
