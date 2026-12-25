package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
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
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.CompactBarStyle
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.media.MediaPlaybackTracker
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.keyboardMayLearn
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.ADDRESS_ROW_TAG
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.FIND_FIELD_TAG
import org.iloni.fetch.ui.bar.LOWER_ROW_TAG
import org.iloni.fetch.ui.bar.MEDIA_BUTTON_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.MINI_PILL_TAG
import org.iloni.fetch.ui.bar.NAV_BACK_TAG
import org.iloni.fetch.ui.bar.NAV_FORWARD_TAG
import org.iloni.fetch.ui.bar.NAV_PILL_TAG
import org.iloni.fetch.ui.bar.PRIVATE_INDICATOR_TAG
import org.iloni.fetch.ui.bar.SELECTION_COPY_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_TAG
import org.iloni.fetch.ui.bar.barButtonTag
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Compact tier's bar as one card, the address over a row of buttons (spec: Responsive tiers). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class PhoneCardScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository(TWO_ROWS)
    private val tracker = MediaPlaybackTracker(scope, controller.session)
    private var window by mutableStateOf(PHONE)

    @After
    fun stopController() {
        scope.cancel()
    }

    private val tabs get() = controller.tabs.value

    private fun show(
        geometry: WindowGeometry = PHONE,
        reducedMotion: Boolean = false,
        change: (BrowserSettings) -> BrowserSettings = { it },
    ) {
        window = geometry
        settings.current.value = change(TWO_ROWS)
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = window,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                    downloads = testDownloadManager(scope),
                    media = tracker.also { it.start() },
                )
            }
        }
    }

    private fun open(vararg titles: String): FakeEngineSession {
        for (title in titles) {
            compose.runOnIdle {
                val blank = tabs.normalTabs.firstOrNull { it.isBlank }
                controller.openTab("https://${title.lowercase()}.example/")
                engine.session.finishLoading(title = title)
                blank?.let { controller.closeTab(it.id) }
            }
            compose.waitForIdle()
        }
        return engine.session
    }

    private fun scrollTo(
        session: FakeEngineSession,
        vararg positions: Int,
    ) {
        positions.forEach { y -> compose.runOnIdle { session.scrollTo(y) } }
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun node(tag: String): SemanticsNodeInteraction = compose.onNodeWithTag(tag)

    private fun button(action: BarAction) = node(barButtonTag(action))

    private fun bounds(tag: String): Rect =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private val root: Rect get() = compose.onRoot().fetchSemanticsNode().boundsInRoot

    private fun Dp.px() = with(compose.density) { toPx() }

    private fun assertIsCard() {
        assertEquals(112.dp.px(), bounds(BAR_TAG).height, 1f)
        node(LOWER_ROW_TAG).assertIsDisplayed()
    }

    private fun assertIsPill() {
        assertEquals(56.dp.px(), bounds(BAR_TAG).height, 1f)
        node(LOWER_ROW_TAG).assertDoesNotExist()
    }

    @Test
    fun theAddressHasARowOverTheButtonsAndThereAreNoTabs() {
        show()
        open("One", "Two")
        assertIsCard()
        val bar = bounds(BAR_TAG)
        val address = bounds(ADDRESS_TAG)
        val lower = listOf(BarAction.Back, BarAction.Forward, BarAction.Share).map { bounds(barButtonTag(it)) }
        val controls = listOf(TAB_COUNT_TAG, MENU_BUTTON_TAG).map(::bounds)
        for ((left, right) in (lower + controls).zipWithNext()) {
            assertTrue("$left before $right", left.right <= right.left)
            assertEquals("in one line", left.center.y, right.center.y, 1f)
        }
        assertTrue((lower + controls).all { it.top >= address.bottom && it.left >= bar.left && it.right <= bar.right })
        assertTrue("most of the row", address.width > bar.width * 0.7f)
        assertEquals("beside the address", address.center.y, bounds(barButtonTag(BarAction.Reload)).center.y, 1f)
        node(TAB_STRIP_TAG).assertDoesNotExist()
        node(NAV_PILL_TAG).assertDoesNotExist()
    }

    @Test
    fun theNewTabPageHasRoomForTheCardAtOnceAtLaunch() {
        compose.mainClock.autoAdvance = false
        show()
        // The stored settings are read by then, and a spring has only just set off.
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        val early = bounds(WORDMARK_TAG)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertIsCard()
        assertEquals(bounds(WORDMARK_TAG).top, early.top, 0.5f)
    }

    @Test
    fun theAddresssRowIsOneFieldWellInsideTheCard() {
        show()
        open("One")
        val bar = bounds(BAR_TAG)
        val field = bounds(ADDRESS_ROW_TAG)
        for (gap in listOf(field.left - bar.left, bar.right - field.right, field.top - bar.top)) {
            assertEquals(8.dp.px(), gap, 1f)
        }
        // Reload is in it, at its end, as in the address itself.
        assertEquals(field.right, bounds(barButtonTag(BarAction.Reload)).right, 1f)
        assertEquals(field.left, bounds(ADDRESS_TAG).left, 1f)
        assertTrue(bounds(LOWER_ROW_TAG).top >= field.bottom)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp", fontScale = 2f)
    fun theNarrowestPhoneFitsItsFirstButtonsWithTheLargestText() {
        show(WindowGeometry(widthDp = 320f, heightDp = 640f))
        open("One")
        assertIsCard()
        val bar = bounds(BAR_TAG)
        for (tag in FIRST.map(::barButtonTag) + TAB_COUNT_TAG + MENU_BUTTON_TAG) {
            node(tag).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            assertTrue(tag, bounds(tag).left >= bar.left && bounds(tag).right <= bar.right)
        }
        assertTrue(bounds(ADDRESS_TAG).width >= 144.dp.px())
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun whatDoesNotFitIsInTheMenu() {
        val many = listOf(BarAction.Share, BarAction.History, BarAction.Bookmarks, BarAction.NewTab, BarAction.Reload)
        show(WindowGeometry(widthDp = 320f, heightDp = 640f)) {
            it.with(BarButtons(below = many + BarAction.Tabs + BarAction.Menu))
        }
        open("One")
        button(BarAction.Bookmarks).assertIsDisplayed()
        button(BarAction.NewTab).assertDoesNotExist()
        node(TAB_COUNT_TAG).assertIsDisplayed()
        node(MENU_BUTTON_TAG).performClick()
        // What does fit is there too, in its usual place.
        for (tag in listOf(
            MENU_RELOAD_TAG,
            MENU_NEW_TAB_TAG,
            MENU_SHARE_TAG,
            MENU_HISTORY_TAG,
        )) {
            node(tag).assertExists()
        }
        // Over the whole card, and with no pill of their own for what is in the menu but Back and Forward.
        assertTrue(bounds(MENU_TAG).bottom < bounds(BAR_TAG).top)
    }

    @Test
    fun backAndForwardWorkFromTheRowAndFloatOverTheCardOnceTheyAreOffIt() {
        show()
        val session = open("One")
        compose.runOnIdle { session.loadUrl("https://one.example/2") }
        compose.runOnIdle { session.finishLoading(title = "Next") }
        button(BarAction.Forward).assertExists()
        button(BarAction.Back).performClick()
        compose.runOnIdle { assertEquals("https://one.example/", session.state.value.url) }
        button(BarAction.Forward).performClick()
        compose.runOnIdle { assertEquals("https://one.example/2", session.state.value.url) }

        settings.current.value =
            settings.current.value.with(BarForm.PhoneCard.defaultButtons.without(BarAction.Forward))
        compose.waitForIdle()
        node(NAV_FORWARD_TAG).assertIsNotEnabled()
        node(NAV_BACK_TAG).assertDoesNotExist()
        assertTrue(bounds(NAV_PILL_TAG).bottom < bounds(BAR_TAG).top)
        compose.runOnIdle { assertEquals((112 + 24 + 60).dp.px(), session.visibleToolbarHeight.toFloat(), 1f) }
    }

    @Test
    fun theEngineIsToldOfAllOfTheCardAndOfThePillAgain() {
        show()
        val session = open("One")
        compose.runOnIdle {
            assertEquals(136.dp.px(), session.dynamicToolbarMaxHeight.toFloat(), 1f)
            assertEquals(136.dp.px(), session.visibleToolbarHeight.toFloat(), 1f)
        }
        settings.current.value = BrowserSettings()
        compose.waitForIdle()
        assertIsPill()
        // With Back and Forward over it, one row covers more of the page.
        compose.runOnIdle { assertEquals(140.dp.px(), session.dynamicToolbarMaxHeight.toFloat(), 1f) }
        node(NAV_PILL_TAG).assertIsDisplayed()
    }

    @Test
    fun editingFindingAndScrollingAreTheSamePillAsEver() {
        show()
        val session = open("One")
        node(ADDRESS_TAG).performClick()
        node(ADDRESS_FIELD_TAG).assertIsFocused()
        assertIsPill()
        back()
        assertIsCard()

        node(MENU_BUTTON_TAG).performClick()
        node(MENU_FIND_TAG).performClick()
        node(FIND_FIELD_TAG).assertIsFocused()
        assertIsPill()
        back()
        assertIsCard()

        scrollTo(session, 200, 400)
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertIsDisplayed()
        node(LOWER_ROW_TAG).assertDoesNotExist()
        compose.runOnIdle { assertEquals(72.dp.px(), session.visibleToolbarHeight.toFloat(), 1f) }
        scrollTo(session, 370)
        assertIsCard()

        settings.current.value = TWO_ROWS.copy(collapseStrategy = CollapseStrategy.Hide)
        scrollTo(session, 600, 800)
        assertTrue("all of it is gone", bounds(BAR_TAG).let { it.isEmpty || it.top >= root.bottom - 1f })
        scrollTo(session, 700)
        assertIsCard()
    }

    @Test
    fun aSwipeUpFromEitherRowOpensTheSwitcher() {
        show()
        open("One", "Two")
        for (tag in listOf(ADDRESS_TAG, barButtonTag(BarAction.Back), TAB_COUNT_TAG)) {
            node(tag).performTouchInput { swipeUp(startY = bottom, endY = top - 300f) }
            node(TAB_SWITCHER_TAG).assertIsDisplayed()
            back()
            node(TAB_SWITCHER_TAG).assertDoesNotExist()
            assertIsCard()
        }
        assertEquals("Two", tabs.activeTab?.title)
    }

    @Test
    fun aSwipeSidewaysOverTheButtonsSwitchesTabsAndTapsNone() {
        show()
        val session = open("One", "Two")
        val from = bounds(barButtonTag(BarAction.Share)).center - bounds(BAR_TAG).topLeft
        node(BAR_TAG).performTouchInput { swipe(from, from + Offset(160.dp.toPx(), 0f)) }
        compose.runOnIdle { assertEquals("One", tabs.activeTab?.title) }
        val reload = bounds(barButtonTag(BarAction.Reload)).center - bounds(BAR_TAG).topLeft
        node(BAR_TAG).performTouchInput { swipe(reload, reload - Offset(160.dp.toPx(), 0f)) }
        compose.runOnIdle {
            assertEquals("Two", tabs.activeTab?.title)
            assertEquals(0, session.reloads)
        }
        node(TAB_SWITCHER_TAG).assertDoesNotExist()
    }

    @Test
    fun aTapBetweenTwoButtonsDoesNothing() {
        show()
        open("One", "Two")
        val back = bounds(barButtonTag(BarAction.Back))
        val forward = bounds(barButtonTag(BarAction.Forward))
        val between = Offset((back.right + forward.left) / 2, back.center.y) - bounds(BAR_TAG).topLeft
        node(BAR_TAG).performTouchInput { click(between) }
        assertIsCard()
        node(ADDRESS_FIELD_TAG).assertDoesNotExist()
        assertEquals("Two", tabs.activeTab?.title)
    }

    @Test
    fun selectedTextTakesTheAddressAndLeavesTheButtons() {
        show()
        val session = open("One")
        compose.runOnIdle { session.select("some text") }
        compose.waitForIdle()
        node(ADDRESS_TAG).assertDoesNotExist()
        node(SELECTION_COPY_TAG).assertIsDisplayed()
        for (tag in FIRST.map(::barButtonTag) + TAB_COUNT_TAG + MENU_BUTTON_TAG) node(tag).assertIsDisplayed()
        assertIsCard()
        assertEquals(
            "in the address's row",
            bounds(SELECTION_COPY_TAG).center.y,
            bounds(barButtonTag(BarAction.Reload)).center.y,
            1f,
        )
    }

    @Test
    fun aSmallBarComesBackForSelectedTextAsAPillWithItsControls() {
        show()
        val session = open("One")
        scrollTo(session, 200, 400)
        compose.runOnIdle { session.select("some text") }
        compose.waitForIdle()
        assertIsPill()
        node(SELECTION_COPY_TAG).assertIsDisplayed()
        node(TAB_COUNT_TAG).assertIsDisplayed()
        node(MENU_BUTTON_TAG).assertIsDisplayed()
        button(BarAction.Share).assertDoesNotExist()
        compose.runOnIdle { session.select(null) }
        compose.waitForIdle()
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun mediaHasItsButtonBeforeTheAddressAndNoneSteps() {
        show()
        val session = open("One")
        compose.runOnIdle { session.updateMedia { it.copy(isActive = true, isPlaying = true) } }
        compose.waitForIdle()
        val media = bounds(MEDIA_BUTTON_TAG)
        assertEquals(bounds(ADDRESS_TAG).center.y, media.center.y, 1f)
        assertTrue(media.right <= bounds(ADDRESS_TAG).left + 1f)
        for (action in FIRST) button(action).assertIsDisplayed()
    }

    @Test
    fun privateBrowsingMarksTheCountAndTeachesTheKeyboardNothing() {
        show()
        open("One")
        compose.runOnIdle { controller.openTab("https://secret.example/", isPrivate = true) }
        compose.runOnIdle { engine.session.finishLoading(title = "Secret") }
        compose.waitForIdle()
        assertIsCard()
        compose.onNodeWithTag(PRIVATE_INDICATOR_TAG, useUnmergedTree = true).assertIsDisplayed()
        node(ADDRESS_TAG).performClick()
        assertFalse(compose.keyboardMayLearn())
    }

    @Test
    fun withReducedMotionItIsTheSame() {
        show(reducedMotion = true)
        open("One")
        assertIsCard()
        settings.current.value = BrowserSettings()
        compose.waitForIdle()
        assertIsPill()
    }

    @Test
    fun onItsSideAPhoneHasThePillAndItsButtons() {
        show()
        open("One")
        compose.runOnIdle { window = WindowGeometry(widthDp = 914f, heightDp = 411f) }
        compose.waitForIdle()
        assertIsPill()
        button(BarAction.Share).assertDoesNotExist()
        node(NAV_PILL_TAG).assertIsDisplayed()
        compose.runOnIdle { window = PHONE }
        compose.waitForIdle()
        assertIsCard()
    }

    @Test
    @Config(qualifiers = "w841dp-h914dp")
    fun aFoldGoesFromEitherLayoutToEitherOther() {
        show()
        open("One", "Two")
        for (folded in CompactBarStyle.entries) {
            for (unfolded in ExpandedBarStyle.entries) {
                compose.runOnIdle {
                    settings.current.value = BrowserSettings(compactBarStyle = folded, expandedBarStyle = unfolded)
                }
                repeat(2) {
                    compose.runOnIdle { window = PHONE }
                    compose.waitForIdle()
                    if (folded == CompactBarStyle.TwoRows) assertIsCard() else assertIsPill()
                    node(TAB_STRIP_TAG).assertDoesNotExist()
                    node(TAB_COUNT_TAG).assertIsDisplayed()

                    compose.runOnIdle { window = UNFOLDED }
                    compose.waitForIdle()
                    node(TAB_STRIP_TAG).assertIsDisplayed()
                    node(LOWER_ROW_TAG).assertDoesNotExist()
                    val height = if (unfolded == ExpandedBarStyle.TwoRows) 112.dp else 56.dp
                    assertEquals("$folded $unfolded", height.px(), bounds(BAR_TAG).height, 1f)
                }
            }
        }
        assertEquals("Two", tabs.activeTab?.title)
    }

    @Test
    fun aFoldKeepsWhatIsBeingTyped() {
        show()
        open("One")
        node(ADDRESS_TAG).performClick()
        compose.runOnIdle { window = UNFOLDED }
        compose.waitForIdle()
        node(ADDRESS_FIELD_TAG).assertIsFocused()
        compose.runOnIdle { window = PHONE }
        compose.waitForIdle()
        node(ADDRESS_FIELD_TAG).assertIsFocused()
        back()
        assertIsCard()
    }

    private companion object {
        val TWO_ROWS = BrowserSettings(compactBarStyle = CompactBarStyle.TwoRows)
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val UNFOLDED = WindowGeometry(widthDp = 841f, heightDp = 914f)
        val FIRST = listOf(BarAction.Reload, BarAction.Back, BarAction.Forward, BarAction.Share)

        fun BrowserSettings.with(buttons: BarButtons) = copy(customBarButtons = mapOf(BarForm.PhoneCard to buttons))
    }
}
