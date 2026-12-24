package org.iloni.fetch.browser

import android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
import android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE
import android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.EnginePermissionRequest
import org.iloni.fetch.core.engine.SitePermissionKind
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSavedTabRepository
import org.iloni.fetch.testing.solidIcon
import org.iloni.fetch.testing.temporaryDirectory
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Background tabs giving their memory back (`onTrimMemory`), and coming back as they were. */
@RunWith(AndroidJUnit4::class)
class TabSuspensionTest {
    private val engine = FakeBrowserEngine()
    private val savedTabs = FakeSavedTabRepository()
    private val history = FakeHistoryRepository()
    private val thumbnailDirectory = temporaryDirectory()
    private val faviconDirectory = temporaryDirectory()
    private lateinit var controller: BrowserController

    private fun TestScope.start() {
        val io = StandardTestDispatcher(testScheduler)
        controller =
            testBrowserController(
                engine = engine,
                scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                savedTabs = savedTabs,
                history = history,
                thumbnails = TabThumbnailStore(thumbnailDirectory, io = io),
                favicons = FaviconStore(faviconDirectory, io = io),
            )
        runCurrent()
    }

    private fun TestScope.settle() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    /** Opens a tab at [name]'s site, shown and loaded. */
    private fun open(
        name: String,
        isPrivate: Boolean = false,
    ): Pair<String, FakeEngineSession> {
        val id = controller.openTab("https://$name.example/", isPrivate = isPrivate)
        val session = engine.session
        session.finishLoading(title = name)
        return id to session
    }

    private fun TestScope.trim(level: Int = TRIM_MEMORY_BACKGROUND) {
        controller.onTrimMemory(level)
        settle()
    }

    private val state get() = controller.tabs.value

    // Suspending and coming back

    @Test
    fun aBackgroundTabClosesItsSessionAndReopensWithItsHistory() =
        runTest {
            start()
            val (one, session) = open("one")
            session.loadUrl("https://one.example/next")
            session.finishLoading(title = "Next")
            val (_, active) = open("two")
            settle()
            val visits = history.state.value

            trim()
            assertTrue(session.isClosed)
            assertFalse("never the tab on screen", active.isClosed)
            assertSame(active, controller.session.value)
            assertEquals("the tab itself stays", "Next", state.find(one)?.title)
            assertEquals(2, engine.sessions.size)

            controller.selectTab(one)
            val reopened = engine.session
            assertNotSame(session, reopened)
            assertSame(reopened, controller.session.value)
            assertEquals("https://one.example/next", reopened.state.value.url)
            assertTrue("with somewhere to go back to", reopened.state.value.canGoBack)
            assertTrue("restored, not loaded anew", reopened.loadedUrls.isEmpty())
            settle()
            assertEquals("coming back is not a visit", visits, history.state.value)
        }

    @Test
    fun aSuspendedRegularTabsStateIsSaved() =
        runTest {
            start()
            val (one, session) = open("one")
            open("two")
            val expected = session.saveState()
            trim()
            assertTrue(session.isClosed)
            assertEquals(
                expected,
                savedTabs.state.value
                    .single { it.id == one }
                    .sessionStateJson,
            )

            // And stays so when the strip is written again while the tab has no session.
            open("three")
            settle()
            assertEquals(
                expected,
                savedTabs.state.value
                    .single { it.id == one }
                    .sessionStateJson,
            )
        }

    @Test
    fun aSuspendedPrivateTabComesBackAndNothingOfItIsWritten() =
        runTest {
            start()
            val (one, session) = open("secret-one", isPrivate = true)
            session.loadUrl("https://secret-one.example/next")
            session.finishLoading()
            session.showFavicon(solidIcon(Color.RED))
            open("secret-two", isPrivate = true)
            trim()
            assertTrue(session.isClosed)

            controller.selectTab(one)
            assertEquals("https://secret-one.example/next", engine.session.state.value.url)
            assertTrue(engine.session.isPrivate)
            assertTrue(engine.session.state.value.canGoBack)
            assertEquals(1, engine.session.snapshotRestores)
            settle()
            assertTrue(
                savedTabs.writes.flatten().none { "secret" in it.url || "secret" in it.sessionStateJson.orEmpty() },
            )
            assertTrue(thumbnailDirectory.listFiles().orEmpty().isEmpty())
            assertTrue(faviconDirectory.listFiles().orEmpty().isEmpty())
        }

    @Test
    fun aSuspendedPrivateTabOnABlankPageKeepsItsHistory() =
        runTest {
            start()
            val (one, session) = open("secret-one", isPrivate = true)
            session.loadUrl("about:blank")
            session.finishLoading()
            open("secret-two", isPrivate = true)
            trim()
            assertTrue(session.isClosed)

            controller.selectTab(one)
            assertSame(engine.session, controller.session.value)
            assertTrue(engine.session.state.value.canGoBack)
        }

    // How much is asked for

    @Test
    fun leavingTheScreenKeepsTheTabsShownLast() =
        runTest {
            start()
            val sessions = (1..6).map { open("site$it").second }
            controller.selectTab(state.normalTabs.single { it.url == "https://site1.example/" }.id)

            trim(TRIM_MEMORY_UI_HIDDEN)
            // On screen: 1. Shown last before it: 6, 5 and 4.
            assertEquals(listOf(false, true, true, false, false, false), sessions.map { it.isClosed })

            trim(TRIM_MEMORY_BACKGROUND)
            assertEquals(listOf(false, true, true, true, true, true), sessions.map { it.isClosed })
        }

    @Test
    @Suppress("DEPRECATION")
    fun aLevelThatAsksNothingLeavesEveryTab() =
        runTest {
            start()
            val (_, session) = open("one")
            open("two")
            trim(TRIM_MEMORY_RUNNING_MODERATE)
            assertFalse(session.isClosed)
            assertEquals(0, session.stateFlushes)
        }

    // What must not be cut short

    @Test
    fun aTabInTheMiddleOfSomethingStaysOpen() =
        runTest {
            start()
            val (_, playing) = open("music")
            playing.updateMedia { it.playing() }
            val (_, paused) = open("podcast")
            paused.updateMedia { it.playing().paused() }
            val (_, call) = open("call")
            call.update { it.copy(isCapturing = true) }
            val (_, asking) = open("asking")
            asking.requestPermission(siteRequest())
            val (_, loading) = open("form")
            loading.loadUrl("https://form.example/submit")
            val (_, idle) = open("idle")
            open("active")

            trim()
            assertFalse(playing.isClosed)
            assertFalse("the system's controls can still resume it", paused.isClosed)
            assertFalse(call.isClosed)
            assertFalse(asking.isClosed)
            assertFalse(loading.isClosed)
            assertTrue(idle.isClosed)
        }

    private fun siteRequest() =
        EnginePermissionRequest.ContentPermission(
            host = "asking.example",
            kinds = setOf(SitePermissionKind.Location),
            isPrivate = false,
            onResult = {},
        )

    // Races

    @Test
    fun aTabShownWhileItsStateIsGatheredStaysOpen() =
        runTest {
            start()
            val (one, session) = open("one")
            open("two")
            val gate = CompletableDeferred<Unit>().also { session.snapshotGate = it }
            controller.onTrimMemory(TRIM_MEMORY_BACKGROUND)
            runCurrent()
            controller.selectTab(one)
            gate.complete(Unit)
            settle()
            assertFalse(session.isClosed)
            assertSame(session, controller.session.value)
        }

    @Test
    fun aTabClosedWhileItsStateIsGatheredStaysClosed() =
        runTest {
            start()
            val (one, session) = open("one")
            val (two, active) = open("two")
            val gate = CompletableDeferred<Unit>().also { session.snapshotGate = it }
            controller.onTrimMemory(TRIM_MEMORY_BACKGROUND)
            runCurrent()
            controller.closeTab(one)
            controller.forgetClosedTabs()
            gate.complete(Unit)
            settle()
            assertTrue(session.isClosed)
            assertNull(state.find(one))
            assertEquals(
                listOf(two),
                savedTabs.state.value
                    .map { it.id }
                    .filter { it == one || it == two },
            )
            assertSame(active, controller.session.value)
        }

    @Test
    fun aPageThatStartsLoadingMeanwhileStaysOpen() =
        runTest {
            start()
            val (_, session) = open("one")
            open("two")
            val gate = CompletableDeferred<Unit>().also { session.snapshotGate = it }
            controller.onTrimMemory(TRIM_MEMORY_BACKGROUND)
            runCurrent()
            session.loadUrl("https://one.example/redirected")
            gate.complete(Unit)
            settle()
            assertFalse(session.isClosed)
        }

    @Test
    fun askingTwiceSuspendsOnce() =
        runTest {
            start()
            val (one, session) = open("one")
            open("two")
            controller.onTrimMemory(TRIM_MEMORY_UI_HIDDEN)
            controller.onTrimMemory(TRIM_MEMORY_BACKGROUND)
            trim()
            assertTrue(session.isClosed)
            controller.selectTab(one)
            assertEquals("https://one.example/", engine.session.state.value.url)
        }

    // Private browsing's cookies live as long as one of its sessions

    @Test
    fun onePrivateSessionStaysOpenForTheOthers() =
        runTest {
            start()
            val (_, one) = open("secret-one", isPrivate = true)
            val (_, two) = open("secret-two", isPrivate = true)
            controller.switchPrivateMode(isPrivate = false)
            trim()
            assertTrue(one.isClosed)
            assertFalse("private sign-ins would go with the last session", two.isClosed)
        }

    @Test
    fun closingThatSessionOpensASuspendedTabFirst() =
        runTest {
            start()
            val (_, one) = open("secret-one", isPrivate = true)
            val (two, held) = open("secret-two", isPrivate = true)
            controller.switchPrivateMode(isPrivate = false)
            trim()
            assertTrue(one.isClosed)

            controller.closeTab(two)
            assertTrue(held.isClosed)
            val open = engine.sessions.single { it.isPrivate && !it.isClosed }
            assertEquals("https://secret-one.example/", open.state.value.url)
            assertTrue("the browser stays on the regular tab", controller.session.value !== open)
        }

    // Favicons, as pages report them

    @Test
    fun aPagesIconIsKeptForItsSite() =
        runTest {
            start()
            val (_, session) = open("one")
            session.showFavicon(solidIcon(Color.RED))
            settle()
            assertNotNull(controller.favicons.cached("https://one.example/other", isPrivate = false))
            assertEquals(1, faviconDirectory.listFiles().orEmpty().size)
        }

    @Test
    fun aPrivatePagesIconGoesWithTheLastPrivateTab() =
        runTest {
            start()
            val (one, session) = open("secret-one", isPrivate = true)
            session.showFavicon(solidIcon(Color.RED))
            val (two, _) = open("secret-two", isPrivate = true)
            settle()
            val page = "https://secret-one.example/"
            controller.closeTab(one)
            assertNotNull("private browsing goes on", controller.favicons.cached(page, isPrivate = true))
            assertNull(controller.favicons.cached(page, isPrivate = false))
            controller.closeTab(two)
            assertNull(controller.favicons.cached(page, isPrivate = true))

            val (_, again) = open("secret-one", isPrivate = true)
            again.showFavicon(solidIcon(Color.RED))
            controller.closeAllPrivateTabs()
            assertNull(controller.favicons.cached(page, isPrivate = true))
            assertTrue(faviconDirectory.listFiles().orEmpty().isEmpty())
        }
}
