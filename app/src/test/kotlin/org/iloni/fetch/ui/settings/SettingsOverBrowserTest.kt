package org.iloni.fetch.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.appicon.AppIcons
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.settings.SearchEngines
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.engine.ENGINE_SURFACE_TAG
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeLauncherEntries
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.Fold
import org.iloni.fetch.tier.FoldOrientation
import org.iloni.fetch.tier.FoldState
import org.iloni.fetch.tier.LayoutTierPolicy
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.FetchAppTheme
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.browser.MENU_SETTINGS_TAG
import org.iloni.fetch.ui.browser.MENU_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Settings over the browser, mounted as `MainActivity` mounts it: opened from the menu, and
 * closed by Back or its back button onto the same tab and page. A fold, unfold or resize
 * while it is open changes only the layout underneath.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w750dp-h960dp")
class SettingsOverBrowserTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository()
    private val library = fakeLibrary()
    private var window by mutableStateOf(COVER)

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show() {
        compose.setContent {
            FetchAppTheme(mode = ThemeMode.System) {
                Box {
                    var settingsOpen by rememberSaveable { mutableStateOf(false) }
                    BrowserScreen(
                        controller = controller,
                        settings = settings,
                        window = window,
                        shortcuts = FakeShortcutRepository(),
                        library = library,
                        downloads = testDownloadManager(scope),
                        onOpenSettings = { settingsOpen = true },
                        covered = settingsOpen,
                    )
                    SettingsHost(
                        open = settingsOpen,
                        onClose = { settingsOpen = false },
                        settings = settings,
                        extensions = engine.extensions,
                        cleaner = library.cleaner,
                        about = AboutInfo("0.1.0", 1, ReleaseChannel.Dev, engine.info),
                        appIcons = AppIcons(ReleaseChannel.Dev, FakeLauncherEntries(AppIcon.Dev)),
                        onOpenLink = { url ->
                            settingsOpen = false
                            controller.openTab(url, isPrivate = false)
                        },
                        tier = LayoutTierPolicy.tier(window),
                    )
                }
            }
        }
    }

    private fun load(vararg urls: String): FakeEngineSession {
        lateinit var session: FakeEngineSession
        compose.runOnIdle {
            val opened = controller.openSession()
            urls.forEach { url ->
                opened.loadUrl(url)
                engine.session.finishLoading(title = "A page")
            }
            session = engine.session
        }
        return session
    }

    private fun openSettings() {
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_SETTINGS_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_TAG).assertIsDisplayed()
    }

    private fun back() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun surfaceId(): Int = compose.onNodeWithTag(ENGINE_SURFACE_TAG).fetchSemanticsNode().id

    private fun moveTo(geometry: WindowGeometry) {
        compose.runOnIdle { window = geometry }
        compose.waitForIdle()
    }

    @Test
    fun theMenuOpensSettingsOverThePageAndItsBackButtonReturns() {
        show()
        val session = load("https://example.com/")
        val surface = surfaceId()

        openSettings()
        compose.onNodeWithTag(MENU_TAG).assertDoesNotExist()
        // The browser underneath is covered: nothing of it is offered to accessibility.
        compose.onNodeWithTag(ADDRESS_TAG).assertDoesNotExist()

        compose.onNodeWithTag(SETTINGS_BACK_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()
        assertSame(session, controller.session.value)
        assertEquals(surface, surfaceId())
        assertEquals(0, session.reloads)
    }

    @Test
    fun backClosesSettingsBeforeThePageGoesBack() {
        show()
        val session = load("https://example.com/one", "https://example.com/two")
        compose.runOnIdle { assert(session.state.value.canGoBack) }

        openSettings()
        back()

        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        compose.runOnIdle { assertEquals("https://example.com/two", session.state.value.url) }

        // With Settings closed, Back is the page's again.
        back()
        compose.runOnIdle { assertEquals("https://example.com/one", session.state.value.url) }
    }

    @Test
    fun aChangedSettingReachesTheBrowserAtOnce() {
        show()
        load("https://example.com/")
        moveTo(INNER)
        openSettings()

        compose.openSettingsPage(SettingsPage.Toolbar)
        compose.onNodeWithTag(pillSideTag(UrlPillSide.Left)).performScrollTo().performClick()
        compose.openSettingsPage(SettingsPage.Search)
        compose.onNodeWithTag(searchEngineTag(SearchEngines.DuckDuckGo)).performScrollTo().performClick()
        compose.onNodeWithTag(SETTINGS_BACK_TAG).performClick()

        compose.runOnIdle {
            assertEquals(UrlPillSide.Left, settings.current.value.urlPillSide)
            assertEquals(SearchEngines.DuckDuckGo, settings.current.value.searchEngine)
        }
        // A search typed now goes to the new engine.
        compose.runOnIdle { controller.submit("fetch browser", settings.current.value.searchEngine.searchTemplate) }
        compose.runOnIdle {
            assert(
                engine.session.loadedUrls
                    .last()
                    .startsWith("https://duckduckgo.com/"),
            )
        }
    }

    @Test
    fun foldingAndUnfoldingKeepSettingsOpenAndThePageUntouched() {
        show()
        val session = load("https://example.com/article")
        val surface = surfaceId()
        openSettings()
        // On the cover screen, the dock picks the page.
        compose.onNodeWithTag(SETTINGS_DOCK_TAG).assertIsDisplayed()
        compose.openSettingsPage(SettingsPage.Appearance)
        compose.onNodeWithTag(themeTag(ThemeMode.Dark)).performScrollTo()

        // Unfolded, the pages are listed beside the same one.
        moveTo(INNER)
        compose.onNodeWithTag(SETTINGS_TAG).assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_DOCK_TAG).assertDoesNotExist()
        compose.onNodeWithTag(settingsPageTag(SettingsPage.Appearance)).assertIsSelected()
        compose.onNodeWithTag(themeTag(ThemeMode.System)).performScrollTo().assertIsSelected()
        moveTo(COVER)
        compose.onNodeWithTag(SETTINGS_TAG).assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG).assertTextContains("Appearance")
        moveTo(INNER)

        back()
        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        // Underneath, the tier changed: the Expanded row with its tab strip.
        compose.onNodeWithTag(TAB_STRIP_TAG).assertIsDisplayed()
        assertSame(session, controller.session.value)
        assertEquals(surface, surfaceId())
        assertEquals(1, engine.sessions.size)
        assertEquals(listOf("https://example.com/article"), session.loadedUrls)
        assertEquals(0, session.reloads)
        assertFalse(session.isClosed)
    }

    @Test
    fun theSourceLinkOpensInANewTabAndClosesSettings() {
        show()
        load("https://example.com/")
        openSettings()
        compose.openSettingsPage(SettingsPage.About)

        compose.onNodeWithTag(SETTINGS_SOURCE_TAG).performScrollTo().performClick()

        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(2, controller.tabs.value.tabs.size)
            assertEquals(
                SOURCE_URL,
                controller.tabs.value.activeTab
                    ?.url,
            )
        }
    }

    private companion object {
        val COVER = WindowGeometry(widthDp = 411f, heightDp = 960f)
        val INNER =
            WindowGeometry(
                widthDp = 750f,
                heightDp = 832f,
                folds = listOf(Fold(FoldOrientation.Vertical, FoldState.Flat)),
            )
    }
}
