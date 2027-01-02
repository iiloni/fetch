package org.iloni.fetch.ui.extensions

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.browser.AD_BLOCKER_SHEET_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.browser.MENU_AD_BLOCKER_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The menu's button for uBlock Origin's popup, and the sheet the popup is in. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class AdBlockerSheetTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val popups get() = engine.extensions.popups

    @After
    fun stopController() = scope.cancel()

    private fun showPage(
        isPrivate: Boolean = false,
        status: AdBlockerStatus = AdBlockerStatus.Installed("1.0", enabledInPrivate = true),
    ): FakeEngineSession {
        engine.extensions.status.value = status
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(),
                    window = WindowGeometry(411f, 914f),
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                )
            }
        }
        compose.runOnIdle {
            controller.openTab("https://example.com/", isPrivate = isPrivate)
            engine.session.finishLoading(title = "A page")
        }
        return engine.session
    }

    private fun button() = compose.onNodeWithTag(MENU_AD_BLOCKER_TAG)

    private fun openMenu() = compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()

    private fun openSheet() {
        openMenu()
        button().performScrollTo().performClick()
        compose.onNodeWithTag(AD_BLOCKER_SHEET_TAG).assertIsDisplayed()
    }

    @Test
    fun itOpensThePopupForThePageOnScreen() {
        val page = showPage()
        openSheet()
        assertSame(page, popups.single().page)
        assertFalse(popups.single().isClosed)
    }

    @Test
    fun aPopupThatClosesItselfTakesTheSheetWithIt() {
        showPage()
        openSheet()
        compose.runOnIdle { popups.single().session.requestClose() }
        compose.onNodeWithTag(AD_BLOCKER_SHEET_TAG).assertDoesNotExist()
        compose.runOnIdle { assertTrue(popups.single().isClosed) }
    }

    @Test
    fun anotherTabClosesIt() {
        showPage()
        openSheet()
        compose.runOnIdle { controller.openNewTabPage(isPrivate = false) }
        compose.onNodeWithTag(AD_BLOCKER_SHEET_TAG).assertDoesNotExist()
        compose.runOnIdle { assertTrue(popups.single().isClosed) }
    }

    @Test
    fun itSaysThatItIsOffForTheSite() {
        showPage()
        engine.extensions.adBlockerOff.value = true
        openMenu()
        button().assertIsEnabled().assert(hasContentDescription("Ad blocker, Off for this site"))
    }

    @Test
    fun aPrivateTabHasNone() {
        showPage(isPrivate = true)
        openMenu()
        button().assertIsNotEnabled().assert(hasContentDescription("Ad blocker, Not in private tabs"))
    }

    @Test
    fun norHasFetchBeforeItIsInstalled() {
        showPage(status = AdBlockerStatus.Downloading)
        openMenu()
        button().assertIsNotEnabled().assert(hasContentDescription("Ad blocker, Not installed yet"))
    }

    @Test
    fun norHasANewTabPage() {
        showPage()
        compose.runOnIdle { controller.openNewTabPage(isPrivate = false) }
        openMenu()
        button().assertIsNotEnabled()
    }
}
