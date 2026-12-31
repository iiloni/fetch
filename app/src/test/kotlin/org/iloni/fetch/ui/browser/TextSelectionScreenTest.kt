package org.iloni.fetch.ui.browser

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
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
import org.iloni.fetch.MainActivity
import org.iloni.fetch.browser.BrowserController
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
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.MEDIA_BUTTON_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.SELECTION_COPY_TAG
import org.iloni.fetch.ui.bar.SELECTION_MORE_TAG
import org.iloni.fetch.ui.bar.SELECTION_SEARCH_TAG
import org.iloni.fetch.ui.bar.SELECTION_SHARE_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the bar does with text selected in a page (spec: The bar, While something is going on). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class TextSelectionScreenTest {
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

    private fun open(isPrivate: Boolean = false): FakeEngineSession {
        compose.runOnIdle { controller.openTab("https://example.com/", isPrivate = isPrivate) }
        compose.runOnIdle { engine.session.finishLoading(title = "Example") }
        compose.waitForIdle()
        return engine.session
    }

    private fun FakeEngineSession.selected(text: String = "some text") = also { compose.runOnIdle { it.select(text) } }

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun itsActionsTakeTheAddresssPlace() {
        show()
        node(SELECTION_COPY_TAG).assertDoesNotExist()
        val session = open().selected()

        for (tag in ACTIONS) node(tag).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        node(TAB_COUNT_TAG).assertIsDisplayed()
        node(MENU_BUTTON_TAG).assertIsDisplayed()
        node(ADDRESS_TAG).assertDoesNotExist()

        compose.runOnIdle { session.select(null) }
        node(SELECTION_COPY_TAG).assertDoesNotExist()
        node(ADDRESS_TAG).assertIsDisplayed()
    }

    @Test
    fun copyingIsThePagesOwnAndEndsIt() {
        show()
        val session = open().selected()
        node(SELECTION_COPY_TAG).performClick()

        assertEquals(listOf("some text"), session.copiedSelections)
        assertNull(session.selectedText)
        node(ADDRESS_TAG).assertIsDisplayed()
    }

    @Test
    fun searchingOpensATabOfTheSameMode() {
        show()
        val session = open(isPrivate = true).selected("example.com is\ndown")
        val source = controller.tabs.value.activeTabId
        node(SELECTION_SEARCH_TAG).performClick()
        compose.waitForIdle()

        val tab = controller.tabs.value.activeTab
        assertTrue(tab?.isPrivate == true)
        assertEquals(source, tab?.parentId)
        val template = settings.current.value.searchEngine.searchTemplate
        assertEquals(template.replace("%s", "example.com+is+down"), tab?.url)
        assertNull(session.selectedText)
    }

    @Test
    fun sharingHandsOverTheText() {
        show()
        open().selected()
        node(SELECTION_SHARE_TAG).performClick()
        compose.waitForIdle()

        val chooser = shadowOf(compose.activity.application).nextStartedActivity
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        assertEquals("some text", send?.getStringExtra(Intent.EXTRA_TEXT))
        assertArrayEquals(
            "Fetch takes links itself",
            arrayOf(ComponentName(compose.activity, MainActivity::class.java)),
            chooser.getParcelableArrayExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, ComponentName::class.java),
        )
    }

    @Test
    fun theRestIsInAMenu() {
        val packages = shadowOf(compose.activity.packageManager)
        val app = ComponentName("com.example.translator", "com.example.translator.Translate")
        packages.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = app.packageName
                name = app.className
                nonLocalizedLabel = "Translate"
                exported = true
            },
        )
        val guarded = ComponentName(app.packageName, "com.example.translator.OnlyForItsMaker")
        packages.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = guarded.packageName
                name = guarded.className
                nonLocalizedLabel = "Not for Fetch"
                exported = true
                permission = "com.example.translator.ITS_MAKERS"
            },
        )
        for (activity in listOf(app, guarded)) {
            packages.addIntentFilterForActivity(
                activity,
                IntentFilter(Intent.ACTION_PROCESS_TEXT, "text/plain").apply { addCategory(Intent.CATEGORY_DEFAULT) },
            )
        }
        show()
        val session = open().also { it.pageText = "the whole page" }.selected()
        node(SELECTION_MORE_TAG).performClick()
        node(SELECTION_ALL_TAG).performClick()
        assertEquals("the whole page", session.selectedText)

        node(SELECTION_MORE_TAG).performClick()
        compose.waitUntil(5_000) {
            compose
                .onAllNodes(
                    androidx.compose.ui.test
                        .hasText("Translate"),
                ).fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithText("Not for Fetch").assertDoesNotExist()
        compose.onNodeWithText("Translate").performClick()
        compose.waitForIdle()
        val started = shadowOf(compose.activity.application).nextStartedActivity
        assertEquals(app, started.component)
        assertEquals("the whole page", started.getStringExtra(Intent.EXTRA_PROCESS_TEXT))
        assertTrue(started.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false))
        assertNull(session.selectedText)
    }

    @Test
    fun backClosesTheMenuThenTheSelectionBeforeThePage() {
        show()
        val session = open()
        compose.runOnIdle { session.loadUrl("https://example.com/2") }
        compose.runOnIdle { session.finishLoading(title = "Two") }
        session.selected()
        node(SELECTION_MORE_TAG).performClick()
        node(SELECTION_ALL_TAG).assertIsDisplayed()

        back()
        node(SELECTION_ALL_TAG).assertDoesNotExist()
        assertEquals("some text", session.selectedText)
        back()
        assertNull(session.selectedText)
        assertEquals("https://example.com/2", session.state.value.url)
        back()
        assertEquals("https://example.com/", session.state.value.url)
    }

    @Test
    fun turningToSomethingElseEndsIt() {
        show()
        val session = open().selected()
        node(TAB_COUNT_TAG).performClick()
        compose.waitForIdle()
        assertNull(session.selectedText)
    }

    @Test
    fun anotherTabHasNothingSelected() {
        show()
        val first = open().selected()
        open()
        assertNull(first.selectedText)
        node(SELECTION_COPY_TAG).assertDoesNotExist()
    }

    @Test
    fun androidsToolbarHasItWhereThereIsNoBar() {
        show()
        val session = open()
        assertTrue(session.offersSelectionActions)

        compose.runOnIdle { session.update { it.copy(isFullScreen = true) } }
        compose.waitForIdle()
        assertFalse(session.offersSelectionActions)
        session.selected()
        assertEquals("some text", session.selectedText)
        node(SELECTION_COPY_TAG).assertDoesNotExist()
    }

    @Test
    fun itComesBeforeTheMediaAndBringsBackABarThatIsAway() {
        show { it.copy(collapseStrategy = CollapseStrategy.Hide) }
        val session = open()
        compose.runOnIdle { session.updateMedia { it.playing().withMetadata("Song", "Band") } }
        node(MEDIA_BUTTON_TAG).assertIsDisplayed()
        compose.runOnIdle { session.scrollTo(800) }
        compose.waitForIdle()
        session.selected()

        node(SELECTION_COPY_TAG).assertIsDisplayed()
        node(MENU_BUTTON_TAG).assertIsDisplayed()
        node(MEDIA_BUTTON_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theCardHasRoomForTheirNames() {
        show(TABLET) { it.copy(expandedBarStyle = ExpandedBarStyle.TwoRows) }
        open().selected()

        for (tag in ACTIONS) node(tag).assertIsDisplayed()
        for (name in listOf("Copy", "Search", "Share")) compose.onNodeWithText(name).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theUrlPillGrowsForThem() {
        show(TABLET)
        open().selected()

        for (tag in ACTIONS) node(tag).assertIsDisplayed().assertWidthIsAtLeast(48.dp)
    }

    private companion object {
        val ACTIONS = listOf(SELECTION_COPY_TAG, SELECTION_SEARCH_TAG, SELECTION_SHARE_TAG, SELECTION_MORE_TAG)
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
    }
}
