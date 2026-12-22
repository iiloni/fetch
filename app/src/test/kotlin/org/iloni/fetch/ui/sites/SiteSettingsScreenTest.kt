package org.iloni.fetch.ui.sites

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.sites.SiteOverride
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.SitePermission
import org.iloni.fetch.core.engine.SitePermissionChoice
import org.iloni.fetch.core.engine.SitePermissionKind
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.MemorySiteOverrideRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.browser.MENU_SITE_TAG
import org.iloni.fetch.ui.browser.SITE_SHEET_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private const val SITE = "https://example.com"
private const val MAPS = "https://maps.example"
private const val PAUSED = "Paused in the light theme"

/** The open site's sheet over the browser, and Settings' Sites page. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class SiteSettingsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val isAppDark = MutableStateFlow(true)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val repository = MemorySiteOverrideRepository()
    private val controller: BrowserController =
        testBrowserController(engine, scope, siteOverrides = repository, isAppDark = isAppDark)

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun showBrowser(
        url: String?,
        isPrivate: Boolean = false,
    ): FakeEngineSession? {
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
        if (url == null) return null
        compose.runOnIdle {
            controller.openTab(url, isPrivate = isPrivate)
            engine.session.finishLoading(title = "A page")
        }
        return engine.session
    }

    private fun openSheet() {
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_SITE_TAG).performScrollTo().performClick()
        compose.onNodeWithTag(SITE_SHEET_TAG).assertIsDisplayed()
    }

    private fun showSites(darkTheme: Boolean = false) {
        compose.setContent {
            FetchTheme(darkTheme = darkTheme) {
                Column(Modifier.verticalScroll(rememberScrollState())) { SitesPageHost(controller.siteSettings) }
            }
        }
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    /** Picks [choice] from the permission's dropdown. */
    private fun choose(
        kind: SitePermissionKind,
        choice: SitePermissionChoice,
    ) {
        tap(sitePermissionRowTag(kind))
        compose.onNodeWithTag(sitePermissionTag(kind, choice)).performClick()
        compose.onNodeWithTag(sitePermissionTag(kind, choice)).assertDoesNotExist()
    }

    private fun assertChoice(
        kind: SitePermissionKind,
        label: String,
    ) {
        compose.onNodeWithTag(sitePermissionRowTag(kind)).performScrollTo().assertTextContains(label)
    }

    private fun location(choice: SitePermissionChoice) = SitePermission(MAPS, SitePermissionKind.Location, choice)

    @Test
    fun theSheetShowsAndChangesTheOpenSitesSettings() {
        engine.sitePermissions.stored += SitePermission(SITE, SitePermissionKind.Location, SitePermissionChoice.Allow)
        val session = checkNotNull(showBrowser("$SITE/page"))
        openSheet()
        compose.onNodeWithTag(siteLayoutTag(null)).assertIsSelected()
        assertChoice(SitePermissionKind.Location, "Allow")

        tap(siteLayoutTag(true))
        tap(siteDarkTag(true))
        choose(SitePermissionKind.Camera, SitePermissionChoice.Block)
        choose(SitePermissionKind.Location, SitePermissionChoice.Ask)
        compose.runOnIdle {
            assertEquals("the layout reloads the page behind the sheet", 1, session.desktopReloads)
            assertEquals(mapOf(SITE to true), engine.darkPageSites)
            val row = repository.state.value.single()
            assertEquals(
                listOf(true, true, false, null),
                listOf(row.desktopMode, row.darkPages, row.camera, row.microphone),
            )
            assertEquals(
                SitePermissionChoice.Ask,
                engine.sitePermissions.stored
                    .single()
                    .choice,
            )
        }
        assertChoice(SitePermissionKind.Camera, "Block")

        tap(SITE_RESET_TAG)
        compose.runOnIdle { assertTrue(repository.state.value.isEmpty()) }
        compose.onNodeWithTag(SITE_RESET_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(siteLayoutTag(null)).performScrollTo().assertIsSelected()
    }

    @Test
    fun aPermissionsDropdownMarksItsChoiceAndPickingItAgainChangesNothing() {
        showBrowser("$SITE/page")
        openSheet()
        tap(sitePermissionRowTag(SitePermissionKind.Camera))
        val asks = sitePermissionTag(SitePermissionKind.Camera, SitePermissionChoice.Ask)
        compose.onNodeWithTag(asks).assertIsSelected()
        compose
            .onNodeWithTag(sitePermissionTag(SitePermissionKind.Camera, SitePermissionChoice.Block))
            .assertIsNotSelected()

        compose.onNodeWithTag(asks).performClick()
        compose.onNodeWithTag(asks).assertDoesNotExist()
        compose.onNodeWithTag(SITE_SHEET_TAG).assertIsDisplayed()
        assertChoice(SitePermissionKind.Camera, "Ask")
        compose.runOnIdle { assertTrue(repository.captureWrites.isEmpty()) }
    }

    @Test
    fun aPrivateTabsSheetSaysSoAndWritesNothing() {
        repository.state.value = listOf(SiteOverride(SITE, null, 0, camera = true))
        showBrowser("$SITE/page", isPrivate = true)
        openSheet()
        compose.onNodeWithTag(SITE_PRIVATE_TAG).assertIsDisplayed()
        assertChoice(SitePermissionKind.Camera, "Ask")
        choose(SitePermissionKind.Microphone, SitePermissionChoice.Allow)
        tap(siteLayoutTag(true))
        compose.onNodeWithTag(SITE_RESET_TAG).performScrollTo().assertIsEnabled()
        compose.runOnIdle {
            assertTrue((repository.writes + repository.captureWrites).isEmpty())
            assertEquals(1, repository.state.value.size)
        }
    }

    @Test
    fun theSheetSaysWhetherTheConnectionIsSecure() {
        showBrowser("http://plain.example/")
        openSheet()
        compose.onNodeWithTag(SITE_SECURITY_TAG).assertTextEquals("Not secure")
        compose.onNodeWithText("http://plain.example").assertIsDisplayed()
    }

    @Test
    fun aNewTabHasNoSiteToSet() {
        showBrowser(null)
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_SITE_TAG).performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun backClosesTheSheet() {
        showBrowser("$SITE/")
        openSheet()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag(SITE_SHEET_TAG).assertDoesNotExist()
    }

    @Test
    fun theSitesPageListsSitesAndOpensTheirControls() {
        repository.state.value = listOf(SiteOverride(SITE, true, 0, camera = false))
        engine.sitePermissions.stored += location(SitePermissionChoice.Allow)
        showSites()
        compose.onNodeWithText("Desktop pages, Camera blocked").assertIsDisplayed()
        compose.onNodeWithText("Location allowed").assertIsDisplayed()

        tap(siteRowTag(MAPS))
        choose(SitePermissionKind.Location, SitePermissionChoice.Ask)
        // Its last choice is gone, but it stays under the finger until it is closed.
        compose.onNodeWithTag(siteRowTag(MAPS)).performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(location(SitePermissionChoice.Ask)), engine.sitePermissions.stored) }
        tap(siteRowTag(MAPS))
        compose.onNodeWithTag(siteRowTag(MAPS)).assertDoesNotExist()
        compose.onNodeWithTag(siteRowTag(SITE)).assertExists()
    }

    @Test
    fun resettingOneSiteRemovesItFromTheList() {
        repository.state.value = listOf(SiteOverride(SITE, true, 0), SiteOverride(MAPS, false, 0))
        showSites()
        tap(siteRowTag(SITE))
        tap(SITE_RESET_TAG)
        compose.onNodeWithTag(siteRowTag(SITE)).assertDoesNotExist()
        compose.runOnIdle { assertEquals(mapOf(MAPS to false), repository.desktopModes) }
    }

    @Test
    fun resettingAllSitesAsksFirst() {
        repository.state.value = listOf(SiteOverride(SITE, true, 0))
        engine.sitePermissions.stored += location(SitePermissionChoice.Block)
        showSites()
        tap(SITES_RESET_ALL_TAG)
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(1, repository.state.value.size) }

        tap(SITES_RESET_ALL_TAG)
        compose.onNodeWithTag(SITES_RESET_ALL_CONFIRM_TAG).performClick()
        compose.onNodeWithTag(SITES_EMPTY_TAG).assertIsDisplayed()
        compose.onNodeWithTag(SITES_RESET_ALL_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(repository.state.value.isEmpty())
            assertEquals(listOf(location(SitePermissionChoice.Ask)), engine.sitePermissions.stored)
        }
    }

    @Test
    fun privateBrowsingsSitesAreNeverListed() {
        controller.openTab("$SITE/", isPrivate = true)
        engine.sitePermissions.stored += location(SitePermissionChoice.Allow).copy(isPrivate = true)
        showSites()
        compose.onNodeWithTag(SITES_EMPTY_TAG).assertIsDisplayed()
    }

    @Test
    fun theSheetShowsDarkPagesPausedWhileTheAppIsLight() {
        isAppDark.value = false
        repository.state.value = listOf(SiteOverride(SITE, null, 0, darkPages = true))
        showBrowser("$SITE/page")
        openSheet()
        compose.onNodeWithText(PAUSED).performScrollTo().assertIsDisplayed()
        // What was chosen still shows, but cannot be changed where it would not show.
        compose.onNodeWithTag(siteDarkTag(true)).assertIsSelected().assertIsNotEnabled()
        tap(siteDarkTag(false))
        compose.runOnIdle { assertTrue(repository.darkWrites.isEmpty()) }
        compose.onNodeWithTag(siteLayoutTag(true)).performScrollTo().assertIsEnabled()

        compose.runOnIdle { isAppDark.value = true }
        compose.onNodeWithText(PAUSED).assertDoesNotExist()
        compose.onNodeWithTag(siteDarkTag(true)).assertIsSelected().assertIsEnabled()
    }

    @Test
    fun theSitesPageChangesAndResetsDarkPagesWhileTheAppIsLight() {
        repository.state.value = listOf(SiteOverride(SITE, null, 0, darkPages = true))
        showSites()
        compose.onNodeWithText("Dark pages").assertIsDisplayed()
        tap(siteRowTag(SITE))
        compose.onNodeWithText(PAUSED).performScrollTo().assertIsDisplayed()

        tap(siteDarkTag(false))
        compose.runOnIdle {
            assertEquals(
                false,
                repository.state.value
                    .single()
                    .darkPages,
            )
        }
        tap(SITE_RESET_TAG)
        compose.runOnIdle { assertTrue(repository.state.value.isEmpty()) }
    }

    @Test
    fun theSitesPageSaysNothingOfAPauseInTheDarkTheme() {
        repository.state.value = listOf(SiteOverride(SITE, null, 0, darkPages = true))
        showSites(darkTheme = true)
        tap(siteRowTag(SITE))
        compose.onNodeWithTag(siteDarkTag(true)).performScrollTo().assertIsSelected()
        compose.onNodeWithText(PAUSED).assertDoesNotExist()
    }
}
