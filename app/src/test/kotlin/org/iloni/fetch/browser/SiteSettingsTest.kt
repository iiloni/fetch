package org.iloni.fetch.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.sites.SiteOverride
import org.iloni.fetch.core.engine.CapturePermissions
import org.iloni.fetch.core.engine.SitePermission
import org.iloni.fetch.core.engine.SitePermissionChoice
import org.iloni.fetch.core.engine.SitePermissionChoice.Allow
import org.iloni.fetch.core.engine.SitePermissionChoice.Ask
import org.iloni.fetch.core.engine.SitePermissionChoice.Block
import org.iloni.fetch.core.engine.SitePermissionKind
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.MemorySiteOverrideRepository
import org.iloni.fetch.testing.testBrowserController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

private const val CALLS = "https://calls.example"
private const val MAPS = "https://maps.example"

/** Every site's choices and permissions in one place: changing, resetting, enforcing, private tabs. */
@RunWith(AndroidJUnit4::class)
class SiteSettingsTest {
    private val engine = FakeBrowserEngine()
    private val repository = MemorySiteOverrideRepository()
    private val errors = mutableListOf<String>()
    private lateinit var controller: BrowserController

    private val settings get() = controller.siteSettings

    private fun TestScope.start() {
        controller =
            testBrowserController(
                engine = engine,
                scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                siteOverrides = repository,
                onError = { message, _ -> errors += message },
            )
        runCurrent()
    }

    private suspend fun site(
        origin: String,
        isPrivate: Boolean = false,
    ) = settings.site(origin, isPrivate).first()

    private suspend fun choose(
        origin: String,
        kind: SitePermissionKind,
        choice: SitePermissionChoice,
        isPrivate: Boolean = false,
    ) {
        val site = site(origin, isPrivate)
        settings.setPermission(site, site.permissions.first { it.kind == kind }, choice)
    }

    private fun capture(
        url: String,
        isPrivate: Boolean = false,
    ) = checkNotNull(engine.capturePolicy).permissionsFor(url, isPrivate)

    private fun location(
        site: String,
        choice: SitePermissionChoice,
        isPrivate: Boolean = false,
    ) = SitePermission(site, SitePermissionKind.Location, choice, isPrivate)

    @Test
    fun cameraAndMicrophoneChoicesAreKeptAndEnforcedForTheWholeSite() =
        runTest {
            start()
            assertEquals(CapturePermissions(), capture("$CALLS/room"))

            choose(CALLS, SitePermissionKind.Camera, Allow)
            choose(CALLS, SitePermissionKind.Microphone, Block)
            assertEquals(CapturePermissions(Allow, Block), capture("$CALLS/room"))
            assertEquals("no other site", CapturePermissions(), capture("https://other.example/"))
            val row = repository.state.value.single()
            assertEquals(CALLS to (true to false), row.origin to (row.camera to row.microphone))

            choose(CALLS, SitePermissionKind.Camera, Ask)
            choose(CALLS, SitePermissionKind.Microphone, Ask)
            assertEquals(CapturePermissions(), capture("$CALLS/room"))
            assertTrue(repository.state.value.isEmpty())
        }

    @Test
    fun storedChoicesAreEnforcedFromTheStart() =
        runTest {
            repository.state.value = listOf(SiteOverride(CALLS, null, 0, camera = false))
            start()
            assertEquals(CapturePermissions(camera = Block), capture("$CALLS/"))
        }

    @Test
    fun enginePermissionsAreChangedInTheEngine() =
        runTest {
            engine.sitePermissions.stored += location(MAPS, Ask)
            start()
            assertFalse(site(MAPS).hasChoices)
            choose(MAPS, SitePermissionKind.Location, Block)
            assertEquals(listOf(location(MAPS, Block)), engine.sitePermissions.stored)
            assertEquals(listOf(location(MAPS, Block)), site(MAPS).answeredPermissions)
        }

    @Test
    fun theListHoldsEverySiteWithAnythingOfItsOwnByName() =
        runTest {
            repository.state.value =
                listOf(SiteOverride("https://www.zoo.example", true, 0), SiteOverride(CALLS, null, 0, camera = true))
            engine.sitePermissions.stored += location(MAPS, Allow)
            engine.sitePermissions.stored += location("https://asked.example", Ask)
            engine.sitePermissions.stored += location("https://hidden.example", Allow, isPrivate = true)
            start()
            val sites = settings.sites().first()
            assertEquals(listOf(CALLS, MAPS, "https://www.zoo.example"), sites.map { it.origin })
            assertEquals(listOf(location(MAPS, Allow)), sites[1].answeredPermissions)
            assertEquals(true, sites[2].desktop)
        }

    @Test
    fun resettingASiteForgetsEverythingOfItAndNothingOfOthers() =
        runTest {
            repository.state.value =
                listOf(
                    SiteOverride(MAPS, true, 0, darkPages = false, camera = true, microphone = true),
                    SiteOverride(CALLS, false, 0),
                )
            engine.sitePermissions.stored += location(MAPS, Allow)
            engine.sitePermissions.stored += location(CALLS, Allow)
            start()

            settings.reset(site(MAPS))
            assertFalse(site(MAPS).hasChoices)
            assertEquals(CapturePermissions(), capture("$MAPS/"))
            assertEquals(listOf(location(MAPS, Ask), location(CALLS, Allow)), engine.sitePermissions.stored)
            assertEquals(listOf(CALLS), repository.state.value.map { it.origin })
        }

    @Test
    fun resettingAllSitesLeavesPrivateBrowsingAlone() =
        runTest {
            repository.state.value = listOf(SiteOverride(MAPS, true, 0), SiteOverride(CALLS, null, 0, camera = false))
            engine.sitePermissions.stored += location(MAPS, Allow)
            engine.sitePermissions.stored += location(MAPS, Allow, isPrivate = true)
            start()
            settings.resetAll()
            assertTrue(repository.state.value.isEmpty())
            assertTrue(settings.sites().first().isEmpty())
            assertEquals(listOf(location(MAPS, Ask), location(MAPS, Allow, true)), engine.sitePermissions.stored)
        }

    @Test
    fun privateChoicesStayInMemoryAndEndWithPrivateBrowsing() =
        runTest {
            start()
            controller.openTab("$CALLS/", isPrivate = true)
            engine.session.finishLoading()
            choose(CALLS, SitePermissionKind.Camera, Allow, isPrivate = true)
            settings.setDark(site(CALLS, isPrivate = true), true)
            settings.setDesktop(site(CALLS, isPrivate = true), true)

            assertEquals(CapturePermissions(camera = Allow), capture("$CALLS/", isPrivate = true))
            assertEquals("regular tabs never see it", CapturePermissions(), capture("$CALLS/"))
            assertFalse(site(CALLS).hasChoices)
            assertTrue("nor does Settings", settings.sites().first().isEmpty())
            assertTrue((repository.writes + repository.darkWrites + repository.captureWrites).isEmpty())
            assertTrue(repository.state.value.isEmpty())

            controller.closeAllPrivateTabs()
            assertEquals(CapturePermissions(), capture("$CALLS/", isPrivate = true))
            assertFalse(site(CALLS, isPrivate = true).hasChoices)
        }

    @Test
    fun aPrivateTabHasNothingToResetUntilItDepartsFromTheRegularChoices() =
        runTest {
            repository.state.value = listOf(SiteOverride(CALLS, true, 0, darkPages = true))
            start()
            assertTrue(site(CALLS).hasChoices)
            assertFalse(site(CALLS, isPrivate = true).hasChoices)

            settings.setDesktop(site(CALLS, isPrivate = true), null)
            assertTrue(site(CALLS, isPrivate = true).hasChoices)
            settings.reset(site(CALLS, isPrivate = true))
            assertFalse(site(CALLS, isPrivate = true).hasChoices)
            assertEquals(true, site(CALLS, isPrivate = true).desktop)
        }

    @Test
    fun regularPermissionsNeverReachPrivateTabsButLayoutAndDarkPagesDo() =
        runTest {
            repository.state.value = listOf(SiteOverride(CALLS, true, 0, darkPages = true, camera = true))
            engine.sitePermissions.stored += location(CALLS, Allow)
            start()
            val private = site(CALLS, isPrivate = true)
            assertEquals(true to true, private.desktop to private.dark)
            assertTrue(private.answeredPermissions.isEmpty())
            assertEquals(CapturePermissions(), capture("$CALLS/", isPrivate = true))
        }

    @Test
    fun resettingInPrivateReturnsToTheRegularChoices() =
        runTest {
            repository.state.value = listOf(SiteOverride(CALLS, true, 0))
            start()
            settings.setDesktop(site(CALLS, isPrivate = true), false)
            assertEquals(false, site(CALLS, isPrivate = true).desktop)
            settings.reset(site(CALLS, isPrivate = true))
            assertEquals(true, site(CALLS, isPrivate = true).desktop)
            assertEquals(true, repository.desktopModes[CALLS])
            assertTrue(repository.writes.isEmpty())
        }

    @Test
    fun aPermissionThatCannotBeSavedIsTakenBack() =
        runTest {
            repository.failWrites = IOException("disk full")
            start()
            choose(CALLS, SitePermissionKind.Camera, Allow)
            assertEquals(listOf("Could not save the site's camera setting"), errors)
            assertEquals(CapturePermissions(), capture("$CALLS/"))
        }

    @Test
    fun anEngineThatCannotTellStillShowsFetchsOwnChoices() =
        runTest {
            repository.state.value = listOf(SiteOverride(CALLS, true, 0))
            engine.sitePermissions.readFailure = IllegalStateException("no engine")
            start()
            assertEquals(listOf(CALLS), settings.sites().first().map { it.origin })
            assertEquals(listOf("Could not read the site's permissions"), errors)
        }
}
