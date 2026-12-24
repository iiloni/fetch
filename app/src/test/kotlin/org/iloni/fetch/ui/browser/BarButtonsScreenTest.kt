package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.ButtonHold
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.HOLD_TOOLTIP_TAG
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.FIND_FIELD_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.NAV_BACK_TAG
import org.iloni.fetch.ui.bar.NAV_FORWARD_TAG
import org.iloni.fetch.ui.bar.NAV_PILL_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.barButtonTag
import org.iloni.fetch.ui.library.FakeBookmarkRepository
import org.iloni.fetch.ui.library.FakeHistoryRepository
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

/** The user's own buttons on the bar, and what leaves the menu for them (spec: Buttons on the bar). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w448dp-h914dp")
class BarButtonsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val bookmarks = FakeBookmarkRepository()
    private val settings = FakeSettingsRepository()
    private var screenWidth: Dp? by mutableStateOf(null)

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(
        buttons: BarButtons,
        window: WindowGeometry = PHONE,
        form: BarForm = BarForm.Pill,
        withDownloads: Boolean = true,
    ) {
        use(buttons, form)
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = window,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(bookmarks, FakeHistoryRepository(emptyList())),
                    downloads = testDownloadManager(scope).takeIf { withDownloads },
                    modifier = screenWidth?.let { Modifier.width(it) } ?: Modifier,
                )
            }
        }
    }

    /** With the bar's own controls at its end, unless [buttons] has the menu somewhere. */
    private fun use(
        buttons: BarButtons,
        form: BarForm = BarForm.Pill,
    ) {
        val controls = form.defaultButtons.all.filter { it.isControl && BarAction.Menu !in buttons }
        settings.current.value =
            BrowserSettings(customBarButtons = mapOf(form to buttons.copy(after = buttons.after + controls)))
    }

    private fun load(finish: Boolean = true): FakeEngineSession {
        lateinit var session: FakeEngineSession
        compose.runOnIdle {
            controller.openSession().loadUrl("https://example.com/")
            session = engine.session
            if (finish) session.finishLoading(title = "A page")
        }
        return session
    }

    private fun button(action: BarAction) = compose.onNodeWithTag(barButtonTag(action))

    private fun openMenu() = compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()

    private fun left(tag: String) = compose.onNodeWithTag(tag).getBoundsInRoot().left

    @Test
    fun buttonsStandWhereTheUserPutThemAndLeaveTheMenu() {
        show(BarButtons(before = listOf(BarAction.Reload), after = listOf(BarAction.Share)))
        load()

        assertTrue(left(barButtonTag(BarAction.Reload)) < left(ADDRESS_TAG))
        assertTrue(left(ADDRESS_TAG) < left(barButtonTag(BarAction.Share)))
        button(BarAction.Share).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

        openMenu()
        compose.onNodeWithTag(MENU_RELOAD_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MENU_SHARE_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MENU_FORWARD_TAG).assertExists()
        compose.onNodeWithTag(MENU_BOOKMARK_TAG).assertExists()
    }

    @Test
    fun aButtonFollowsThePageAsItsMenuRowDoes() {
        show(BarButtons(after = listOf(BarAction.Reload, BarAction.Bookmark, BarAction.DesktopSite)))
        button(BarAction.Reload).assertIsNotEnabled()
        val session = load(finish = false)

        button(BarAction.Reload).assertContentDescriptionEquals("Stop").performClick()
        compose.runOnIdle { assertEquals(1, session.stops) }
        compose.runOnIdle { session.finishLoading(title = "A page") }
        button(BarAction.Reload).assertContentDescriptionEquals("Reload").performClick()
        compose.runOnIdle { assertEquals(1, session.reloads) }

        button(BarAction.Bookmark).assertContentDescriptionEquals("Bookmark this page").performClick()
        button(BarAction.Bookmark).assertContentDescriptionEquals("Remove bookmark")

        button(BarAction.DesktopSite).assertIsOff().performClick()
        button(BarAction.DesktopSite).assertIsOn()
    }

    @Test
    fun theStarNeverActsOnTheLastPagesAnswer() {
        val next = MutableSharedFlow<Boolean>(replay = 1)
        val slow =
            object : BookmarkRepository by bookmarks {
                override fun isBookmarked(url: String): Flow<Boolean> = if ("next" in url) next else flowOf(true)
            }
        var url by mutableStateOf("https://example.com/")
        lateinit var star: BookmarkToggle
        compose.setContent { FetchTheme { star = rememberBookmarkToggle(slow, url, "A page", watched = true) } }
        compose.runOnIdle { assertTrue(star.isBookmarked) }

        compose.runOnIdle { url = "https://example.com/next" }
        compose.runOnIdle {
            assertFalse(star.isBookmarked)
            star.toggle()
        }
        compose.runOnIdle { assertTrue(bookmarks.state.value.isEmpty()) }

        next.tryEmit(false)
        compose.runOnIdle { star.toggle() }
        compose.runOnIdle { assertEquals(listOf(url), bookmarks.state.value.map { it.url }) }
    }

    @Test
    fun withoutAHoldAButtonOnlyNamesItself() {
        show(BarButtons(after = listOf(BarAction.Reload)))
        compose.runOnIdle {
            settings.current.value =
                settings.current.value.copy(
                    gestures = BarGestures().withButtonHold(BarAction.Reload, ButtonHold.Off),
                )
        }
        val session = load()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        button(BarAction.Reload).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag(HOLD_TOOLTIP_TAG).assertTextEquals("Reload")
        button(BarAction.Reload).performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.runOnIdle { assertEquals(0, session.reloads) }
    }

    @Test
    fun backAndForwardLeaveTheirPillOneByOne() {
        show(BarButtons(before = listOf(BarAction.Back)))
        load()
        button(BarAction.Back).assertExists()
        compose.onNodeWithTag(NAV_BACK_TAG).assertDoesNotExist()
        compose.onNodeWithTag(NAV_FORWARD_TAG).assertExists()

        compose.runOnIdle {
            use(BarButtons(before = listOf(BarAction.Back, BarAction.Forward)))
        }
        compose.waitForIdle()
        compose.onNodeWithTag(NAV_PILL_TAG).assertDoesNotExist()
        // Dimmed, it can still be held.
        button(BarAction.Forward).assertHasNoClickAction()
    }

    @Test
    fun whatDoesNotFitStaysInTheMenu() {
        screenWidth = 360.dp
        show(BarButtons(after = listOf(BarAction.Share, BarAction.Reload, BarAction.History)))
        load()

        button(BarAction.Share).assertIsEnabled()
        button(BarAction.Reload).assertDoesNotExist()
        button(BarAction.History).assertDoesNotExist()
        openMenu()
        compose.onNodeWithTag(MENU_HISTORY_TAG).assertExists()

        compose.runOnIdle { screenWidth = 448.dp }
        compose.waitForIdle()
        button(BarAction.History).assertExists()
        compose.onNodeWithTag(MENU_HISTORY_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theLastIconOfTheMenuIsARowOfItsOwn() {
        show(
            BarButtons(after = listOf(BarAction.Forward, BarAction.Reload, BarAction.Bookmark)),
            window = TABLET,
            form = BarForm.OneRow,
        )
        load()
        openMenu()
        compose.onNodeWithTag(MENU_SHARE_TAG).assertTextEquals("Share").assertIsEnabled()
    }

    @Test
    fun anActionThisBrowserHasNoUseForTakesNoPlace() {
        show(BarButtons(after = listOf(BarAction.Downloads, BarAction.Share)), withDownloads = false)
        load()
        button(BarAction.Downloads).assertDoesNotExist()
        button(BarAction.Share).assertExists()
    }

    @Test
    fun theMenuOpensOverItsButtonWhereverThatIs() {
        show(BarButtons(before = listOf(BarAction.Menu), after = listOf(BarAction.Tabs)))
        load()
        assertTrue(left(MENU_BUTTON_TAG) < left(ADDRESS_TAG))
        assertTrue(left(ADDRESS_TAG) < left(TAB_COUNT_TAG))
        openMenu()
        val menu = compose.onNodeWithTag(MENU_TAG).getBoundsInRoot()
        assertEquals(left(BAR_TAG).value, menu.left.value, 1f)

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.runOnIdle { use(BarButtons()) }
        openMenu()
        val bar = compose.onNodeWithTag(BAR_TAG).getBoundsInRoot()
        val atEnd = compose.onNodeWithTag(MENU_TAG).getBoundsInRoot()
        assertEquals(bar.right.value, atEnd.right.value, 1f)
    }

    @Test
    fun withoutTheTabCountTheMenuAndTheAddressLeadToTheTabs() {
        show(BarButtons(after = listOf(BarAction.Menu)))
        load()
        compose.onNodeWithTag(TAB_COUNT_TAG).assertDoesNotExist()
        val actions = compose.onNodeWithTag(ADDRESS_TAG).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertTrue(actions.any { it.label == "Show all tabs" })
        openMenu()
        compose.onNodeWithTag(MENU_TABS_TAG).assertTextEquals("Show all tabs").performClick()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertExists()
    }

    @Test
    fun withTheTabCountTheMenuDoesNotRepeatIt() {
        show(BarButtons())
        load()
        openMenu()
        compose.onNodeWithTag(MENU_TABS_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun besideATabStripTheCountIsThereForTheAsking() {
        show(BarButtons(), window = TABLET, form = BarForm.OneRow)
        load()
        compose.onNodeWithTag(TAB_COUNT_TAG).assertDoesNotExist()
        openMenu()
        compose.onNodeWithTag(MENU_TABS_TAG).assertDoesNotExist()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

        compose.runOnIdle { use(BarButtons(after = listOf(BarAction.Tabs, BarAction.Menu)), BarForm.OneRow) }
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertExists()
    }

    @Test
    fun findAndNewTabWorkFromTheBar() {
        show(BarButtons(after = listOf(BarAction.FindInPage, BarAction.NewTab)))
        load()
        button(BarAction.FindInPage).performClick()
        compose.onNodeWithTag(FIND_FIELD_TAG).assertExists()
        button(BarAction.FindInPage).assertDoesNotExist()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

        button(BarAction.NewTab).performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertExists()
        compose.runOnIdle { assertEquals(2, controller.tabs.value.normalTabs.size) }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theUrlPillGrowsWithItsButtonsAndHasThePhonesOutOfIt() {
        show(
            BarButtons(before = listOf(BarAction.Reload), after = listOf(BarAction.Share)),
            window = TABLET,
            form = BarForm.OneRow,
        )
        load()
        button(BarAction.Reload).assertExists()
        button(BarAction.Share).assertExists()
        // A quarter of the 1248 dp row, and the two buttons.
        assertEquals(
            312f + 96f,
            compose
                .onNodeWithTag(BAR_TAG)
                .getBoundsInRoot()
                .run { right - left }
                .value,
            1f,
        )
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 448f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
    }
}
