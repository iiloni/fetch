package org.iloni.fetch.ui.browser

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.shortcuts.PinnedShortcut
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ENGINE_SURFACE_TAG
import org.iloni.fetch.core.engine.ExternalLink
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSavedTabRepository
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.NAV_BACK_TAG
import org.iloni.fetch.ui.bar.PRIVATE_INDICATOR_TAG
import org.iloni.fetch.ui.bar.TAB_CHIP_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_TAG
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.tabs.PRIVATE_TABS_EMPTY_TAG
import org.iloni.fetch.ui.tabs.PRIVATE_TAB_GRID_TAG
import org.iloni.fetch.ui.tabs.TABS_EMPTY_TAG
import org.iloni.fetch.ui.tabs.TAB_DOCK_SHELL_TAG
import org.iloni.fetch.ui.tabs.TAB_DONE_TAG
import org.iloni.fetch.ui.tabs.TAB_GRID_TAG
import org.iloni.fetch.ui.tabs.TAB_HERO_TAG
import org.iloni.fetch.ui.tabs.TAB_NEW_TAG
import org.iloni.fetch.ui.tabs.TAB_SEGMENT_PRIVATE_TAG
import org.iloni.fetch.ui.tabs.TAB_SEGMENT_REGULAR_TAG
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.iloni.fetch.ui.tabs.TAB_UNDO_TAG
import org.iloni.fetch.ui.tabs.UNDO_TIMEOUT_MS
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Tabs end to end on the screen: the count, the strip and list, private mode, back and app links. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class MultiTabScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val savedTabs = FakeSavedTabRepository()
    private val history = FakeHistoryRepository()
    private val controller: BrowserController = testBrowserController(engine, scope, savedTabs, history)
    private val shortcuts = FakeShortcutRepository()

    /** Links handed to other apps, and whether the next one opens. */
    private val launched = mutableListOf<ExternalLink>()
    private var appOpens = true
    private var returnedToApp = 0

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(window: WindowGeometry = PHONE) {
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(),
                    window = window,
                    appLauncher = { link -> appOpens.also { launched += link } },
                    onReturnToApp = { returnedToApp++ },
                    shortcuts = shortcuts,
                    library = fakeLibrary(),
                )
            }
        }
    }

    private fun load(
        url: String,
        title: String,
    ): FakeEngineSession {
        lateinit var session: FakeEngineSession
        compose.runOnIdle {
            controller.openSession().loadUrl(url)
            session = engine.session
            session.finishLoading(title = title)
        }
        return session
    }

    private fun back() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private val tabs get() = controller.tabs.value

    @Test
    fun theMenuOpensANewTabAndTheCountFollows() {
        show()
        load("https://one.example/", "One")
        compose.onNodeWithContentDescription("1 open tab").assertIsDisplayed()

        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_NEW_TAB_TAG).performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused()
        back()

        compose.onNodeWithContentDescription("2 open tabs").assertIsDisplayed()
        compose.onNodeWithTag(NEW_TAB_TAG).assertIsDisplayed()
        assertEquals(2, tabs.normalTabs.size)
    }

    @Test
    fun holdingTheTabCountOpensANewTabInTheModeShowing() {
        show()
        load("https://one.example/", "One")
        val count = compose.onNodeWithTag(TAB_COUNT_TAG)
        assertEquals("New tab", count.fetchSemanticsNode().config[SemanticsActions.OnLongClick].label)

        count.performTouchInput { longClick() }
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused()
        back()
        compose.onNodeWithContentDescription("2 open tabs").assertIsDisplayed()
        compose.onNodeWithTag(NEW_TAB_TAG).assertIsDisplayed()

        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_NEW_PRIVATE_TAB_TAG).performClick()
        back()
        assertEquals(
            "New private tab",
            compose
                .onNodeWithTag(TAB_COUNT_TAG)
                .fetchSemanticsNode()
                .config[SemanticsActions.OnLongClick]
                .label,
        )
        // Its own new tab page is open already.
        compose.onNodeWithTag(TAB_COUNT_TAG).performTouchInput { longClick() }
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused()
        back()
        compose.onNodeWithContentDescription("1 private tab").assertIsDisplayed()
        assertEquals(2, tabs.normalTabs.size)
        assertEquals(1, tabs.privateTabs.size)
    }

    @Test
    fun theSwitcherSwitchesAndClosesTabs() {
        show()
        load("https://one.example/", "One")
        compose.runOnIdle {
            controller.openTab("https://two.example/")
            engine.session.finishLoading(title = "Two")
        }
        compose.onNodeWithText("two.example").assertIsDisplayed()

        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
        compose.onNode(hasText("Two") and hasAncestorTag(TAB_SWITCHER_TAG)).assertIsSelected()
        compose.onNode(hasText("One") and hasAncestorTag(TAB_SWITCHER_TAG)).performClick()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        compose.onNodeWithText("one.example").assertIsDisplayed()

        // A closed regular tab waits for the undo bar before it really closes.
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.onNodeWithContentDescription("Close Two").performClick()
        compose.onNodeWithTag(TAB_UNDO_TAG).assertIsDisplayed()
        assertEquals(2, tabs.normalTabs.size)
        compose.onNodeWithText("Undo").performClick()
        compose.onNode(hasText("Two") and hasAncestorTag(TAB_SWITCHER_TAG)).assertIsDisplayed()

        compose.onNodeWithContentDescription("Close Two").performClick()
        compose.onNodeWithTag(TAB_DONE_TAG).performClick()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        compose.onNodeWithContentDescription("1 open tab").assertExists()
        assertEquals(listOf("https://one.example/"), tabs.normalTabs.map { it.url })
    }

    @Test
    fun theSwitchersTransitionsLeaveThePageInPlace() {
        show()
        val one = load("https://one.example/", "One")
        lateinit var two: FakeEngineSession
        compose.runOnIdle {
            controller.openTab("https://two.example/")
            two = engine.session
            two.finishLoading(title = "Two")
        }
        compose.waitForIdle()
        val surface = surfaceNode()
        val sessions = engine.sessions.size
        val loads = one.loadedUrls.size to two.loadedUrls.size
        val captures = two.thumbnailCaptures
        val pill = compose.onNodeWithTag(BAR_TAG).fetchSemanticsNode().boundsInRoot

        // Mid-flight the hero carries the page into its card; the page's surface stays put under it.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        frames(FRAME_MS)
        // The dock's toggle starts as the bar's own pill.
        val shell = compose.onNodeWithTag(TAB_DOCK_SHELL_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(pill.left, shell.left, 1f)
        assertEquals(pill.top, shell.top, 1f)
        assertEquals(pill.width, shell.width, 1f)
        frames(HERO_MIDWAY_MS)
        compose.onNodeWithTag(TAB_HERO_TAG, useUnmergedTree = true).assertExists()
        assertEquals(surface, surfaceNode())
        // A fresh picture of the page for its card, which may have scrolled since the last one.
        assertTrue(two.thumbnailCaptures > captures)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        // Through the private set and back, then Done.
        compose.onNodeWithTag(TAB_SEGMENT_PRIVATE_TAG).performClick()
        compose.onNodeWithTag(PRIVATE_TABS_EMPTY_TAG).assertIsDisplayed()
        compose.onNodeWithTag(TAB_SEGMENT_REGULAR_TAG).performClick()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Done").performClick()
        frames(HERO_MIDWAY_MS)
        compose.onNodeWithTag(TAB_HERO_TAG, useUnmergedTree = true).assertExists()
        assertEquals(surface, surfaceNode())
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        assertEquals(surface, surfaceNode())

        // Picking the other tab grows its card into its page.
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        compose.onNode(hasText("One") and hasAncestorTag(TAB_GRID_TAG)).performClick()
        frames(HERO_MIDWAY_MS)
        compose.onNodeWithTag(TAB_HERO_TAG, useUnmergedTree = true).assertExists()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        compose.onNodeWithText("one.example").assertIsDisplayed()
        // Its own surface, and the other tab's is gone.
        assertNotEquals(surface, surfaceNode())

        // No page reloaded, closed or opened again for any of it.
        assertEquals(sessions, engine.sessions.size)
        assertEquals(0, one.reloads + two.reloads)
        assertEquals(loads, one.loadedUrls.size to two.loadedUrls.size)
        assertFalse(one.isClosed || two.isClosed)
    }

    /** Lets the last change reach composition, then runs [ms] of frames. */
    private fun frames(ms: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    /** The page's surface node: the same one for as long as the surface stays mounted. */
    private fun surfaceNode(): Int = compose.onNodeWithTag(ENGINE_SURFACE_TAG).fetchSemanticsNode().id

    @Test
    fun theClosedTabClosesWhenTheUndoBarGoes() {
        show()
        load("https://one.example/", "One")
        compose.runOnIdle {
            controller.openTab("https://two.example/")
            engine.session.finishLoading(title = "Two")
        }
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Close Two").performClick()
        compose.mainClock.advanceTimeBy(UNDO_TIMEOUT_MS + 1_000)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(listOf("https://one.example/"), tabs.normalTabs.map { it.url })
        compose.onNodeWithTag(TAB_UNDO_TAG).assertDoesNotExist()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    @Test
    fun closingTheOnlyTabThenOpeningANewOneLeavesOneTab() {
        show()
        load("https://one.example/", "One")
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.onNodeWithContentDescription("Close One").performClick()
        compose.onNodeWithTag(TABS_EMPTY_TAG).assertIsDisplayed()

        compose.onNodeWithTag(TAB_NEW_TAG).performClick()
        compose.runOnIdle {
            assertEquals(1, tabs.normalTabs.size)
            assertTrue(tabs.activeTab!!.isBlank)
        }
    }

    @Test
    fun pickingATabAfterClosingTheActiveOneOpensNothingElse() {
        show()
        load("https://one.example/", "One")
        compose.runOnIdle { controller.openTab("https://two.example/", select = false) }
        compose.runOnIdle { controller.openTab("https://three.example/", select = false) }
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.onNodeWithContentDescription("Close One").performClick()
        compose.onNode(hasText("three.example") and hasAncestorTag(TAB_GRID_TAG)).performClick()
        compose.runOnIdle {
            assertEquals(listOf("https://two.example/", "https://three.example/"), tabs.normalTabs.map { it.url })
            assertEquals("https://three.example/", tabs.activeTab?.url)
            // Two, the closed tab's neighbor, never opened a session.
            assertTrue(engine.sessions.none { "https://two.example/" in it.loadedUrls })
        }
    }

    @Test
    fun backClosesTheSwitcherAndKeepsThePage() {
        show()
        load("https://one.example/", "One")
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
        back()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        compose.onNodeWithText("one.example").assertIsDisplayed()
        assertEquals(1, tabs.normalTabs.size)
    }

    @Test
    fun theSwitchersNewTabOpensInTheSetShowing() {
        show()
        load("https://one.example/", "One")
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.onNodeWithTag(TAB_SEGMENT_PRIVATE_TAG).performClick()
        compose.onNodeWithTag(PRIVATE_TABS_EMPTY_TAG).assertIsDisplayed()
        assertFalse("looking at the private set changes nothing yet", tabs.isPrivate)

        compose.onNodeWithTag(TAB_NEW_TAG).performClick()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused()
        compose.runOnIdle {
            assertTrue(tabs.isPrivate)
            assertEquals(1, tabs.privateTabs.size)
        }
    }

    @Test
    fun aShortcutOnTheNewTabPageLoadsInTheTab() {
        compose.runOnIdle { shortcuts.state.value = listOf(PinnedShortcut(1, "Docs", "https://docs.example/", 0)) }
        show()
        compose.onNodeWithTag(TAB_COUNT_TAG).assertIsDisplayed()
        compose.onNodeWithText("Docs").performClick()
        compose.runOnIdle { assertEquals(listOf("https://docs.example/"), engine.session.loadedUrls) }
        compose.onNodeWithTag(NEW_TAB_TAG).assertDoesNotExist()
    }

    @Test
    fun aPrivateTabIsMarkedAndItsSetIsSeparate() {
        show()
        load("https://one.example/", "One")
        compose.onNodeWithTag(PRIVATE_INDICATOR_TAG, useUnmergedTree = true).assertDoesNotExist()

        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_NEW_PRIVATE_TAB_TAG).performClick()
        back()

        compose.onNodeWithTag(PRIVATE_NEW_TAB_TAG).assertIsDisplayed()
        compose.onNodeWithTag(PRIVATE_INDICATOR_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("1 private tab").assertIsDisplayed()
        assertTrue(tabs.isPrivate)

        // The switcher opens on the private set and leads back to the regular one, which kept its tab.
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.onNodeWithTag(PRIVATE_TAB_GRID_TAG).assertIsDisplayed()
        compose.onNodeWithContentDescription("Close all private tabs").assertIsDisplayed()

        compose.onNodeWithTag(TAB_SEGMENT_REGULAR_TAG).performClick()
        compose.onNodeWithContentDescription("Close all private tabs").assertDoesNotExist()
        compose.onNode(hasText("One") and hasAncestorTag(TAB_GRID_TAG)).performClick()
        compose.onNodeWithContentDescription("1 open tab").assertIsDisplayed()
        compose.onNodeWithText("one.example").assertIsDisplayed()
        compose.onNodeWithTag(PRIVATE_INDICATOR_TAG, useUnmergedTree = true).assertDoesNotExist()

        compose.runOnIdle { controller.switchPrivateMode(true) }
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_CLOSE_PRIVATE_TABS_TAG).performClick()
        compose.onNodeWithContentDescription("1 open tab").assertIsDisplayed()
        assertTrue(tabs.privateTabs.isEmpty())
        assertTrue(savedTabs.writes.flatten().none { it.id !in tabs.normalTabs.map { tab -> tab.id } })
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theStripShowsEveryTabAndSwitchesOnTap() {
        show(window = TABLET)
        load("https://one.example/", "One")
        compose.runOnIdle {
            controller.openTab("https://two.example/")
            engine.session.finishLoading(title = "Two")
        }
        compose.onNode(hasText("Two") and hasAncestorTag(TAB_STRIP_TAG)).assertIsSelected()

        compose.onNode(hasText("One") and hasAncestorTag(TAB_STRIP_TAG)).performClick()
        compose.onNode(hasText("One") and hasAncestorTag(TAB_STRIP_TAG)).assertIsSelected()
        assertEquals("https://one.example/", tabs.activeTab?.url)
        compose.onNodeWithTag(TAB_COUNT_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun aPrivateStripMarksItsTabsAsPrivate() {
        show(window = TABLET)
        compose.runOnIdle { controller.openTab("https://secret.example/", isPrivate = true) }
        compose.onNodeWithTag(TAB_STRIP_TAG).assertIsDisplayed()
        compose.onAllNodes(hasTestTag(TAB_CHIP_TAG)).fetchSemanticsNodes().let { chips ->
            assertEquals(1, chips.size)
            assertEquals("Private", chips.single().config.getOrNull(SemanticsProperties.StateDescription))
        }
    }

    @Test
    fun backFromALinkedTabReturnsToItsOpener() {
        show()
        val opener = load("https://news.example/", "News")
        compose.runOnIdle { opener.openInNewTab("https://story.example/") }
        compose.onNodeWithContentDescription("2 open tabs").assertIsDisplayed()
        compose.onNodeWithText("story.example").assertIsDisplayed()

        back()
        compose.onNodeWithContentDescription("1 open tab").assertIsDisplayed()
        compose.onNodeWithText("news.example").assertIsDisplayed()
        compose.waitForIdle()
        assertFalse(
            "back now leaves the app",
            compose.activity.onBackPressedDispatcher
                .hasEnabledCallbacks(),
        )
    }

    @Test
    fun theFloatingBackAlsoReturnsToTheOpener() {
        show()
        val opener = load("https://news.example/", "News")
        compose.runOnIdle { opener.openInNewTab("https://story.example/") }
        compose.onNodeWithText("story.example").assertIsDisplayed()

        compose.onNodeWithTag(NAV_BACK_TAG).assertIsEnabled().performClick()
        compose.onNodeWithContentDescription("1 open tab").assertIsDisplayed()
        compose.onNodeWithText("news.example").assertIsDisplayed()
        compose.onNodeWithTag(NAV_BACK_TAG).assertIsNotEnabled()
    }

    @Test
    fun backFromATabAnotherAppSentReturnsToThatApp() {
        show()
        load("https://one.example/", "One")
        compose.runOnIdle { controller.openFromApp("https://shared.example/") }
        compose.onNodeWithText("shared.example").assertIsDisplayed()

        back()
        compose.runOnIdle {
            assertEquals(1, returnedToApp)
            assertEquals(listOf("https://one.example/"), tabs.normalTabs.map { it.url })
        }
    }

    @Test
    fun aRegularTabHandsALinkToItsAppAtOnce() {
        show()
        val session = load("https://news.example/", "News")
        val link = link("https://video.example/watch")
        compose.runOnIdle { session.followExternalLink(link) }

        compose.runOnIdle {
            assertEquals(listOf(link), launched)
            assertEquals(null, controller.pendingAppLink.value)
            assertEquals("the tab stays where it was", listOf("https://news.example/"), session.loadedUrls)
        }
    }

    @Test
    fun aLinkNoAppOpensLoadsInTheTab() {
        appOpens = false
        show()
        val session = load("https://news.example/", "News")
        compose.runOnIdle { session.followExternalLink(link("https://video.example/watch")) }
        compose.runOnIdle { assertEquals("https://video.example/watch", session.loadedUrls.last()) }
    }

    @Test
    fun aPrivateTabAsksBeforeHandingALinkToAnApp() {
        show()
        compose.runOnIdle { controller.openTab("https://secret.example/", isPrivate = true) }
        val session = engine.session
        compose.runOnIdle { session.followExternalLink(link("https://video.example/watch")) }

        compose.onNodeWithTag(APP_LINK_DIALOG_TAG).assertIsDisplayed()
        assertTrue("nothing leaves before the user says so", launched.isEmpty())
        compose.onNodeWithText("Stay here").performClick()
        compose.onNodeWithTag(APP_LINK_DIALOG_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(launched.isEmpty())
            assertEquals("https://video.example/watch", session.loadedUrls.last())
        }

        compose.runOnIdle { session.followExternalLink(link("mailto:someone@example.com", fallback = null)) }
        compose.onNodeWithText("Open").performClick()
        compose.runOnIdle { assertEquals(listOf("mailto:someone@example.com"), launched.map { it.uri }) }
    }

    private fun link(
        uri: String,
        fallback: String? = uri,
    ) = ExternalLink(uri, Intent(Intent.ACTION_VIEW, Uri.parse(uri)), fallback)

    private fun hasAncestorTag(tag: String) = hasAnyAncestor(hasTestTag(tag))

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)

        /** Into the switcher's hero flight, well before it settles. */
        const val HERO_MIDWAY_MS = 80L

        const val FRAME_MS = 16L
    }
}
