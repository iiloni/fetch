package org.iloni.fetch.ui.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.SwipeDown
import org.iloni.fetch.core.data.settings.SwipeUp
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.Fold
import org.iloni.fetch.tier.FoldOrientation
import org.iloni.fetch.tier.FoldState
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.BarActions
import org.iloni.fetch.ui.bar.BarMode
import org.iloni.fetch.ui.bar.BrowserBar
import org.iloni.fetch.ui.bar.FIND_CLOSE_TAG
import org.iloni.fetch.ui.bar.FIND_COUNT_TAG
import org.iloni.fetch.ui.bar.FIND_FIELD_TAG
import org.iloni.fetch.ui.bar.FIND_NEXT_TAG
import org.iloni.fetch.ui.bar.GO_BUTTON_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.MINI_PILL_TAG
import org.iloni.fetch.ui.bar.PageChrome
import org.iloni.fetch.ui.bar.TAB_CHIP_CLOSE_TAG
import org.iloni.fetch.ui.bar.TAB_CHIP_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.TAB_MONOGRAM_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_NEW_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.tabs.TAB_GRID_TAG
import org.iloni.fetch.ui.tabs.TAB_SEGMENT_REGULAR_TAG
import org.iloni.fetch.ui.tabs.TAB_STRIP_STAND_IN_TAG
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * The Expanded tier's single bottom row (spec: Responsive tiers): the URL pill on either side,
 * the tab strip beside it, and every bar state, the menu and the swipe up from that row.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w1280dp-h800dp")
class ExpandedBarScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository()

    /** A width for the screen narrower than the window, as a split-screen divider leaves it. */
    private var screenWidth: Dp? by mutableStateOf(null)

    @After
    fun stopController() {
        scope.cancel()
    }

    private val tabs get() = controller.tabs.value

    private fun show(
        browserSettings: BrowserSettings = BrowserSettings(),
        window: WindowGeometry = TABLET,
    ) {
        settings.current.value = browserSettings
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = window,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                    downloads = testDownloadManager(scope),
                    modifier = screenWidth?.let { Modifier.width(it) } ?: Modifier,
                )
            }
        }
    }

    private fun load(
        url: String,
        title: String,
        text: String = "",
    ): FakeEngineSession {
        lateinit var session: FakeEngineSession
        compose.runOnIdle {
            controller.openSession().loadUrl(url)
            session = engine.session
            session.pageText = text
            session.finishLoading(title = title)
        }
        return session
    }

    /** Regular tabs with pages titled by [titles], the last one showing, and no blank tab. */
    private fun openTabs(vararg titles: String): List<String> {
        val ids = mutableListOf<String>()
        compose.runOnIdle {
            titles.forEach { title ->
                controller.openTab("https://${title.lowercase()}.example/")
                engine.session.finishLoading(title = title)
                ids += tabs.activeTabId!!
            }
            tabs.normalTabs.filter { it.id !in ids }.forEach { controller.closeTab(it.id) }
        }
        return ids
    }

    private fun chip(title: String) = compose.onNode(hasText(title) and hasTestTag(TAB_CHIP_TAG))

    private fun back() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    // The row

    @Test
    fun theUrlPillSitsOnTheRightAndTheStripFillsTheRestOfTheRow() {
        show()
        openTabs("One", "Two")
        val pill = bounds(BAR_TAG)
        val strip = bounds(TAB_STRIP_TAG)
        val row = root()

        assertNear(row.right - GUTTER.px(), pill.right)
        assertNear(GUTTER.px(), strip.left)
        assertNear(pill.left - 12.dp.px(), strip.right)
        assertNear(pill.bottom, strip.bottom)
        assertNear(pill.height, strip.height)
        // The 1248 dp row gives the URL pill a quarter of it; the strip holds every tab.
        assertNear(312.dp.px(), pill.width)
        // No private switch: the first chip starts the strip.
        compose.onNode(isToggleable()).assertDoesNotExist()
        assertNear(strip.left + 4.dp.px(), chipBounds("One").left)
        compose.onNodeWithTag(TAB_STRIP_NEW_TAG).assertIsDisplayed()
        compose.onAllNodesWithTag(TAB_CHIP_TAG).assertCountEquals(2)
        compose.onNodeWithTag(TAB_COUNT_TAG).assertDoesNotExist()
    }

    @Test
    fun onTheLeftTheUrlPillSwapsPlacesWithTheStrip() {
        show(BrowserSettings(urlPillSide = UrlPillSide.Left))
        openTabs("One", "Two")
        val pill = bounds(BAR_TAG)
        val strip = bounds(TAB_STRIP_TAG)

        assertNear(GUTTER.px(), pill.left)
        assertNear(root().right - GUTTER.px(), strip.right)
        assertNear(pill.right + 12.dp.px(), strip.left)
        assertNear(pill.bottom, strip.bottom)
    }

    // The strip

    @Test
    fun eachChipShowsItsTitleAndMonogramAndTheActiveOneIsSelected() {
        show()
        openTabs("One", "Two")
        chip("Two").assertIsSelected()
        chip("One").assertIsNotSelected()
        compose.onAllNodesWithTag(TAB_MONOGRAM_TAG, useUnmergedTree = true).assertCountEquals(2)
        compose
            .onNode(hasText("O") and hasAnyAncestor(hasTestTag(TAB_STRIP_TAG)), useUnmergedTree = true)
            .assertIsDisplayed()

        chip("One").performClick()
        chip("One").assertIsSelected()
        assertEquals("https://one.example/", tabs.activeTab?.url)
    }

    @Test
    fun aChipsCloseControlClosesThatTabAndLeavesTheActiveOne() {
        show()
        val ids = openTabs("One", "Two", "Three")
        val first = engine.sessions.first { it.state.value.title == "One" }

        compose.onNode(hasContentDescription("Close One") and hasTestTag(TAB_CHIP_CLOSE_TAG)).performClick()

        assertEquals(listOf(ids[1], ids[2]), tabs.normalTabs.map { it.id })
        assertEquals(ids[2], tabs.activeTabId)
        assertTrue("silent while it can be taken back", first.isShelved)
        chip("One").assertDoesNotExist()
        chip("Three").assertIsSelected()
    }

    @Test
    fun closingTheActiveChipShowsItsNeighbor() {
        show()
        val ids = openTabs("One", "Two")
        compose.onNode(hasContentDescription("Close Two") and hasTestTag(TAB_CHIP_CLOSE_TAG)).performClick()

        assertEquals(listOf(ids[0]), tabs.normalTabs.map { it.id })
        chip("One").assertIsSelected()
    }

    @Test
    fun theNewTabControlOpensATabInTheStripAndStartsEditing() {
        show()
        openTabs("One")
        compose.onNodeWithTag(TAB_STRIP_NEW_TAG).performClick()

        assertEquals(2, tabs.normalTabs.size)
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused().assertEditableText("")
        // The strip steps aside while the address is typed, and comes back with the new tab.
        compose.onNodeWithTag(TAB_STRIP_TAG).assertDoesNotExist()
        back()
        compose.onAllNodesWithTag(TAB_CHIP_TAG).assertCountEquals(2)
        chip("New tab").assertIsSelected()
    }

    @Test
    fun theStripShowsThePrivateSetWhileItIsShowingAndSwitchesOnlyElsewhere() {
        show()
        openTabs("One")
        compose.runOnIdle { controller.openTab("https://secret.example/", isPrivate = true) }
        compose.runOnIdle { engine.session.finishLoading(title = "Secret") }

        compose.onAllNodesWithTag(TAB_CHIP_TAG).assertCountEquals(1)
        chip("Secret").assertIsSelected()
        compose.onNode(isToggleable()).assertDoesNotExist()

        // Back to the regular set from the switcher, the strip follows.
        compose.onNodeWithTag(TAB_STRIP_TAG).performTouchInput { swipeUp(startY = bottom, endY = top - 200f) }
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
        compose.onNodeWithTag(TAB_SEGMENT_REGULAR_TAG).performClick()
        compose.onNode(hasText("One") and hasAnyAncestor(hasTestTag(TAB_GRID_TAG))).performClick()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        chip("One").assertIsSelected()
        chip("Secret").assertDoesNotExist()
    }

    @Test
    fun theStripKeepsTheActiveTabInViewAmongManyTabs() {
        show()
        val titles = (1..14).map { "Tab $it" }
        openTabs(*titles.toTypedArray())

        // The newest tab, at the end, is scrolled into view.
        chip("Tab 14").assertIsDisplayed().assertIsSelected()
        chip("Tab 1").assertDoesNotExist()
        val active = chipBounds("Tab 14")
        assertTrue(active.left >= bounds(TAB_STRIP_TAG).left)
        assertTrue(active.right <= bounds(TAB_STRIP_NEW_TAG).left)

        // Picking the first tab elsewhere (the switcher) brings it back into view.
        compose.runOnIdle { controller.selectTab(tabs.normalTabs.first().id) }
        chip("Tab 1").assertIsDisplayed().assertIsSelected()
        chip("Tab 14").assertDoesNotExist()
    }

    @Test
    fun manyTabsShrinkToTheirMinimumAndOnlyTheActiveOneKeepsItsCloseControl() {
        show()
        openTabs("One", "Two")
        compose.onAllNodesWithTag(TAB_CHIP_CLOSE_TAG).assertCountEquals(2)

        openTabs(*(1..14).map { "Tab $it" }.toTypedArray())
        compose.onAllNodesWithTag(TAB_CHIP_CLOSE_TAG).assertCountEquals(1)
        // The close control sits on the chip, which keeps its whole width.
        val active = chipBounds("Tab 14")
        val control = bounds(TAB_CHIP_CLOSE_TAG)
        assertNear(120.dp.px(), active.width)
        assertNear(active.right, control.right)
        assertTrue(control.left > active.left)

        // A tab without a close control can still be closed by assistive technology.
        val close =
            compose
                .onNode(hasText("Tab 13") and hasTestTag(TAB_CHIP_TAG))
                .fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
                .single { it.label == "Close Tab 13" }
        compose.runOnIdle { close.action() }
        assertTrue(tabs.normalTabs.none { it.title == "Tab 13" })
    }

    @Test
    @Config(qualifiers = "w520dp-h800dp")
    fun inANarrowBookWindowTheSlimUrlPillLeavesTheActiveChipWhole() {
        show(window = NARROW_BOOK)
        openTabs("One", "Two", "Three")

        // The row is 488 dp: the pill at its 240 dp minimum, the strip the remaining 236 dp.
        assertNear(240.dp.px(), bounds(BAR_TAG).width)
        assertNear(236.dp.px(), bounds(TAB_STRIP_TAG).width)
        val close = compose.onNodeWithTag(TAB_CHIP_CLOSE_TAG, useUnmergedTree = true)
        close.assertIsDisplayed()
        assertNear(48.dp.px(), close.boundsPx().width)
        assertTrue(chipBounds("Three").left >= bounds(TAB_STRIP_TAG).left - 1f)
        assertTrue(close.boundsPx().right <= bounds(TAB_STRIP_NEW_TAG).left + 1f)
    }

    @Test
    fun beforeTheTabsAreBackTheStripsStandInHasNothingToClose() {
        compose.setContent {
            FetchTheme {
                BrowserBar(
                    tier = LayoutTier.Expanded,
                    mode = BarMode.Browsing,
                    strategy = CollapseStrategy.Center,
                    side = UrlPillSide.Right,
                    page = PageChrome(tabTitle = "Example"),
                    editor = TextFieldValue(),
                    actions = BarActions(),
                )
            }
        }

        chip("Example").assertIsSelected()
        compose.onNodeWithTag(TAB_CHIP_CLOSE_TAG, useUnmergedTree = true).assertDoesNotExist()
        assertFalse(SemanticsActions.CustomActions in chip("Example").fetchSemanticsNode().config)
    }

    @Test
    fun aResizeWithinTheTierMovesThePillWithTheWindowSoItNeverCoversTheStrip() {
        show()
        load("https://example.com/", "Example")
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { screenWidth = 1100.dp }
        repeat(2) { compose.mainClock.advanceTimeByFrame() }

        // At once, not on the spring: the strip beside it already has its new width.
        val pill = bounds(BAR_TAG)
        assertNear(((1100.dp - GUTTER * 2) * 0.25f).px(), pill.width)
        assertTrue(bounds(TAB_STRIP_TAG).right <= pill.left)
    }

    // Bar states

    @Test
    fun scrollingCollapsesToTheMiniPillAndTheStripStepsAside() {
        show()
        val session = load("https://example.com/", "Example")
        scrollTo(session, 200, 400)

        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(TAB_STRIP_TAG).assertDoesNotExist()
        assertNear(root().center.x, bounds(BAR_TAG).center.x)

        scrollTo(session, 370)
        compose.onNodeWithTag(TAB_STRIP_TAG).assertIsDisplayed()
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()
    }

    @Test
    fun theSideStrategyCollapsesTowardTheUrlPillsSide() {
        show(BrowserSettings(collapseStrategy = CollapseStrategy.Side))
        val session = load("https://example.com/", "Example")
        scrollTo(session, 200, 400)
        assertNear(root().right - GUTTER.px(), bounds(BAR_TAG).right)

        compose.runOnIdle { settings.current.value = BrowserSettings(CollapseStrategy.Side, UrlPillSide.Left) }
        compose.waitForIdle()
        assertNear(GUTTER.px(), bounds(BAR_TAG).left)
    }

    @Test
    fun theHideStrategyTakesTheWholeRowAway() {
        show(BrowserSettings(collapseStrategy = CollapseStrategy.Hide))
        val session = load("https://example.com/", "Example")
        scrollTo(session, 200, 400)

        compose.onNodeWithTag(BAR_TAG).assertIsNotDisplayed()
        compose.onNodeWithTag(TAB_STRIP_TAG).assertDoesNotExist()
        scrollTo(session, 370)
        compose.onNodeWithTag(TAB_STRIP_TAG).assertIsDisplayed()
    }

    @Test
    fun editingWidensThePillIntoTheMiddleAndLoadsWhatIsTyped() {
        compose.runOnIdle {
            val clipboard = compose.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("link", "https://example.org/shared"))
        }
        show()
        val session = load("https://example.com/", "Example")
        compose.onNodeWithTag(ADDRESS_TAG).performClick()

        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused().assertEditableText("https://example.com/")
        compose.onNodeWithTag(TAB_STRIP_TAG).assertDoesNotExist()
        val editing = bounds(BAR_TAG)
        assertNear(root().center.x, editing.center.x)
        assertNear(640.dp.px(), editing.width)

        compose.onNodeWithContentDescription("Clear").performClick()
        compose.onNodeWithContentDescription("Paste").performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertEditableText("https://example.org/shared")
        compose.onNodeWithTag(GO_BUTTON_TAG).performClick()

        assertEquals("https://example.org/shared", session.loadedUrls.last())
        compose.onNodeWithTag(TAB_STRIP_TAG).assertIsDisplayed()
    }

    @Test
    fun findInPageWorksFromTheExpandedRow() {
        show(BrowserSettings(urlPillSide = UrlPillSide.Left))
        val session = load("https://example.com/", "Example", text = "fold, unfold, fold again")
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_FIND_TAG).performClick()

        compose.onNodeWithTag(FIND_FIELD_TAG).assertIsFocused().performTextInput("fold")
        compose.onNodeWithTag(FIND_COUNT_TAG).assertTextEquals("1/3")
        compose.onNodeWithTag(TAB_STRIP_TAG).assertDoesNotExist()
        assertNear(GUTTER.px(), bounds(BAR_TAG).left)
        compose.onNodeWithTag(FIND_NEXT_TAG).performClick()
        compose.onNodeWithTag(FIND_COUNT_TAG).assertTextEquals("2/3")

        compose.onNodeWithTag(FIND_CLOSE_TAG).performClick()
        compose.onNodeWithTag(FIND_FIELD_TAG).assertDoesNotExist()
        compose.onNodeWithTag(TAB_STRIP_TAG).assertIsDisplayed()
        assertEquals(1, session.findClears)
    }

    // The menu and gestures

    @Test
    fun theMenuOpensAboveTheUrlPillOnTheRight() {
        show()
        load("https://example.com/", "Example")
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        val menu = bounds(MENU_TAG)
        val pill = bounds(BAR_TAG)

        assertNear(pill.right, menu.right)
        assertNear(pill.top - 12.dp.px(), menu.bottom)
        compose.onNodeWithTag(MENU_DOWNLOADS_TAG).assertIsDisplayed()
    }

    @Test
    fun theMenuOpensAboveTheUrlPillsButtonOnTheLeft() {
        show(BrowserSettings(urlPillSide = UrlPillSide.Left))
        load("https://example.com/", "Example")
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        val menu = bounds(MENU_TAG)
        val pill = bounds(BAR_TAG)
        val button = bounds(MENU_BUTTON_TAG)

        // Wider than the pill, it starts where that does, clear of the window's edge, and is still over the button.
        assertNear(pill.left, menu.left)
        assertTrue(menu.right > pill.right)
        assertTrue(button.center.x in menu.left..menu.right)
        assertTrue(menu.bottom < pill.top)
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp")
    fun aShortLandscapeWindowIsCompactAndTheMenuFollowsTheCenteredPill() {
        show(window = PHONE_LANDSCAPE)
        load("https://example.com/", "Example")
        compose.onNodeWithTag(TAB_STRIP_TAG).assertDoesNotExist()
        compose.onNodeWithTag(TAB_COUNT_TAG).assertIsDisplayed()
        val pill = bounds(BAR_TAG)
        assertNear(root().center.x, pill.center.x)
        assertNear(560.dp.px(), pill.width)

        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        assertNear(pill.right, bounds(MENU_TAG).right)
    }

    @Test
    fun aMenuOpenAsTheBarLeavesStaysWhereItIs() {
        show()
        val session = load("https://example.com/", "Example")
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        val menu = bounds(MENU_TAG)
        val pill = bounds(BAR_TAG)

        compose.mainClock.autoAdvance = false
        compose.runOnIdle { session.update { it.copy(isFullScreen = true) } }
        repeat(4) { compose.mainClock.advanceTimeByFrame() }

        // The bar is on its way down; the menu does not follow it.
        assertTrue(bounds(BAR_TAG).top > pill.top)
        assertNear(menu.bottom, bounds(MENU_TAG).bottom)
        assertNear(menu.right, bounds(MENU_TAG).right)
    }

    @Test
    fun swipingUpOnTheUrlPillOpensTheSwitcherOnEitherSide() {
        show()
        openTabs("One", "Two")
        for (side in UrlPillSide.entries) {
            compose.runOnIdle { settings.current.value = BrowserSettings(urlPillSide = side) }
            compose.waitForIdle()
            // Sideways is the strip's job in this tier.
            compose.onNodeWithTag(BAR_TAG).performTouchInput { swipeRight() }
            assertEquals("Two", tabs.activeTab?.title)

            compose.onNodeWithTag(BAR_TAG).performTouchInput { swipeUp(startY = bottom, endY = top - 200f) }
            compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
            back()
            compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        }
    }

    @Test
    fun aSwipeUpThatWandersSidewaysFirstStillOpensTheSwitcherFromTheUrlPill() {
        show()
        openTabs("One", "Two")
        compose.onNodeWithTag(BAR_TAG).performTouchInput {
            down(center)
            moveBy(Offset(30.dp.toPx(), 0f))
            moveBy(Offset(0f, -40.dp.toPx()))
            moveBy(Offset(0f, -40.dp.toPx()))
            up()
        }

        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    @Test
    fun swipingUpOnTheStripOpensTheSwitcherWithoutTappingAChip() {
        show()
        openTabs("One", "Two")
        compose.onNodeWithTag(TAB_STRIP_TAG).performTouchInput { swipeUp(startY = bottom, endY = top - 200f) }

        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
        assertEquals("Two", tabs.activeTab?.title)
        assertEquals(2, tabs.normalTabs.size)
        back()

        // From a background chip too, which stays in the background.
        chip("One").performTouchInput { swipeUp(startY = bottom, endY = top - 200f) }
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
        assertEquals("Two", tabs.activeTab?.title)
    }

    @Test
    fun swipingDownOnTheStripOrTheUrlPillCollapsesTheRow() {
        show(BrowserSettings(gestures = BarGestures(swipeDown = SwipeDown.CollapseBar)))
        openTabs("One", "Two")
        for (node in listOf(compose.onNodeWithTag(TAB_STRIP_TAG), chip("One"), compose.onNodeWithTag(BAR_TAG))) {
            node.performTouchInput { swipeDown(startY = top + 1f, endY = bottom + 100f) }
            compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag(TAB_STRIP_TAG).assertDoesNotExist()
            assertEquals("Two", tabs.activeTab?.title)
            compose.onNodeWithTag(BAR_TAG, useUnmergedTree = true).performClick()
            compose.onNodeWithTag(TAB_STRIP_TAG).assertIsDisplayed()
        }
    }

    @Test
    fun theStripSlidesOffTheBottomEdgeWithTheSwitcherAndBackUpAsItCloses() {
        // Dragged, it would be on its way with the finger already.
        show(BrowserSettings(gestures = BarGestures(swipeUp = SwipeUp.TabSwitcher)))
        openTabs("One", "Two")
        val rest = compose.onNodeWithTag(TAB_STRIP_TAG).getBoundsInRoot()
        val screenBottom = compose.onRoot().getBoundsInRoot().bottom

        fun standIn() = compose.onNodeWithTag(TAB_STRIP_STAND_IN_TAG, useUnmergedTree = true)

        /** The stand-in's top each frame until the switcher settles, opening or closing. */
        fun tops(): List<Float> {
            val seen = mutableListOf<Float>()
            repeat(60) {
                compose.mainClock.advanceTimeByFrame()
                if (compose
                        .onAllNodesWithTag(
                            TAB_STRIP_STAND_IN_TAG,
                            useUnmergedTree = true,
                        ).fetchSemanticsNodes()
                        .isEmpty()
                ) {
                    return seen
                }
                seen += standIn().getBoundsInRoot().top.value
            }
            return seen
        }

        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(TAB_STRIP_TAG).performTouchInput { swipeUp(startY = bottom, endY = top - 200f) }
        val opening = tops()
        // It keeps the strip's place across the row and goes down, through the frames between.
        assertTrue(opening.any { it > rest.top.value + 4f && it < screenBottom.value - 4f })
        assertEquals(opening.sorted(), opening)
        assertTrue(opening.last() >= screenBottom.value - 1f)
        standIn().getBoundsInRoot().let {
            assertNear(rest.left.value, it.left.value)
            assertNear((rest.right - rest.left).value, (it.right - it.left).value)
        }

        back()
        val closing = tops()
        assertTrue(closing.any { it > rest.top.value + 4f && it < screenBottom.value - 4f })
        assertEquals(closing.sortedDescending(), closing)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        assertNear(
            rest.top.value,
            compose
                .onNodeWithTag(TAB_STRIP_TAG)
                .getBoundsInRoot()
                .top.value,
        )
    }

    @Test
    fun aSidewaysDragScrollsTheStripAndNeverOpensTheSwitcher() {
        show()
        openTabs(*(1..14).map { "Tab $it" }.toTypedArray())
        chip("Tab 1").assertDoesNotExist()

        compose.onNodeWithTag(TAB_STRIP_TAG).performTouchInput {
            swipe(
                start = Offset(width * 0.1f, centerY),
                end = Offset(width * 0.9f, centerY - 30f),
                durationMillis = 400,
            )
        }
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        assertEquals("Tab 14", tabs.activeTab?.title)
        // The list scrolled back toward its start, though the drag drifted up on the way.
        chip("Tab 3").assertIsDisplayed()
        chip("Tab 14").assertDoesNotExist()
    }

    @Test
    fun swipingUpOnTheStripOpensTheSwitcherWhileItStillGlides() {
        show()
        openTabs(*(1..40).map { "Tab $it" }.toTypedArray())
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(TAB_STRIP_TAG).performTouchInput {
            swipe(
                start = Offset(width * 0.2f, centerY),
                end = Offset(width * 0.4f, centerY),
                durationMillis = 60,
            )
        }

        fun places() = compose.onAllNodesWithTag(TAB_CHIP_TAG).fetchSemanticsNodes().map { it.boundsInRoot.left }
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        val before = places()
        compose.mainClock.advanceTimeByFrame()
        assertNotEquals(before, places())

        compose.onNodeWithTag(TAB_STRIP_TAG).performTouchInput {
            down(center)
            // A gliding list takes the first move at once, however small.
            moveBy(Offset(2f, -2f))
            repeat(10) { moveBy(Offset(0f, -20.dp.toPx())) }
            up()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    @Test
    fun assistiveTechnologyReachesTheSwitcherFromTheUrlPill() {
        show()
        openTabs("One", "Two")
        val actions = compose.onNodeWithTag(ADDRESS_TAG).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertTrue(actions.none { it.label == "Next tab" })

        compose.runOnIdle { actions.single { it.label == "Show all tabs" }.action() }
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    private fun scrollTo(
        session: FakeEngineSession,
        vararg positions: Int,
    ) {
        positions.forEach { y -> compose.runOnIdle { session.scrollTo(y) } }
        compose.waitForIdle()
    }

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag, useUnmergedTree = true).boundsPx()

    /** The chip's selectable surface, which spans the chip under its close control. */
    private fun chipBounds(title: String): Rect = chip(title).boundsPx()

    private fun SemanticsNodeInteraction.boundsPx(): Rect =
        getBoundsInRoot().let { Rect(it.left.px(), it.top.px(), it.right.px(), it.bottom.px()) }

    private fun root(): Rect =
        compose.onRoot().getBoundsInRoot().let { Rect(it.left.px(), it.top.px(), it.right.px(), it.bottom.px()) }

    private fun Dp.px(): Float = value * compose.activity.resources.displayMetrics.density

    private fun SemanticsNodeInteraction.assertEditableText(text: String) =
        this.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(text)))

    private fun assertNear(
        expected: Float,
        actual: Float,
    ) = assertTrue("expected $expected, was $actual", abs(expected - actual) <= 1.5f.dp.px())

    private companion object {
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
        val PHONE_LANDSCAPE = WindowGeometry(widthDp = 914f, heightDp = 411f)

        /** The unfolded Fold's inner screen at its largest display size: Expanded by its fold alone. */
        val NARROW_BOOK =
            WindowGeometry(
                widthDp = 520f,
                heightDp = 800f,
                folds = listOf(Fold(FoldOrientation.Vertical, FoldState.Flat)),
            )
        val GUTTER = 16.dp
    }
}
