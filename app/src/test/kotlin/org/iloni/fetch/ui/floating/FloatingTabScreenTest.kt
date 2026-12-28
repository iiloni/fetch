package org.iloni.fetch.ui.floating

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.FloatedPageChoice
import org.iloni.fetch.core.data.settings.FloatingSide
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ENGINE_SURFACE_TAG
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.Fold
import org.iloni.fetch.tier.FoldOrientation
import org.iloni.fetch.tier.FoldState
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.NAV_PILL_TAG
import org.iloni.fetch.ui.bar.PARKED_PILL_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.browser.FLOATING_PAGE_TAG
import org.iloni.fetch.ui.browser.MENU_BOOKMARKS_TAG
import org.iloni.fetch.ui.browser.MENU_FLOATING_TAG
import org.iloni.fetch.ui.browser.MENU_SPLIT_TAG
import org.iloni.fetch.ui.browser.STAGE_PAGE_TAG
import org.iloni.fetch.ui.devconsole.DEV_CONSOLE_TAG
import org.iloni.fetch.ui.devconsole.MENU_DEV_CONSOLE_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.split.SPLIT_FIRST_TAG
import org.iloni.fetch.ui.split.SPLIT_SECOND_TAG
import org.iloni.fetch.ui.tabs.TAB_CARD_TAG
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.iloni.fetch.ui.window.PARK_HANDLE_TAG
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
import kotlin.math.roundToInt

/** A tab in a window over the browser (spec: Floating tabs): where it stands, what acts on it, and what it makes way for. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h892dp")
class FloatingTabScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)

    // Without a choice to make first, which FloatPickerScreenTest is about.
    private val settings =
        FakeSettingsRepository(
            BrowserSettings(developerMode = true, devConsoleEnabled = true, floatedPage = FloatedPageChoice.LastTab),
        )
    private var window by mutableStateOf(PHONE)

    @After
    fun stopController() {
        scope.cancel()
    }

    private val tabs get() = controller.tabs.value

    /** One on the stage, and Two on screen after it. */
    private fun show(geometry: WindowGeometry = PHONE): List<String> {
        window = geometry
        engine.devConsole.setEnabled(true)
        val library = fakeLibrary()
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = window,
                    shortcuts = FakeShortcutRepository(),
                    library = library,
                )
            }
        }
        val ids = mutableListOf<String>()
        compose.runOnIdle {
            listOf("One", "Two").forEach { title ->
                controller.openTab("https://${title.lowercase()}.example/")
                engine.session.finishLoading(title = title)
                ids += tabs.activeTabId!!
            }
            tabs.tabs.filter { it.id !in ids }.forEach { controller.closeTab(it.id) }
        }
        compose.waitForIdle()
        return ids
    }

    /** Two in a window over One. */
    private fun showFloating(geometry: WindowGeometry = PHONE): List<String> {
        val ids = show(geometry)
        tapMenu(MENU_FLOATING_TAG)
        return ids
    }

    private fun session(title: String) = engine.sessions.last { it.state.value.title == title }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        settle()
    }

    private fun tapMenu(tag: String) {
        tap(MENU_BUTTON_TAG)
        tap(tag)
    }

    private fun touch(
        tag: String,
        at: (Rect) -> Offset,
    ) {
        val bounds = bounds(tag)
        compose
            .onNodeWithTag(
                tag,
                useUnmergedTree = true,
            ).performTouchInput { click(at(Rect(Offset.Zero, bounds.size))) }
        settle()
    }

    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    private fun bounds(tag: String) =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /** For the user, that is: what is parked away stays composed for a moment, out of everyone's reach. */
    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    /** The view the page of [tag] is in, by its number. */
    private fun surface(tag: String) =
        compose
            .onNode(hasTestTag(ENGINE_SURFACE_TAG) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
            .fetchSemanticsNode()
            .id

    private fun giveAKeyboard(height: Dp) {
        compose.waitForIdle()
        compose.runOnUiThread {
            val ime = WindowInsetsCompat.Type.ime()
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(ime, Insets.of(0, 0, 0, (height.value * compose.density.density).roundToInt()))
                    .setVisible(ime, height > 0.dp)
                    .build()
            val content = compose.activity.findViewById<ViewGroup>(android.R.id.content)
            ViewCompat.dispatchApplyWindowInsets(content.getChildAt(0), insets)
        }
        settle()
    }

    private fun assertInFront() {
        compose.onNodeWithTag(FLOATING_ROW_TAG).assertIsDisplayed()
        assertTrue(exists(FLOATING_PAGE_TAG))
        assertFalse(exists(PARK_HANDLE_TAG))
    }

    private fun assertParked() {
        assertFalse(exists(FLOATING_ROW_TAG))
        assertFalse(exists(FLOATING_PAGE_TAG))
        compose.onNodeWithTag(PARK_HANDLE_TAG).assertIsDisplayed()
    }

    private fun assertAside() {
        assertFalse(exists(FLOATING_ROW_TAG))
        assertFalse(exists(FLOATING_PAGE_TAG))
        assertFalse(exists(PARK_HANDLE_TAG))
        assertEquals("only out of sight", false, tabs.floating?.isParked)
    }

    private fun assertNothingReloaded() =
        assertTrue(
            engine.sessions.filter { it.loadedUrls.isNotEmpty() }.all {
                !it.isClosed && it.loadedUrls.size == 1 && it.reloads == 0 && it.desktopReloads == 0
            },
        )

    @Test
    fun theMenuFloatsThePageOverTheOneBeforeIt() {
        val (one, two) = showFloating()
        assertInFront()
        assertEquals(two, tabs.floating?.tabId)
        assertEquals(one, tabs.stageTabId)
        val page = bounds(FLOATING_PAGE_TAG)
        val row = bounds(FLOATING_ROW_TAG)
        assertTrue("at the top, over its row: $page $row", page.top < 40f && row.top >= page.bottom - 1f)
        assertTrue("the page under it shows below: $row", row.bottom < 892f * 0.6f)
        assertEquals("the page under it stays as it is", 892f, bounds(STAGE_PAGE_TAG).bottom, 1f)
        compose.onNodeWithTag(ADDRESS_TAG).assertTextContains("two.example", substring = true)
        assertNothingReloaded()
    }

    @Test
    fun aTouchTakesTheFocusToThePageAndTheBarFollows() {
        val (one, two) = showFloating()
        touch(STAGE_PAGE_TAG) { Offset(it.center.x, it.bottom - 250f) }
        assertEquals(one, tabs.activeTabId)
        compose.onNodeWithTag(ADDRESS_TAG).assertTextContains("one.example", substring = true)
        assertInFront()

        touch(FLOATING_PAGE_TAG) { it.center }
        assertEquals(two, tabs.activeTabId)
        touch(STAGE_PAGE_TAG) { Offset(it.center.x, it.bottom - 250f) }
        tap(FLOATING_MIDDLE_TAG)
        assertEquals(two, tabs.activeTabId)
    }

    /** The window has no name on it, so a bar that has gone out of the way is back for it. */
    @Test
    fun aHiddenBarComesBackToNameTheWindowsPage() {
        settings.current.value = settings.current.value.copy(collapseStrategy = CollapseStrategy.Hide)
        showFloating()
        touch(STAGE_PAGE_TAG) { Offset(it.center.x, it.bottom - 250f) }
        val whole = bounds(BAR_TAG)
        compose.runOnIdle { for (y in listOf(200, 400, 800, 1_200)) session("One").scrollTo(y) }
        settle()
        assertTrue(bounds(BAR_TAG).top > whole.top + 40f)
        touch(FLOATING_PAGE_TAG) { it.center }
        assertEquals(whole, bounds(BAR_TAG))
        compose.onNodeWithTag(ADDRESS_TAG).assertTextContains("two.example", substring = true)
    }

    @Test
    fun aPageKeepsItsViewWhereverItsTabGoes() {
        showFloating()
        val view = surface(FLOATING_PAGE_TAG)
        val under = surface(STAGE_PAGE_TAG)
        tap(FLOATING_SPLIT_TAG)
        assertNull(tabs.floating)
        assertNotNull(tabs.split)
        assertEquals(view, surface(SPLIT_FIRST_TAG))
        assertEquals(under, surface(SPLIT_SECOND_TAG))

        tapMenu(MENU_FLOATING_TAG)
        assertNull("a pane that floats leaves the other whole", tabs.split)
        assertEquals(view, surface(FLOATING_PAGE_TAG))
        assertEquals(under, surface(STAGE_PAGE_TAG))
        assertNothingReloaded()
    }

    /** Its place is about the window's: it does not go away to come in from the edge. */
    @Test
    fun aPanesPageStaysInSightAsItBecomesTheWindows() {
        val (one, two) = showFloating()
        val inWindow = bounds(FLOATING_PAGE_TAG)
        compose.runOnIdle { controller.openInSplit(two, SplitSlot.First) }
        settle()
        assertTrue(exists(SPLIT_FIRST_TAG))
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { controller.floatTab(two, ScreenSide.Left) }
        compose.waitForIdle()
        // The window hears of it in the first frame, and is there from the next one on.
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
        val places = mutableListOf<Rect>()
        repeat(12) {
            places += bounds(FLOATING_PAGE_TAG)
            compose.mainClock.advanceTimeByFrame()
        }
        assertEquals("in its place in every frame", listOf(inWindow), places.distinct())
        compose.mainClock.autoAdvance = true
        settle()
        assertInFront()
        assertEquals(one, tabs.stageTabId)
    }

    @Test
    fun fillingTheScreenLeavesNoWindow() {
        val (_, two) = showFloating()
        tap(FLOATING_EXPAND_TAG)
        assertNull(tabs.floating)
        assertEquals(two, tabs.stageTabId)
        assertFalse(exists(FLOATING_ROW_TAG))
        assertFalse(exists(PARK_HANDLE_TAG))
        assertNothingReloaded()
    }

    @Test
    fun closingItClosesItsTab() {
        val (one, two) = showFloating()
        tap(FLOATING_CLOSE_TAG)
        assertNull(tabs.find(two))
        assertEquals(one, tabs.activeTabId)
        assertFalse(exists(FLOATING_ROW_TAG))
    }

    @Test
    fun itParksAndComesBackByTheMenuAndItsHandle() {
        val (one, two) = showFloating()
        tap(FLOATING_PARK_TAG)
        assertParked()
        assertEquals(one, tabs.activeTabId)
        tap(PARK_HANDLE_TAG)
        assertInFront()
        assertEquals("brought back it has the focus", two, tabs.activeTabId)
        tapMenu(MENU_FLOATING_TAG)
        assertParked()
        tapMenu(MENU_FLOATING_TAG)
        assertInFront()
        assertNothingReloaded()
    }

    @Test
    fun aSwipeUpOnItsRowParksIt() {
        showFloating()
        compose.onNodeWithTag(FLOATING_ROW_TAG).performTouchInput {
            swipeUp(startY = centerY, endY = -900f, durationMillis = 120)
        }
        settle()
        assertParked()
    }

    @Test
    fun backGoesBackInItsPageAndThenParksIt() {
        showFloating()
        val page = session("Two")
        goOnIn(page)
        back()
        assertFalse(page.state.value.canGoBack)
        assertInFront()
        back()
        assertParked()
    }

    @Test
    fun backIsThePagesUnderItOnceThatHasTheFocus() {
        val (one) = showFloating()
        val page = session("One")
        touch(STAGE_PAGE_TAG) { Offset(it.center.x, it.bottom - 250f) }
        assertEquals(one, tabs.activeTabId)
        goOnIn(page)
        back()
        assertInFront()
        assertFalse(page.state.value.canGoBack)
    }

    private fun goOnIn(page: FakeEngineSession) {
        compose.runOnIdle {
            page.followLink("https://next.example/")
            page.finishLoading(title = "Next")
        }
        settle()
        assertTrue(page.state.value.canGoBack)
    }

    @Test
    fun theAddressBeingEditedAndTheTabsHaveItStepAside() {
        showFloating()
        tap(ADDRESS_TAG)
        assertAside()
        back()
        assertInFront()
        tap(TAB_COUNT_TAG)
        assertTrue(exists(TAB_SWITCHER_TAG))
        assertAside()
        back()
        assertInFront()
    }

    @Test
    fun aVideoOfTheStageHasItStepAsideAndItsOwnFillsTheScreen() {
        val (one) = showFloating()
        compose.runOnIdle { session("Two").update { it.copy(isFullScreen = true) } }
        settle()
        assertFalse(exists(FLOATING_ROW_TAG))
        assertEquals(892f, bounds(FLOATING_PAGE_TAG).height, 1f)
        back()
        assertInFront()

        compose.runOnIdle { session("One").update { it.copy(isFullScreen = true) } }
        settle()
        assertAside()
        assertEquals("what fills the screen has Back", one, tabs.activeTabId)
        back()
        assertInFront()
    }

    @Test
    fun theKeyboardOfTheStageDucksItAndItsOwnLeavesRoom() {
        val (one) = showFloating()
        val before = bounds(FLOATING_ROW_TAG).bottom
        touch(STAGE_PAGE_TAG) { Offset(it.center.x, it.bottom - 250f) }
        assertEquals(one, tabs.activeTabId)
        giveAKeyboard(320.dp)
        assertParked()
        assertEquals("not parked by the user", false, tabs.floating?.isParked)
        giveAKeyboard(0.dp)
        assertInFront()
        assertEquals(before, bounds(FLOATING_ROW_TAG).bottom, 1f)
    }

    @Test
    fun theConsoleAndItTakeTurns() {
        showFloating()
        tapMenu(MENU_DEV_CONSOLE_TAG)
        assertTrue(exists(DEV_CONSOLE_TAG))
        assertEquals(true, tabs.floating?.isParked)

        tapMenu(MENU_FLOATING_TAG)
        assertFalse(exists(DEV_CONSOLE_TAG))
        compose.onNodeWithTag(FLOATING_ROW_TAG).assertIsDisplayed()
        tap(FLOATING_PARK_TAG)
        val handles =
            compose
                .onAllNodesWithTag(PARK_HANDLE_TAG)
                .fetchSemanticsNodes()
                .map {
                    it.boundsInRoot
                }.sortedBy { it.left }
        assertEquals(2, handles.size)
        assertTrue("beside each other: $handles", handles[0].right <= handles[1].left)
    }

    /** The title of the one page that has a hardware keyboard's keys. */
    private fun hasKeys(): String {
        fun has(tag: String) =
            compose
                .onAllNodes(hasTestTag(ENGINE_SURFACE_TAG) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .any { it.config.getOrNull(SemanticsProperties.Focused) == true }
        val pages = listOf("window" to FLOATING_PAGE_TAG, "stage" to STAGE_PAGE_TAG)
        return pages.filter { has(it.second) }.joinToString { it.first }
    }

    @Test
    fun thePageWithTheFocusHasTheKeyboardsKeys() {
        val (one, two) = showFloating()
        assertEquals("window", hasKeys())
        compose.runOnIdle { controller.selectTab(one) }
        settle()
        assertEquals("stage", hasKeys())
        compose.runOnIdle { controller.selectTab(two) }
        settle()
        assertEquals("window", hasKeys())
        tap(FLOATING_PARK_TAG)
        assertParked()
        val page = compose.onAllNodesWithTag(ENGINE_SURFACE_TAG, useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(
            "the stage's, once the window is gone",
            page.any { it.config.getOrNull(SemanticsProperties.Focused) == true },
        )
    }

    @Test
    fun choosingTheOtherHalfOfASplitHasItStepAside() {
        showFloating()
        touch(STAGE_PAGE_TAG) { Offset(it.center.x, it.bottom - 250f) }
        tapMenu(MENU_SPLIT_TAG)
        assertAside()
        back()
        assertInFront()
    }

    @Test
    fun aCardOfTheSwitcherBringsItOut() {
        val (_, two) = showFloating()
        tap(FLOATING_PARK_TAG)
        tap(TAB_COUNT_TAG)
        compose
            .onNode(hasTestTag(TAB_CARD_TAG) and hasText("Two"))
            .performClick()
        settle()
        assertInFront()
        assertEquals(two, tabs.activeTabId)
        assertEquals(two, tabs.floating?.tabId)
    }

    @Test
    @Config(qualifiers = "w750dp-h832dp")
    fun onALargeScreenItStandsAtASideAndMovesToTheOther() {
        showFloating(INNER)
        val left = bounds(FLOATING_PAGE_TAG)
        assertTrue("$left", left.left < 20f && left.right < 400f)
        tap(FLOATING_FLIP_TAG)
        assertEquals(ScreenSide.Right, tabs.floating?.side)
        val right = bounds(FLOATING_PAGE_TAG)
        assertTrue("$right", right.right > 730f && right.left > 350f)
        assertEquals("as wide as before", left.width, right.width, 1f)

        tap(FLOATING_SPLIT_TAG)
        assertEquals("on the side it stood", SplitPair(tabs.tabs[0].id, tabs.tabs[1].id), tabs.split)
    }

    @Test
    @Config(qualifiers = "w750dp-h832dp")
    fun theNextWindowOpensWhereTheLastOneStood() {
        showFloating(INNER)
        assertEquals(FloatingSide.Left, settings.current.value.floatingSide)
        tap(FLOATING_FLIP_TAG)
        assertEquals(FloatingSide.Right, settings.current.value.floatingSide)
        tap(FLOATING_EXPAND_TAG)
        assertNull(tabs.floating)

        tapMenu(MENU_FLOATING_TAG)
        assertEquals(ScreenSide.Right, tabs.floating?.side)
        assertInFront()
    }

    @Test
    @Config(qualifiers = "w750dp-h832dp")
    fun aPaneFloatsAtItsOwnSideWhichIsRememberedToo() {
        settings.current.value = settings.current.value.copy(floatingSide = FloatingSide.Right)
        val (_, two) = show(INNER)
        compose.runOnIdle { controller.openInSplit(two, SplitSlot.First) }
        settle()
        tapMenu(MENU_FLOATING_TAG)
        assertEquals(ScreenSide.Left, tabs.floating?.side)
        assertEquals(FloatingSide.Left, settings.current.value.floatingSide)
    }

    /** At the top it has no side to remember, but it goes to the remembered one as the phone is turned. */
    @Test
    fun floatingOnAPhoneHeldUprightLeavesTheRememberedSide() {
        settings.current.value = settings.current.value.copy(floatingSide = FloatingSide.Right)
        val (_, two) = showFloating()
        assertEquals(ScreenSide.Right, tabs.floating?.side)
        compose.runOnIdle { controller.dropInWindow(two, ScreenSide.Left) }
        settle()
        assertEquals(ScreenSide.Left, tabs.floating?.side)
        assertEquals(FloatingSide.Right, settings.current.value.floatingSide)
    }

    @Test
    fun withNothingRememberedItOpensAwayFromThePill() {
        for (tier in LayoutTier.entries) {
            for (pill in UrlPillSide.entries) {
                val away =
                    if (tier == LayoutTier.Expanded && pill == UrlPillSide.Left) ScreenSide.Right else ScreenSide.Left
                assertEquals("$tier $pill", away, sideToOpenAt(null, tier, pill))
                assertEquals(ScreenSide.Left, sideToOpenAt(FloatingSide.Left, tier, pill))
                assertEquals(ScreenSide.Right, sideToOpenAt(FloatingSide.Right, tier, pill))
            }
        }
    }

    /** On the line it is made larger or smaller, and anywhere else on the row it is on its way out from the first. */
    @Test
    fun onlyTheLineResizesItAndTheRestOfTheRowParksIt() {
        showFloating()

        fun page() = bounds(FLOATING_PAGE_TAG)

        fun drag(
            tag: String,
            by: Dp,
            from: TouchInjectionScope.() -> Offset = { center },
        ) = compose.onNodeWithTag(tag, useUnmergedTree = true).performTouchInput {
            down(from())
            repeat(20) { moveBy(Offset(0f, by.toPx() / 20)) }
            repeat(10) { move(delayMillis = 20) }
        }

        fun lift(tag: String) {
            compose.onNodeWithTag(tag, useUnmergedTree = true).performTouchInput { up() }
            settle()
        }
        val first = page()
        drag(FLOATING_GRAB_TAG, 60.dp)
        lift(FLOATING_GRAB_TAG)
        val taller = page()
        assertEquals("the line makes it taller", first.top, taller.top, 1f)
        assertTrue("$first, $taller", taller.height > first.height + 30f)

        for (at in listOf<TouchInjectionScope.() -> Offset>(
            { Offset(24f, centerY) },
            { Offset(centerX * 0.65f, centerY) },
        )) {
            drag(FLOATING_ROW_TAG, 60.dp, at)
            lift(FLOATING_ROW_TAG)
            assertEquals("the rest of the row does not", taller, page())
            drag(FLOATING_ROW_TAG, (-60).dp, at)
            compose.waitForIdle()
            assertTrue("with the finger: ${page()}", page().bottom < taller.bottom - 30f)
            lift(FLOATING_ROW_TAG)
            assertEquals("not far enough, and as large as it was", taller, page())
        }
        drag(FLOATING_ROW_TAG, (-200).dp) { Offset(24f, centerY) }
        lift(FLOATING_ROW_TAG)
        assertParked()
        tap(PARK_HANDLE_TAG)
        assertEquals("back at its size", taller, page())
    }

    @Test
    @Config(qualifiers = "w750dp-h832dp")
    fun itCrossesTheScreenToTheOtherSideInOnePiece() {
        showFloating(INNER)
        val from = bounds(FLOATING_PAGE_TAG).left
        val inset = bounds(FLOATING_ROW_TAG).left - from
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(FLOATING_FLIP_TAG).performClick()
        val ways =
            List(40) {
                compose.mainClock.advanceTimeByFrame()
                val page = bounds(FLOATING_PAGE_TAG).left
                assertEquals("the row is with the page", page + inset, bounds(FLOATING_ROW_TAG).left, 1.5f)
                page
            }
        assertEquals(from, ways.first(), 40f)
        assertTrue("$ways", ways.count { it in 60f..300f } > 3)
        compose.mainClock.autoAdvance = true
        settle()
        assertTrue(bounds(FLOATING_PAGE_TAG).left > 350f)
    }

    @Test
    @Config(qualifiers = "w750dp-h832dp")
    fun backAndForwardKeepOutOfItsWay() {
        show(INNER)
        val usual = bounds(NAV_PILL_TAG)
        assertTrue("away from the bar's pill: $usual", usual.right < 375f)
        tapMenu(MENU_FLOATING_TAG)
        assertTrue("opens on that side", bounds(FLOATING_ROW_TAG).right < 400f)
        assertTrue("${bounds(NAV_PILL_TAG)}", bounds(NAV_PILL_TAG).left > bounds(FLOATING_ROW_TAG).right)
        tap(FLOATING_FLIP_TAG)
        assertEquals("nothing in its way", usual, bounds(NAV_PILL_TAG))
        tap(FLOATING_FLIP_TAG)
        assertTrue(bounds(NAV_PILL_TAG).left > 400f)
        tap(FLOATING_PARK_TAG)
        assertEquals("parked it leaves the place", usual, bounds(NAV_PILL_TAG))
    }

    /** It stands across from Back and Forward, where the window is now. */
    @Test
    @Config(qualifiers = "w750dp-h832dp")
    fun aParkedPreviewKeepsOutOfItsWayToo() {
        showFloating(INNER)
        compose.runOnIdle {
            controller.peekAt("https://three.example/")
            controller.parkPeek()
        }
        settle()
        repeat(2) {
            val row = bounds(FLOATING_ROW_TAG)
            val pills = listOf(NAV_PILL_TAG, PARKED_PILL_TAG).map(::bounds)
            assertTrue("$row, $pills", pills.none { it.overlaps(row) } && !pills[0].overlaps(pills[1]))
            tap(FLOATING_FLIP_TAG)
        }
        // Collapsed, the bar has the page's foot below the window, and the two pills with it.
        settings.current.value =
            settings.current.value.copy(collapseStrategy = CollapseStrategy.Side, urlPillSide = UrlPillSide.Right)
        compose.runOnIdle { for (y in listOf(200, 400, 800, 1_200)) session("One").scrollTo(y) }
        settle()
        repeat(2) {
            val row = bounds(FLOATING_ROW_TAG)
            val pill = bounds(PARKED_PILL_TAG)
            assertTrue("$pill, $row", !pill.overlaps(row) && pill.right <= bounds(BAR_TAG).left)
            tap(FLOATING_FLIP_TAG)
        }
        compose.runOnIdle { for (y in listOf(1_000, 700, 300)) session("One").scrollTo(y) }
        settle()
        tap(FLOATING_PARK_TAG)
        assertTrue("across again", bounds(PARKED_PILL_TAG).left > 375f && bounds(NAV_PILL_TAG).right < 375f)
    }

    @Test
    @Config(qualifiers = "w750dp-h832dp")
    fun aLibraryWindowTakesItsPlace() {
        showFloating(INNER)
        tapMenu(MENU_BOOKMARKS_TAG)
        assertAside()
        back()
        assertInFront()
    }

    @Test
    fun aFoldMovesItAndKeepsItsPage() {
        val (one, two) = showFloating()
        val view = surface(FLOATING_PAGE_TAG)
        compose.runOnIdle { window = PHONE.copy(widthDp = 892f, heightDp = 412f) }
        settle()
        assertEquals(view, surface(FLOATING_PAGE_TAG))
        compose.runOnIdle { window = PHONE }
        settle()
        assertInFront()
        assertEquals(two, tabs.floating?.tabId)
        assertEquals(one, tabs.stageTabId)
        assertNothingReloaded()
    }

    @Test
    fun inAVerySmallWindowThereIsNoneAndItsTabIsStillThere() {
        val (_, two) = showFloating()
        compose.runOnIdle { window = WindowGeometry(widthDp = 412f, heightDp = 300f) }
        settle()
        assertFalse(exists(FLOATING_ROW_TAG))
        assertNotNull(tabs.find(two))
        assertNothingReloaded()
    }

    @Test
    fun withoutRoomForTwoPanesTheRowDoesNotOfferThem() {
        showFloating(WindowGeometry(widthDp = 412f, heightDp = 440f))
        compose.onNodeWithTag(FLOATING_SPLIT_TAG).assertIsNotEnabled()
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 412f, heightDp = 892f)
        val INNER =
            WindowGeometry(
                widthDp = 750f,
                heightDp = 832f,
                folds = listOf(Fold(FoldOrientation.Vertical, FoldState.Flat)),
            )
    }
}
