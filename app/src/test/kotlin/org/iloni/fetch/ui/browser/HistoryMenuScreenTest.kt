package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.NAV_BACK_TAG
import org.iloni.fetch.ui.bar.NAV_FORWARD_TAG
import org.iloni.fetch.ui.bar.barButtonTag
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.peek.PEEK_MENU_SCRIM_TAG
import org.iloni.fetch.ui.peek.PEEK_MENU_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What holding Back or Forward opens (spec: Holding a button): the tab's pages that way, to go straight to one. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w448dp-h914dp")
class HistoryMenuScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private var window by mutableStateOf(PHONE)

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(settings: BrowserSettings = BrowserSettings()) {
        val repository = FakeSettingsRepository(settings)
        val shortcuts = FakeShortcutRepository()
        val library = fakeLibrary()
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = repository,
                    window = window,
                    shortcuts = shortcuts,
                    library = library,
                )
            }
        }
        compose.waitForIdle()
    }

    /** A tab that has been to each of the pages [names], each of them titled but those in lower case. */
    private fun visit(
        vararg names: String,
        isPrivate: Boolean = false,
    ): FakeEngineSession {
        lateinit var session: FakeEngineSession
        compose.runOnIdle {
            for ((i, name) in names.withIndex()) {
                if (i == 0) {
                    controller.openTab(url(name), isPrivate = isPrivate)
                    session = engine.session
                } else {
                    session.followLink(url(name))
                }
                session.finishLoading(title = name.takeIf { it.first().isUpperCase() })
            }
        }
        compose.waitForIdle()
        return session
    }

    private fun url(name: String) = "https://${name.lowercase()}.example/"

    private fun hold(tag: String) {
        compose.onNodeWithTag(tag).performTouchInput { longClick() }
        compose.waitForIdle()
    }

    private val rows: List<String>
        get() =
            compose.onAllNodesWithTag(HISTORY_MENU_ROW_TAG).fetchSemanticsNodes().map { row ->
                row.config[SemanticsProperties.Text]
                    .filter { it.length > 1 }
                    .joinToString(" / ")
            }

    private fun tapRow(text: String) {
        compose.onNode(hasText(text) and hasTestTag(HISTORY_MENU_ROW_TAG)).performClick()
        compose.waitForIdle()
    }

    private fun assertClosed() = compose.onNodeWithTag(PEEK_MENU_TAG).assertDoesNotExist()

    private fun holdLabel(tag: String): String? =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.OnLongClick)
            ?.label

    private fun buttonsOnBar() =
        BarButtons(after = listOf(BarAction.Back, BarAction.Forward, BarAction.Tabs, BarAction.Menu)).let {
            BrowserSettings(customBarButtons = mapOf(BarForm.Pill to it, BarForm.OneRow to it))
        }

    @Test
    fun holdingTheFloatingButtonsGoesStraightToAPageOfTheTab() {
        show()
        val session = visit("One", "two", "Three", "Four")
        assertNull("there is nothing ahead", holdLabel(NAV_FORWARD_TAG))
        hold(NAV_FORWARD_TAG)
        assertClosed()

        hold(NAV_BACK_TAG)
        assertEquals(listOf("Three", "two.example", "One"), rows)
        tapRow("two.example")
        assertClosed()
        compose.runOnIdle { assertEquals(url("two"), session.state.value.url) }

        hold(NAV_FORWARD_TAG)
        assertEquals(listOf("Three", "Four"), rows)
        tapRow("Four")
        compose.runOnIdle { assertEquals(url("Four"), session.state.value.url) }
    }

    @Test
    fun pagesTheUserNeverTouchedAreLeftOut() {
        show()
        visit("One", "Two", "Three", "Four").untouchedPages += url("Two")
        hold(NAV_BACK_TAG)
        assertEquals(listOf("Three", "One"), rows)
    }

    @Test
    fun theButtonsOfTheBarHaveItTooAndATapStillGoesOneStep() {
        show(buttonsOnBar())
        val session = visit("One", "Two", "Three")
        val back = barButtonTag(BarAction.Back)
        assertEquals("Tab history", holdLabel(back))
        assertNull(holdLabel(barButtonTag(BarAction.Forward)))
        compose.onNodeWithTag(back).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        assertEquals(listOf("Two", "One"), rows)
        assertIsOver(back)
        compose.onNodeWithTag(PEEK_MENU_SCRIM_TAG).performTouchInput {
            down(topLeft)
            up()
        }
        compose.waitForIdle()
        assertClosed()
        compose.runOnIdle { assertEquals(url("Three"), session.state.value.url) }
        compose.onNodeWithTag(back).performClick()
        compose.runOnIdle { assertEquals(url("Two"), session.state.value.url) }
    }

    @Test
    fun theMenuIsOverTheButtonHeld() {
        show()
        visit("One", "Two")
        hold(NAV_BACK_TAG)
        assertIsOver(NAV_BACK_TAG)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun unfoldedItIsOverTheFloatingButtonAndTheBars() {
        window = TABLET
        show()
        visit("One", "Two")
        hold(NAV_BACK_TAG)
        assertIsOver(NAV_BACK_TAG)
    }

    private fun assertIsOver(tag: String) {
        val button = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val menu = compose.onNodeWithTag(PEEK_MENU_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue("$menu ends above $button", menu.bottom <= button.top && menu.bottom > button.top - button.height)
        assertTrue("$menu is over $button", button.center.x in menu.left..menu.right)
    }

    @Test
    fun lastComesThePageThatOpenedTheTab() {
        show()
        visit("Opener")
        val opener = controller.tabs.value.activeTabId
        lateinit var session: FakeEngineSession
        compose.runOnIdle {
            controller.openTab(url("Link"), parentId = opener, select = true)
            session = engine.session
            session.finishLoading(title = "Link")
        }
        compose.waitForIdle()
        hold(NAV_BACK_TAG)
        assertEquals(listOf("Opener / Closes this tab"), rows)
        compose.onNodeWithTag(PEEK_MENU_SCRIM_TAG).performClick()
        compose.runOnIdle {
            session.followLink(url("Next"))
            session.finishLoading(title = "Next")
        }
        compose.waitForIdle()

        hold(NAV_BACK_TAG)
        assertEquals(listOf("Link", "Opener / Closes this tab"), rows)
        tapRow("Opener")
        compose.runOnIdle {
            assertEquals(opener, controller.tabs.value.activeTabId)
            assertTrue(session.isClosed)
        }
    }

    @Test
    fun aPrivateTabHasItsOwn() {
        show()
        visit("Regular", "Other")
        visit("One", "Two", isPrivate = true)
        hold(NAV_BACK_TAG)
        assertEquals(listOf("One"), rows)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun besideAnotherPageOrInAWindowItIsTheFocusedPages() {
        window = TABLET
        show()
        val beside = visit("One", "Two")
        val besideId = controller.tabs.value.activeTabId!!
        visit("Three", "Four")
        val stageId = controller.tabs.value.activeTabId!!
        hold(NAV_BACK_TAG)
        assertEquals(listOf("Three"), rows)

        compose.runOnIdle { assertTrue(controller.openInSplit(besideId, SplitSlot.Second)) }
        compose.runOnIdle { controller.selectTab(besideId) }
        compose.waitForIdle()
        assertClosed()
        hold(NAV_BACK_TAG)
        assertEquals(listOf("One"), rows)
        compose.runOnIdle { controller.selectTab(stageId) }
        compose.waitForIdle()
        assertClosed()
        hold(NAV_BACK_TAG)
        assertEquals(listOf("Three"), rows)

        compose.runOnIdle {
            controller.exitSplit()
            controller.dropInWindow(besideId, ScreenSide.Right)
            controller.selectTab(besideId)
        }
        compose.waitForIdle()
        hold(NAV_BACK_TAG)
        assertEquals(listOf("One"), rows)
        tapRow("One")
        compose.runOnIdle { assertEquals(url("One"), beside.state.value.url) }
    }

    @Test
    fun itClosesAsThePageOrTheTabChanges() {
        show()
        val session = visit("One", "Two", "Three")
        hold(NAV_BACK_TAG)
        compose.runOnIdle { session.sendTo(url("Four")) }
        compose.waitForIdle()
        assertClosed()

        hold(NAV_BACK_TAG)
        assertEquals(listOf("Three", "Two", "One"), rows)
        visit("Elsewhere")
        assertClosed()
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 448f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
    }
}
