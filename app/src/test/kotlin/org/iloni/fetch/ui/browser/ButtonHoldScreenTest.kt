package org.iloni.fetch.ui.browser

import android.app.DownloadManager
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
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
import org.iloni.fetch.core.data.settings.ButtonHold
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.data.settings.TabCountHold
import org.iloni.fetch.core.data.settings.holds
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.keyboardMayLearn
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.HOLD_TOOLTIP_TAG
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.barButtonTag
import org.iloni.fetch.ui.library.FakeBookmarkRepository
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.LIBRARY_SEARCH_TAG
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.settings.SettingsPage
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What holding the user's own buttons does (spec: Buttons on the bar), end to end on the screen. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w448dp-h914dp")
class ButtonHoldScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val bookmarks = FakeBookmarkRepository()
    private val settings = FakeSettingsRepository()
    private val opened = mutableListOf<SettingsPage>()
    private var window by mutableStateOf(PHONE)
    private val played = mutableListOf<HapticFeedbackType>()
    private val haptics =
        object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                played += hapticFeedbackType
            }
        }

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(
        vararg buttons: BarAction,
        gestures: BarGestures = BarGestures(),
    ) {
        use(*buttons, gestures = gestures)
        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                FetchTheme {
                    BrowserScreen(
                        controller = controller,
                        settings = settings,
                        window = window,
                        shortcuts = FakeShortcutRepository(),
                        library = fakeLibrary(bookmarks, FakeHistoryRepository(emptyList())),
                        downloads = testDownloadManager(scope),
                        onOpenSettings = { opened += it },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    /** [buttons] after the address on every bar, before its own controls. */
    private fun use(
        vararg buttons: BarAction,
        gestures: BarGestures = BarGestures(),
        style: ExpandedBarStyle = ExpandedBarStyle.OneRow,
    ) {
        val after = buttons.toList()
        settings.current.value =
            BrowserSettings(
                customBarButtons =
                    mapOf(
                        BarForm.Pill to BarButtons(after = after + BarAction.Tabs + BarAction.Menu),
                        BarForm.OneRow to BarButtons(after = after + BarAction.Menu),
                        BarForm.TwoRows to BarButtons(before = after, after = listOf(BarAction.Menu)),
                    ),
                gestures = gestures,
                expandedBarStyle = style,
            )
    }

    private fun load(isPrivate: Boolean = false): FakeEngineSession {
        lateinit var session: FakeEngineSession
        compose.runOnIdle {
            if (isPrivate) controller.openTab(PAGE, isPrivate = true) else controller.openSession().loadUrl(PAGE)
            session = engine.session
            session.finishLoading(title = "A page")
        }
        compose.waitForIdle()
        return session
    }

    private val tabs get() = controller.tabs.value

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    private fun button(action: BarAction) = node(barButtonTag(action))

    private fun hold(action: BarAction) {
        played.clear()
        button(action).performTouchInput { longClick() }
        compose.waitForIdle()
    }

    private fun holdLabel(tag: String): String? =
        node(tag)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.OnLongClick)
            ?.label

    private fun holdLabel(action: BarAction) = holdLabel(barButtonTag(action))

    private fun choosing(
        button: BarAction,
        hold: ButtonHold,
    ) = BarGestures().withButtonHold(button, hold)

    private fun assertOneHaptic() = assertEquals(listOf(HapticFeedbackType.LongPress), played)

    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    // The page

    @Test
    fun holdingReloadIsAHardReloadAndSaysSo() {
        show(BarAction.Reload)
        val session = load()
        assertEquals("Hard reload", holdLabel(BarAction.Reload))
        button(BarAction.Reload).assertContentDescriptionEquals("Reload")
        compose.mainClock.autoAdvance = false
        button(BarAction.Reload).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_000)
        node(HOLD_TOOLTIP_TAG).assertTextEquals("Hard reload")
        button(BarAction.Reload).performTouchInput { up() }
        compose.mainClock.advanceTimeBy(2_000)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        node(HOLD_TOOLTIP_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, session.hardReloads)
            // Letting go neither reloads again nor stops it.
            assertEquals(1, session.reloads)
            assertEquals(0, session.stops)
            assertOneHaptic()
        }
    }

    @Test
    fun holdingShareCopiesTheAddress() {
        show(BarAction.Share)
        load(isPrivate = true)
        hold(BarAction.Share)
        val clip = compose.activity.getSystemService(ClipboardManager::class.java).primaryClip!!
        assertEquals(PAGE, clip.getItemAt(0).text)
        assertTrue(clip.description.extras.getBoolean("android.content.extra.IS_SENSITIVE"))
        assertNull(shadowOf(compose.activity).nextStartedActivity)
        assertOneHaptic()
    }

    @Test
    fun aPageStillOnItsWayIsNotReloadedAway() {
        show(BarAction.Reload)
        lateinit var session: FakeEngineSession
        compose.runOnIdle {
            session = controller.openSession() as FakeEngineSession
            // Its first page has yet to answer, so a reload would be one of the blank page before it.
            session.update { it.copy(isLoading = true) }
        }
        compose.waitForIdle()
        button(BarAction.Reload).assertContentDescriptionEquals("Stop")
        assertNull(holdLabel(BarAction.Reload))
        hold(BarAction.Reload)
        compose.runOnIdle {
            assertEquals(0, session.hardReloads)
            assertEquals(1, session.stops)
        }
    }

    // Bookmarks and History

    @Test
    fun theStarOpensBookmarksAndTheBookmarksButtonBookmarksThePage() {
        show(BarAction.Bookmark, BarAction.Bookmarks)
        load()
        hold(BarAction.Bookmark)
        node(BOOKMARKS_SHEET_TAG).assertExists()
        node(LIBRARY_SEARCH_TAG).assertIsNotFocused()
        assertOneHaptic()
        back()
        compose.runOnIdle { assertTrue(bookmarks.state.value.isEmpty()) }

        hold(BarAction.Bookmarks)
        node(BOOKMARKS_SHEET_TAG).assertDoesNotExist()
        assertOneHaptic()
        compose.runOnIdle { assertEquals(listOf(PAGE), bookmarks.state.value.map { it.url }) }
        button(BarAction.Bookmark).assertContentDescriptionEquals("Remove bookmark")

        // It never takes a bookmark away: there is only the tap left.
        assertNull(holdLabel(BarAction.Bookmarks))
        hold(BarAction.Bookmarks)
        node(BOOKMARKS_SHEET_TAG).assertExists()
        compose.runOnIdle { assertEquals(1, bookmarks.state.value.size) }
    }

    @Test
    fun aSearchOpensTheSheetWithTheKeyboardUpAndPrivatelyInAPrivateTab() {
        show(
            BarAction.History,
            BarAction.Bookmark,
            gestures = choosing(BarAction.Bookmark, ButtonHold.SearchBookmarks),
        )
        for (isPrivate in listOf(false, true)) {
            load(isPrivate)
            for ((button, sheet) in listOf(
                BarAction.History to HISTORY_SHEET_TAG,
                BarAction.Bookmark to BOOKMARKS_SHEET_TAG,
            )) {
                hold(button)
                node(sheet).assertExists()
                node(LIBRARY_SEARCH_TAG).assertIsFocused()
                assertEquals(!isPrivate, compose.keyboardMayLearn())
                assertOneHaptic()
                back()
                node(sheet).assertDoesNotExist()
            }
        }
        // A tap opens it as ever.
        button(BarAction.History).performClick()
        node(LIBRARY_SEARCH_TAG).assertIsNotFocused()
        assertEquals(HapticFeedbackType.ContextClick, played.last())
    }

    // Tabs

    @Test
    fun theNewTabButtonsHaveTheOtherKindAndTheSwitcher() {
        show(BarAction.NewTab, BarAction.NewPrivateTab)
        load()
        hold(BarAction.NewTab)
        node(ADDRESS_FIELD_TAG).assertExists()
        compose.runOnIdle {
            assertTrue(tabs.isPrivate)
            assertEquals(1, tabs.privateTabs.size)
        }
        back()
        assertEquals("Switch to regular tabs", holdLabel(BarAction.NewPrivateTab))
        hold(BarAction.NewPrivateTab)
        compose.runOnIdle {
            assertFalse(tabs.isPrivate)
            assertEquals(1, tabs.privateTabs.size)
        }

        compose.runOnIdle {
            use(
                BarAction.NewTab,
                BarAction.NewPrivateTab,
                gestures = choosing(BarAction.NewTab, ButtonHold.TabSwitcher),
            )
        }
        compose.waitForIdle()
        hold(BarAction.NewTab)
        node(TAB_SWITCHER_TAG).assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, tabs.normalTabs.size) }
    }

    @Test
    fun holdingHomeOpensANewTabInTheModeShowing() {
        show(BarAction.Home)
        for (isPrivate in listOf(false, true)) {
            load(isPrivate)
            assertEquals(if (isPrivate) "New private tab" else "New tab", holdLabel(BarAction.Home))
            hold(BarAction.Home)
            node(ADDRESS_FIELD_TAG).assertIsFocused()
            assertOneHaptic()
            compose.runOnIdle {
                assertEquals(isPrivate, tabs.isPrivate)
                // The page keeps its own tab.
                assertEquals(2, (if (isPrivate) tabs.privateTabs else tabs.normalTabs).size)
            }
            back()
        }
    }

    @Test
    fun aTapOnHomeStaysInItsTab() {
        show(BarAction.Home)
        load()
        button(BarAction.Home).performClick()
        compose.waitForIdle()
        node(ADDRESS_FIELD_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, tabs.normalTabs.size)
            assertTrue(tabs.activeTab!!.isBlank)
        }
    }

    @Test
    fun onANewTabPageHoldingTheDimmedHomeOpensTheAddressField() {
        show(BarAction.Home)
        val byTouch = { hold(BarAction.Home) }
        val byTalkBack = {
            button(BarAction.Home).performSemanticsAction(SemanticsActions.OnLongClick)
            compose.waitForIdle()
        }
        for (holdIt in listOf(byTouch, byTalkBack)) {
            val config = button(BarAction.Home).fetchSemanticsNode().config
            assertNull(config.getOrNull(SemanticsActions.OnClick))
            node(ADDRESS_FIELD_TAG).assertDoesNotExist()
            holdIt()
            node(ADDRESS_FIELD_TAG).assertIsFocused()
            // The page that is open already, rather than another.
            compose.runOnIdle { assertEquals(1, tabs.normalTabs.size) }
            back()
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun holdingHomeOpensANewTabOnEveryBar() {
        window = TABLET
        show(BarAction.Home)
        for (style in ExpandedBarStyle.entries) {
            compose.runOnIdle { use(BarAction.Home, style = style) }
            load()
            val before = tabs.normalTabs.size
            hold(BarAction.Home)
            node(ADDRESS_FIELD_TAG).assertIsFocused()
            compose.runOnIdle { assertEquals(before + 1, tabs.normalTabs.size) }
            back()
        }
    }

    @Test
    fun theTabCountsHoldCanBeOff() {
        show(gestures = BarGestures(holdTabCount = TabCountHold.Off))
        load()
        assertNull(holdLabel(TAB_COUNT_TAG))
        node(TAB_COUNT_TAG).performTouchInput { longClick() }
        node(TAB_SWITCHER_TAG).assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, tabs.normalTabs.size) }
    }

    // Beyond the page

    @Test
    fun settingsAndSitesOpenOnAPageOfTheirs() {
        show(BarAction.Settings, BarAction.SiteSettings)
        hold(BarAction.Settings)
        assertOneHaptic()
        // Without a page there is nothing to tap Site settings for, and still every site's to hold it for.
        hold(BarAction.SiteSettings)
        compose.runOnIdle { assertEquals(listOf(SettingsPage.ToolbarEditor, SettingsPage.Sites), opened) }
        button(BarAction.Settings).performClick()
        compose.runOnIdle { assertEquals(SettingsPage.First, opened.last()) }
    }

    @Test
    fun holdingDownloadsOpensTheFolderInItsOwnApp() {
        show(BarAction.Downloads)
        hold(BarAction.Downloads)
        assertEquals(DownloadManager.ACTION_VIEW_DOWNLOADS, shadowOf(compose.activity).nextStartedActivity.action)
        node(DOWNLOADS_SHEET_TAG).assertDoesNotExist()
    }

    @Test
    fun thePagesSwitchesOpenItsSiteSettings() {
        show(BarAction.DesktopSite, BarAction.DarkPage)
        val session = load()
        for (button in listOf(BarAction.DesktopSite, BarAction.DarkPage)) {
            hold(button)
            node(SITE_SHEET_TAG).assertExists()
            back()
        }
        compose.runOnIdle { assertFalse(session.state.value.desktopMode) }
    }

    // What a hold needs

    @Test
    fun aHoldNeedsNoTapThatDoesSomething() {
        show(
            BarAction.Bookmark,
            BarAction.Forward,
            BarAction.Reload,
            gestures = choosing(BarAction.Forward, ButtonHold.History),
        )
        val config = button(BarAction.Bookmark).fetchSemanticsNode().config
        assertNull(config.getOrNull(SemanticsActions.OnClick))
        assertEquals("Unavailable", config[SemanticsProperties.StateDescription])
        assertEquals("Bookmarks", holdLabel(BarAction.Bookmark))
        button(BarAction.Bookmark).performTouchInput {
            down(center)
            up()
        }
        node(BOOKMARKS_SHEET_TAG).assertDoesNotExist()
        hold(BarAction.Bookmark)
        node(BOOKMARKS_SHEET_TAG).assertExists()
        assertOneHaptic()
        back()
        button(BarAction.Forward).performSemanticsAction(SemanticsActions.OnLongClick)
        node(HISTORY_SHEET_TAG).assertExists()
        back()
        // This one has neither.
        button(BarAction.Reload).assertIsNotEnabled()
        assertNull(holdLabel(BarAction.Reload))
    }

    @Test
    fun withNothingToActOnAButtonIsLeftToItsTapAndOffItSaysItsName() {
        show(
            BarAction.Bookmarks,
            BarAction.History,
            gestures = choosing(BarAction.History, ButtonHold.Off),
        )
        // There is no page to bookmark.
        hold(BarAction.Bookmarks)
        node(BOOKMARKS_SHEET_TAG).assertExists()
        back()

        compose.mainClock.autoAdvance = false
        button(BarAction.History).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_000)
        node(HOLD_TOOLTIP_TAG).assertTextEquals("History")
        button(BarAction.History).performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        node(HISTORY_SHEET_TAG).assertDoesNotExist()
    }

    @Test
    fun everyButtonThatOffersAHoldHasItsFirstOneOnTheBar() {
        show()
        val session = load()
        // With a page either way, for Back and Forward.
        compose.runOnIdle {
            session.followLink("https://example.com/second")
            session.followLink("https://example.com/third")
            session.goBack()
            session.finishLoading(title = "A page")
        }
        for (button in BarAction.entries.filter { it.holds.isNotEmpty() }) {
            compose.runOnIdle { use(button) }
            compose.waitForIdle()
            assertTrue("$button", holdLabel(button) != null)
        }
        compose.runOnIdle { use(BarAction.FindInPage) }
        compose.waitForIdle()
        assertNull(holdLabel(BarAction.FindInPage))
    }

    // Every form of the bar

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theSameHoldIsOnEveryBar() {
        window = TABLET
        show(BarAction.Reload)
        val session = load()
        for ((index, style) in ExpandedBarStyle.entries.withIndex()) {
            compose.runOnIdle { use(BarAction.Reload, style = style) }
            compose.waitForIdle()
            hold(BarAction.Reload)
            compose.runOnIdle {
                assertEquals(index + 1, session.hardReloads)
                session.finishLoading(title = "A page")
            }
        }
        compose.runOnIdle { window = PHONE }
        compose.waitForIdle()
        hold(BarAction.Reload)
        compose.runOnIdle { assertEquals(3, session.hardReloads) }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun aHoldThatDidItsWorkDoesNotTurnIntoASwipeOnAnyBar() {
        window = TABLET
        show(BarAction.Reload)
        val session = load()
        for (style in ExpandedBarStyle.entries) {
            compose.runOnIdle { use(BarAction.Reload, style = style) }
            compose.waitForIdle()
            // A finger that stirs as it holds, and one so still that its first move is a swipe already.
            for (stirs in listOf(true, false)) {
                button(BarAction.Reload).performTouchInput { down(center) }
                compose.mainClock.advanceTimeBy(1_000)
                node(BAR_TAG).performTouchInput {
                    advanceEventTime(1_000)
                    if (stirs) move()
                    repeat(8) { moveBy(Offset(0f, -30.dp.toPx())) }
                    up()
                }
                compose.waitForIdle()
                node(TAB_SWITCHER_TAG).assertDoesNotExist()
                compose.runOnIdle { session.finishLoading(title = "A page") }
                compose.waitForIdle()
            }
        }
        compose.runOnIdle { assertEquals(4, session.hardReloads) }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun aHoldWithNothingLeftToDoAfterwardsKeepsItsTouchToo() {
        window = TABLET
        show(BarAction.Bookmarks)
        load()
        for (style in ExpandedBarStyle.entries) {
            compose.runOnIdle {
                bookmarks.state.value = emptyList()
                use(BarAction.Bookmarks, style = style)
            }
            compose.waitForIdle()
            button(BarAction.Bookmarks).performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            // The page is bookmarked, so there is nothing to hold the button for any more.
            compose.runOnIdle { assertEquals(1, bookmarks.state.value.size) }
            compose.mainClock.advanceTimeBy(3_000)
            node(HOLD_TOOLTIP_TAG).assertTextEquals("Bookmarked")
            node(BAR_TAG).performTouchInput {
                advanceEventTime(4_000)
                repeat(8) { moveBy(Offset(0f, -30.dp.toPx())) }
                up()
            }
            compose.waitForIdle()
            node(TAB_SWITCHER_TAG).assertDoesNotExist()
            node(BOOKMARKS_SHEET_TAG).assertDoesNotExist()
            assertNull(holdLabel(BarAction.Bookmarks))
        }
    }

    // Under a mouse

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun underAMouseAButtonSaysItsNameAgainAfterItsHold() {
        show(BarAction.Reload)
        val session = load()
        button(BarAction.Reload).performMouseInput {
            moveTo(center)
            press()
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.runOnIdle { assertEquals(1, session.hardReloads) }
        node(HOLD_TOOLTIP_TAG).assertTextEquals("Hard reload")
        compose.runOnIdle { session.finishLoading(title = "A page") }
        button(BarAction.Reload).performMouseInput { release() }
        compose.mainClock.advanceTimeBy(3_000)
        compose.waitForIdle()
        node(HOLD_TOOLTIP_TAG).assertTextEquals("Reload")
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aDimmedButtonSaysItsNameUnderAMouse() {
        show(BarAction.Forward)
        button(BarAction.Forward).performMouseInput { moveTo(center) }
        compose.waitForIdle()
        node(HOLD_TOOLTIP_TAG).assertTextEquals("Forward")
    }

    private companion object {
        const val PAGE = "https://example.com/"
        val PHONE = WindowGeometry(widthDp = 448f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
    }
}
