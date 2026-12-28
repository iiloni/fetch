package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.data.settings.SwipeDown
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.keyboardMayLearn
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.ADDRESS_FILL_TAG
import org.iloni.fetch.ui.bar.ADDRESS_ROW_TAG
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.FIND_FIELD_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.MINI_PILL_TAG
import org.iloni.fetch.ui.bar.NAV_PILL_TAG
import org.iloni.fetch.ui.bar.SELECTION_COPY_TAG
import org.iloni.fetch.ui.bar.SELECTION_MORE_TAG
import org.iloni.fetch.ui.bar.TAB_CHIP_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_NEW_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_TAG
import org.iloni.fetch.ui.bar.barButtonTag
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.tabs.TAB_GRID_TAG
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Expanded tier's bar as one card, the tabs over the address (spec: Responsive tiers). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w1280dp-h800dp")
class TwoRowBarScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository(TWO_ROWS)
    private var window by mutableStateOf(TABLET)

    @After
    fun stopController() {
        scope.cancel()
    }

    private val tabs get() = controller.tabs.value

    private fun show(modifier: Modifier = Modifier) {
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = window,
                    modifier = modifier,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                    downloads = testDownloadManager(scope),
                )
            }
        }
    }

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
        compose.waitForIdle()
        return ids
    }

    private fun session(title: String): FakeEngineSession = engine.sessions.first { it.state.value.title == title }

    private fun scrollTo(
        session: FakeEngineSession,
        vararg positions: Int,
    ) {
        positions.forEach { y -> compose.runOnIdle { session.scrollTo(y) } }
        compose.waitForIdle()
    }

    private fun chip(title: String) = compose.onNode(hasText(title) and hasTestTag(TAB_CHIP_TAG))

    private fun back() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun bounds(tag: String): Rect =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private val root: Rect get() = compose.onRoot().fetchSemanticsNode().boundsInRoot

    private fun Dp.px() = with(compose.density) { toPx() }

    @Test
    fun theTabsStandOverTheAddressOnOneCardAsWideAsTheRow() {
        show()
        openTabs("One", "Two")
        val card = bounds(BAR_TAG)
        assertEquals(root.width - 32.dp.px(), card.width, 1f)
        assertEquals(112.dp.px(), card.height, 1f)

        val strip = bounds(TAB_STRIP_TAG)
        val address = bounds(ADDRESS_TAG)
        assertEquals(card.width, strip.width, 1f)
        assertTrue("$strip over $address", strip.top >= card.top && strip.center.y < address.top)
        assertTrue(address.width > card.width / 2)
        compose.onNodeWithTag(TAB_STRIP_NEW_TAG).assertIsDisplayed()
        compose.onNodeWithTag(TAB_COUNT_TAG).assertDoesNotExist()
        // Its own Back and Forward, so the floating pill has none left.
        for (action in listOf(BarAction.Back, BarAction.Forward, BarAction.Reload, BarAction.Bookmark)) {
            compose.onNodeWithTag(barButtonTag(action)).assertIsDisplayed()
        }
        compose.onNodeWithTag(NAV_PILL_TAG).assertDoesNotExist()
    }

    @Test
    fun theAddresssRowIsWellInsideTheCardAndInLineWithTheTabs() {
        show()
        openTabs("One", "Two")
        val card = bounds(BAR_TAG)
        val row = bounds(ADDRESS_ROW_TAG)
        for (gap in listOf(row.left - card.left, card.right - row.right, card.bottom - row.bottom)) {
            assertEquals(8.dp.px(), gap, 1f)
        }
        // Its buttons are at both ends.
        assertEquals(row.left, bounds(barButtonTag(BarAction.Back)).left, 1f)
        assertEquals(row.right, bounds(MENU_BUTTON_TAG).right, 1f)
        val tab = chip("One").fetchSemanticsNode().boundsInRoot
        assertEquals(row.left, tab.left, 1f)
        assertEquals(row.right, bounds(TAB_STRIP_NEW_TAG).right, 1f)
        assertTrue("$tab over $row", tab.bottom < row.top)
    }

    @Test
    fun theButtonsStandOutsideTheAddresssField() {
        show()
        openTabs("One")
        val row = bounds(ADDRESS_ROW_TAG)
        val field = bounds(ADDRESS_FILL_TAG)
        assertEquals(row.top, field.top, 1f)
        assertEquals(row.bottom, field.bottom, 1f)
        assertEquals(bounds(barButtonTag(BarAction.Reload)).right + 4.dp.px(), field.left, 1f)
        assertEquals(bounds(barButtonTag(BarAction.Bookmark)).left - 4.dp.px(), field.right, 1f)
        assertEquals("the address fills it", field, bounds(ADDRESS_TAG))
    }

    @Test
    fun withNoButtonsOnASideTheFieldReachesThatEndOfTheRow() {
        settings.current.value =
            TWO_ROWS.copy(customBarButtons = mapOf(BarForm.TwoRows to BarButtons(after = listOf(BarAction.Menu))))
        show()
        openTabs("One")
        val row = bounds(ADDRESS_ROW_TAG)
        assertEquals(row.left, bounds(ADDRESS_FILL_TAG).left, 1f)
        assertEquals(row.right - (48.dp + 4.dp).px(), bounds(ADDRESS_FILL_TAG).right, 1f)
    }

    @Test
    fun theFieldTakesTheRoomOfButtonsThatStepAsideAndHasWhatStandsInForTheAddress() {
        // As many as leave selected text no room beside them.
        val before = BarAction.entries.filterNot { it.isControl }.take(9)
        settings.current.value =
            TWO_ROWS.copy(
                customBarButtons = mapOf(BarForm.TwoRows to BarButtons(before, listOf(BarAction.Menu))),
            )
        window = WindowGeometry(widthDp = 680f, heightDp = 800f)
        show(Modifier.width(680.dp))
        openTabs("One")
        val row = bounds(ADDRESS_ROW_TAG)
        val field = bounds(ADDRESS_FILL_TAG)
        assertTrue("$field after its buttons", field.left > row.left + 48.dp.px())

        compose.runOnIdle { session("One").select("some text") }
        compose.waitForIdle()
        val wider = bounds(ADDRESS_FILL_TAG)
        assertEquals("no gap is left either", row.left, wider.left, 1f)
        assertEquals(field.right, wider.right, 1f)
        for (tag in listOf(SELECTION_COPY_TAG, SELECTION_MORE_TAG)) {
            val action = bounds(tag)
            assertTrue("$action in $wider", action.left >= wider.left && action.right <= wider.right)
        }

        compose.runOnIdle { session("One").select(null) }
        compose.waitForIdle()
        assertEquals(field, bounds(ADDRESS_FILL_TAG))
    }

    @Test
    fun theEngineIsToldOfAllOfTheCardsHeight() {
        show()
        openTabs("One")
        val room = 112.dp.px() + 24.dp.px()
        compose.runOnIdle {
            assertEquals(room, session("One").dynamicToolbarMaxHeight.toFloat(), 1f)
            assertEquals(room, session("One").visibleToolbarHeight.toFloat(), 1f)
        }

        compose.runOnIdle { settings.current.value = BrowserSettings(urlPillSide = UrlPillSide.Left) }
        compose.waitForIdle()
        // One row, and the Back and Forward pill over it.
        val oneRow = (56.dp + 24.dp + 48.dp + 12.dp).px()
        compose.runOnIdle { assertEquals(oneRow, session("One").dynamicToolbarMaxHeight.toFloat(), 1f) }
        compose.onNodeWithTag(NAV_PILL_TAG).assertExists()
        assertEquals(16.dp.px(), bounds(BAR_TAG).left, 1f)
    }

    @Test
    fun theCardKeepsItsWidthOnItsWayOut() {
        show()
        openTabs("One")

        // Its own size, as the glass cuts it off on its way to the pill.
        fun width() =
            compose
                .onNodeWithTag(ADDRESS_ROW_TAG)
                .fetchSemanticsNode()
                .size.width
        val field = width()
        compose.mainClock.autoAdvance = false
        settings.current.value = BrowserSettings()
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        assertEquals(field, width())
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag(ADDRESS_ROW_TAG).assertDoesNotExist()
    }

    @Test
    fun tabsAreSwitchedAndOpenedOnTheCard() {
        show()
        openTabs("One", "Two")
        chip("One").performClick()
        chip("One").assertIsSelected()
        compose.onNodeWithTag(TAB_STRIP_NEW_TAG).performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused()
        assertEquals(3, tabs.normalTabs.size)
    }

    @Test
    fun editingAndFindingAreThePillInTheMiddle() {
        show()
        openTabs("One")
        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused()
        compose.onNodeWithTag(TAB_STRIP_TAG).assertDoesNotExist()
        assertEquals(56.dp.px(), bounds(BAR_TAG).height, 1f)
        assertEquals(root.center.x, bounds(BAR_TAG).center.x, 1f)
        back()
        assertEquals(112.dp.px(), bounds(BAR_TAG).height, 1f)

        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        val menu = bounds(MENU_TAG)
        assertTrue("over the card", menu.bottom < bounds(BAR_TAG).top)
        compose.onNodeWithTag(MENU_FIND_TAG).performClick()
        compose.onNodeWithTag(FIND_FIELD_TAG).assertIsFocused()
        assertEquals(root.center.x, bounds(BAR_TAG).center.x, 1f)
    }

    @Test
    fun whatIsTypedFromAPrivateTabsCardIsNotLearnedFrom() {
        show()
        openTabs("One")
        compose.runOnIdle { controller.openTab("https://secret.example/", isPrivate = true) }
        compose.runOnIdle { engine.session.finishLoading(title = "Secret") }
        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        assertFalse(compose.keyboardMayLearn())
        back()
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_FIND_TAG).performClick()
        assertFalse(compose.keyboardMayLearn())
    }

    @Test
    fun scrollingCollapsesTheCardAndBringsItBack() {
        show()
        openTabs("One")
        scrollTo(session("One"), 200, 400)
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(TAB_STRIP_TAG).assertDoesNotExist()
        scrollTo(session("One"), 370)
        compose.onNodeWithTag(TAB_STRIP_TAG).assertIsDisplayed()
    }

    @Test
    fun aSwipeUpAnywhereOnTheCardOpensTheSwitcher() {
        show()
        openTabs("One", "Two")
        for (tag in listOf(ADDRESS_TAG, TAB_STRIP_TAG, barButtonTag(BarAction.Reload))) {
            compose.onNodeWithTag(tag).performTouchInput { swipeUp(startY = bottom, endY = top - 200f) }
            compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
            assertEquals("Two", tabs.activeTab?.title)
            compose.onNode(hasText("Two") and hasAnyAncestor(hasTestTag(TAB_GRID_TAG))).performClick()
            compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        }
        assertEquals(0, session("Two").reloads)
        assertEquals(112.dp.px(), bounds(BAR_TAG).height, 1f)
    }

    @Test
    fun aSwipeDownAnywhereOnTheCardCollapsesIt() {
        show()
        settings.current.value = TWO_ROWS.copy(gestures = BarGestures(swipeDown = SwipeDown.CollapseBar))
        openTabs("One", "Two")
        for (tag in listOf(ADDRESS_TAG, TAB_STRIP_TAG, barButtonTag(BarAction.Reload))) {
            compose.onNodeWithTag(tag).performTouchInput { swipeDown(startY = top + 1f, endY = bottom + 100f) }
            compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag(TAB_STRIP_TAG).assertDoesNotExist()
            assertEquals("Two", tabs.activeTab?.title)
            compose.onNodeWithTag(BAR_TAG, useUnmergedTree = true).performClick()
            compose.onNodeWithTag(TAB_STRIP_TAG).assertIsDisplayed()
        }
        assertEquals(0, session("Two").reloads)
    }

    @Test
    fun aTabHeldAndDraggedOutOfTheCardOpensInSplitView() {
        show()
        val (one, two) = openTabs("One", "Two")
        val from = chip("One").fetchSemanticsNode().boundsInRoot
        val to = Offset(root.width * 0.92f, root.height * 0.4f)
        chip("One").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            val way = to - from.topLeft - center
            repeat(10) { moveBy(way / 10f) }
            up()
        }
        compose.waitForIdle()
        assertEquals(two, tabs.split?.firstId)
        assertEquals(one, tabs.split?.secondId)
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        compose.onNodeWithTag(TAB_STRIP_TAG).assertIsDisplayed()
    }

    @Test
    fun foldedItIsThePhonesPillAndUnfoldedTheCardAgain() {
        show()
        openTabs("One", "Two")
        compose.runOnIdle { window = PHONE }
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_STRIP_TAG).assertDoesNotExist()
        compose.onNodeWithTag(TAB_COUNT_TAG).assertIsDisplayed()
        compose.onNodeWithTag(barButtonTag(BarAction.Reload)).assertDoesNotExist()
        assertEquals(56.dp.px(), bounds(BAR_TAG).height, 1f)

        compose.runOnIdle { window = TABLET }
        compose.waitForIdle()
        assertEquals(112.dp.px(), bounds(BAR_TAG).height, 1f)
        assertEquals(root.width - 32.dp.px(), bounds(BAR_TAG).width, 1f)
        chip("Two").assertIsSelected()
    }

    private companion object {
        val TWO_ROWS = BrowserSettings(expandedBarStyle = ExpandedBarStyle.TwoRows)
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
    }
}
