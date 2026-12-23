package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.media.MediaPlaybackTracker
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.MEDIA_BUTTON_TAG
import org.iloni.fetch.ui.bar.MEDIA_STOP_TAG
import org.iloni.fetch.ui.bar.MEDIA_TITLE_TAG
import org.iloni.fetch.ui.bar.MEDIA_TOGGLE_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.MINI_MEDIA_TAG
import org.iloni.fetch.ui.bar.MINI_PILL_TAG
import org.iloni.fetch.ui.bar.NAV_BACK_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.barButtonTag
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The bar's controls of the media playing (spec: The bar, While something is going on). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class MediaControlsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository()
    private val tracker = MediaPlaybackTracker(scope, controller.session)

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(
        window: WindowGeometry = PHONE,
        change: (BrowserSettings) -> BrowserSettings = { it },
    ) {
        settings.current.value = change(BrowserSettings())
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = window,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                    media = tracker.also { it.start() },
                )
            }
        }
    }

    private fun open(
        host: String,
        isPrivate: Boolean = false,
    ): FakeEngineSession {
        compose.runOnIdle { controller.openTab("https://$host/", isPrivate = isPrivate) }
        compose.runOnIdle { engine.session.finishLoading(title = host) }
        compose.waitForIdle()
        return engine.session
    }

    private fun FakeEngineSession.play() =
        compose.runOnIdle { updateMedia { it.playing().withMetadata("Song", "Band") } }

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    /** Acts without waiting for the bar to settle, which would pass the time its controls stay open. */
    private fun openControls() {
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        node(MEDIA_BUTTON_TAG).performClick()
        compose.mainClock.advanceTimeBy(700)
    }

    @Test
    fun withoutMediaTheBarIsAsItWas() {
        show()
        open("example.com")

        node(MEDIA_BUTTON_TAG).assertDoesNotExist()
        node(ADDRESS_TAG).assertIsDisplayed()
    }

    @Test
    fun aPlayingPageHasAButtonBesideTheAddress() {
        show()
        open("example.com").play()

        node(MEDIA_BUTTON_TAG).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        for (tag in listOf(ADDRESS_TAG, TAB_COUNT_TAG, MENU_BUTTON_TAG)) node(tag).assertIsDisplayed()
    }

    @Test
    fun itsControlsOpenUnderTheFingerAndCloseByThemselves() {
        show()
        val session = open("example.com").also { it.play() }
        compose.waitForIdle()
        val button = node(MEDIA_BUTTON_TAG).getBoundsInRoot()
        openControls()

        assertEquals(button.left, node(MEDIA_TOGGLE_TAG).getBoundsInRoot().left)
        node(TAB_COUNT_TAG).assertIsDisplayed()
        node(MENU_BUTTON_TAG).assertIsDisplayed()
        node(MEDIA_TOGGLE_TAG).performClick()
        compose.mainClock.advanceTimeBy(700)
        assertEquals(1, session.mediaPauses)
        node(MEDIA_TOGGLE_TAG).performClick()
        compose.mainClock.advanceTimeBy(700)
        assertEquals(1, session.mediaPlays)

        compose.mainClock.advanceTimeBy(OPEN_MS + 1_000)
        node(MEDIA_TOGGLE_TAG).assertDoesNotExist()
        node(ADDRESS_TAG).assertIsDisplayed()
    }

    @Test
    fun stopEndsTheMedia() {
        show()
        val session = open("example.com").also { it.play() }
        openControls()

        node(MEDIA_STOP_TAG).performClick()

        assertEquals(1, session.mediaStops)
    }

    @Test
    fun aBackgroundTabsMediaLeadsToIt() {
        show()
        open("music.example").play()
        val playing = controller.tabs.value.activeTabId
        open("news.example")
        openControls()

        compose.onNodeWithText("Song", useUnmergedTree = true).assertExists()
        node(MEDIA_TITLE_TAG).performClick()
        compose.mainClock.advanceTimeBy(1_000)

        assertEquals(playing, controller.tabs.value.activeTabId)
        node(MEDIA_TITLE_TAG).assertDoesNotExist()
    }

    @Test
    fun pausedMediaLeavesTheBarAfterAWhile() {
        show()
        val session = open("example.com").also { it.play() }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        session.updateMedia { it.paused() }

        compose.mainClock.advanceTimeBy(PAUSED_MS - 5_000)
        node(MEDIA_BUTTON_TAG).assertExists()
        compose.mainClock.advanceTimeBy(7_000)
        node(MEDIA_BUTTON_TAG).assertDoesNotExist()
    }

    @Test
    fun privateMediaIsNotNamedAmongRegularTabs() {
        show()
        val session = open("secret.example", isPrivate = true)
        compose.runOnIdle { session.update { it.copy(title = "Radio") } }
        session.play()
        openControls()
        // Not by the media's own title, which Gecko keeps to itself in private browsing.
        node(MEDIA_TITLE_TAG).assertTextContains("Radio")
        compose.runOnUiThread { session.update { it.copy(title = "Next song") } }
        compose.mainClock.advanceTimeBy(100)
        node(MEDIA_TITLE_TAG).assertTextContains("Next song")

        compose.mainClock.autoAdvance = true
        open("example.com")
        openControls()
        node(MEDIA_TITLE_TAG).assertTextContains("Playing in a private tab")
        compose.onNodeWithText("Next song", substring = true, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("secret.example", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h914dp")
    fun aBackButtonThatStepsAsideFloatsMeanwhile() {
        val own = BarButtons(before = listOf(BarAction.Back), after = listOf(BarAction.Tabs, BarAction.Menu))
        show(WindowGeometry(widthDp = 360f, heightDp = 914f)) {
            it.copy(customBarButtons = mapOf(BarForm.Pill to own))
        }
        val session = open("example.com")
        node(barButtonTag(BarAction.Back)).assertExists()
        node(NAV_BACK_TAG).assertDoesNotExist()

        session.play()
        compose.waitForIdle()
        node(barButtonTag(BarAction.Back)).assertDoesNotExist()
        node(NAV_BACK_TAG).assertExists()
    }

    @Test
    fun theMiniPillOnlySaysThatItPlays() {
        show()
        val session = open("example.com").also { it.play() }
        compose.runOnIdle { session.scrollTo(800) }

        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(MINI_MEDIA_TAG, useUnmergedTree = true).assertExists()
        node(MEDIA_BUTTON_TAG).assertDoesNotExist()
    }

    @Test
    fun scrollingClosesTheControlsAndAHiddenBarStaysHidden() {
        show { it.copy(collapseStrategy = CollapseStrategy.Hide) }
        val session = open("example.com").also { it.play() }
        openControls()
        session.scrollTo(800)
        compose.mainClock.advanceTimeBy(1_500)

        node(MEDIA_TOGGLE_TAG).assertDoesNotExist()
    }

    @Test
    fun editingTheAddressKeepsTheBar() {
        show()
        open("example.com").play()
        compose.waitForIdle()
        node(ADDRESS_TAG).performClick()

        node(ADDRESS_FIELD_TAG).assertIsDisplayed()
        node(MEDIA_BUTTON_TAG).assertDoesNotExist()
    }

    @Test
    fun assistiveTechnologyCanPauseWithoutOpeningThem() {
        show()
        val session = open("example.com").also { it.play() }

        val pause =
            node(MEDIA_BUTTON_TAG)
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsActions.CustomActions)
                .orEmpty()
                .single()
        assertEquals("Pause", pause.label)
        compose.runOnIdle { pause.action() }
        assertEquals(1, session.mediaPauses)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun bothExpandedBarsHaveTheControls() {
        for (style in ExpandedBarStyle.entries) {
            if (style == ExpandedBarStyle.entries.first()) {
                show(TABLET)
                open("example.com").play()
            }
            compose.mainClock.autoAdvance = true
            settings.current.value = BrowserSettings(expandedBarStyle = style)
            openControls()

            for (tag in listOf(MEDIA_TOGGLE_TAG, MEDIA_TITLE_TAG, MEDIA_STOP_TAG, MENU_BUTTON_TAG)) {
                node(tag).assertIsDisplayed()
            }
            compose.mainClock.advanceTimeBy(OPEN_MS + 1_000)
        }
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
    }
}
