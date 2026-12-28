package org.iloni.fetch.browser

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.LayoutTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Previews put aside for later, and what their pages may do meanwhile. */
@RunWith(AndroidJUnit4::class)
class ParkedPeekTest {
    private val engine = FakeBrowserEngine()
    private val downloads = mutableListOf<DownloadRequest>()
    private lateinit var controller: BrowserController

    private fun TestScope.start() {
        controller =
            testBrowserController(
                engine = engine,
                scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                onDownload = { request, _ -> downloads += request },
            )
        controller.onTierChanged(LayoutTier.Expanded)
        runCurrent()
    }

    private fun open(
        name: String,
        isPrivate: Boolean = false,
    ): Pair<String, FakeEngineSession> {
        val id = controller.openTab("https://$name.example/", isPrivate = isPrivate)
        return id to engine.session.also { it.finishLoading(title = name) }
    }

    private fun park(url: String = LINK): FakeEngineSession {
        controller.peekAt(url, origin = Rect(1f, 2f, 3f, 4f))
        val session = engine.session
        session.finishLoading(title = "Peeked")
        controller.parkPeek()
        return session
    }

    /** The preview is where it waits, and its page out of sight. */
    private fun TestScope.settle() = advanceTimeBy(LinkPeeks.LEAVING_MS + 1)

    private val state get() = controller.tabs.value
    private val parked get() = controller.parkedPeek.value

    @Test
    fun aParkedPeekComesBackAsItWas() =
        runTest {
            start()
            val (one, first) = open("one")
            val tabs = state
            val session = park()
            session.scrollTo(400)
            assertNull(controller.peek.value)
            val peek = parked!!
            assertSame(session, peek.session)
            assertEquals(PeekEnd.Parked, peek.end)
            assertFalse("seen on its way there", session.isShelved)
            settle()
            assertTrue(session.isShelved)
            assertFalse(session.isClosed)
            assertEquals(tabs, state)
            assertSame(first, controller.session.value)

            controller.unparkPeek()
            assertNull(parked)
            assertSame(peek, controller.peek.value)
            assertNull(peek.end)
            assertNull("the page may have gone on since", peek.origin)
            assertEquals(one, peek.sourceTabId)
            assertFalse(session.isShelved)
            assertTrue(session.opensWindows)
            assertEquals(listOf(LINK), session.loadedUrls)
            assertEquals(0, session.reloads)
            assertEquals(400, session.scroll.value.scrollY)
        }

    @Test
    fun aParkedPeekBecomesATabWithoutBeingBroughtBackFirst() =
        runTest {
            start()
            open("one")
            for (place in listOf(PeekPlace.NewTab, PeekPlace.Beside, PeekPlace.Floating)) {
                val session = park()
                val peek = parked!!
                settle()
                val over = state.activeTabId!!
                val id = controller.promoteParkedPeek(place)!!
                assertNull("$place", parked)
                assertNull("$place", controller.peek.value)
                assertEquals(PeekEnd.Kept, peek.end)
                assertEquals("$place", over, state.normalTabs.single { it.id == id }.parentId)
                val shown =
                    when (place) {
                        PeekPlace.Beside -> controller.pairedSession.value
                        PeekPlace.Floating -> controller.floatingSession.value
                        else -> controller.session.value
                    }
                assertSame("$place", session, shown)
                assertFalse("$place", session.isShelved)
                assertTrue("$place", session.opensWindows)
                assertEquals("nothing loads again", listOf(LINK), session.loadedUrls)
                assertEquals(0, session.reloads)
            }
        }

    @Test
    fun behindAnOpenPeekTheParkedOneStaysWhereItIs() =
        runTest {
            start()
            open("one")
            val session = park()
            controller.peekAt("https://other.example/")
            val open = controller.peek.value
            assertNull(controller.promoteParkedPeek(PeekPlace.NewTab))
            assertSame(open, controller.peek.value)
            assertSame(session, parked?.session)
        }

    @Test
    fun broughtBackAtOnceItIsNeverSilenced() =
        runTest {
            start()
            open("one")
            val session = park()
            controller.unparkPeek()
            settle()
            assertFalse(session.isShelved)
            assertSame(session, controller.peek.value?.session)
        }

    @Test
    fun itStaysFromTabToTabAndOutlivesTheOneItIsFrom() =
        runTest {
            start()
            open("one")
            val (two, _) = open("two")
            val session = park()
            val (three, _) = open("three")
            assertSame(session, parked?.session)
            controller.closeTab(two)
            assertSame(session, parked?.session)
            settle()
            assertFalse(session.isClosed)

            controller.unparkPeek()
            assertEquals(three, controller.peek.value?.sourceTabId)
            val kept = controller.promotePeek()!!
            assertEquals(three, state.find(kept)?.parentId)
        }

    @Test
    fun aPrivateOneShowsInPrivateBrowsingAloneAndEndsWithIt() =
        runTest {
            start()
            val (one, _) = open("one")
            val regular = park()
            val (secret, _) = open("secret", isPrivate = true)
            assertNull(parked)
            val session = park("https://hidden.example/")
            assertTrue(session.isPrivate)
            assertSame(session, parked?.session)

            controller.selectTab(one)
            assertSame(regular, parked?.session)
            controller.selectTab(secret)
            assertSame(session, parked?.session)

            controller.closeAllPrivateTabs()
            assertTrue("at once, on its way or not", session.isClosed)
            assertSame(regular, parked?.session)
            assertFalse(regular.isClosed)
        }

    @Test
    fun aPrivateOneClosesWithTheLastPrivateTab() =
        runTest {
            start()
            open("one")
            val (first, _) = open("first", isPrivate = true)
            val (second, _) = open("second", isPrivate = true)
            val session = park()
            controller.closeTab(second)
            assertFalse(session.isClosed)
            controller.closeTab(first)
            assertTrue(session.isClosed)
            assertNull(parked)
        }

    @Test
    fun anotherPreviewLeavesItUntilThatIsParkedToo() =
        runTest {
            start()
            open("one")
            val first = park()
            controller.peekAt("https://other.example/")
            val second = engine.session
            assertSame(first, parked?.session)
            controller.dismissPeek()
            settle()
            assertFalse(first.isClosed)

            controller.peekAt("https://third.example/")
            val third = engine.session
            controller.parkPeek()
            assertTrue(second.isClosed)
            assertTrue(first.isClosed)
            assertSame(third, parked?.session)
        }

    @Test
    fun itDoesNotComeBackOverAnOpenPreview() =
        runTest {
            start()
            open("one")
            val first = park()
            controller.peekAt("https://other.example/")
            val second = engine.session
            controller.unparkPeek()
            assertSame(second, controller.peek.value?.session)
            assertSame(first, parked?.session)
        }

    @Test
    fun closedItIsGone() =
        runTest {
            start()
            open("one")
            val session = park()
            val peek = parked!!
            settle()
            controller.dismissParkedPeek()
            assertNull(parked)
            assertEquals(PeekEnd.Dismissed, peek.end)
            assertTrue(session.isClosed)

            val next = park()
            controller.dismissParkedPeek()
            assertFalse("its page is still in sight", next.isClosed)
            settle()
            assertTrue(next.isClosed)
        }

    @Test
    fun nothingItsPageDoesTakesTheScreen() =
        runTest {
            start()
            open("one")
            val tabs = state
            val session = park()
            assertFalse(session.opensWindows)
            // On their way as it was parked.
            val window = FakeEngineSession()
            session.openInNewTab("https://popup.example/", window = window)
            session.openInNewTab("https://advert.example/")
            session.requestDownload(download())
            runCurrent()
            assertTrue(window.isClosed)
            assertEquals(tabs, state)
            assertEquals(listOf(LINK), session.loadedUrls)
            assertTrue(downloads.isEmpty())
            assertSame(session, parked?.session)
        }

    @Test
    fun aLinkThatTurnsOutToBeAFileDownloadsAndLeavesNothingParked() =
        runTest {
            start()
            open("one")
            controller.peekAt(LINK)
            val session = engine.session
            controller.parkPeek()
            session.requestDownload(download())
            runCurrent()
            assertEquals(1, downloads.size)
            assertNull(parked)
            assertTrue(session.isClosed)
        }

    @Test
    fun aCallGoesOnUntilItIsOver() =
        runTest {
            start()
            open("one")
            val session = park()
            session.update { it.copy(isCapturing = true) }
            settle()
            assertFalse(session.isShelved)
            session.update { it.copy(isCapturing = false) }
            runCurrent()
            assertTrue(session.isShelved)
        }

    @Test
    fun shortOfMemoryItComesBackFromItsState() =
        runTest {
            start()
            val (one, _) = open("one")
            val session = park()
            parked!!.picture = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            settle()
            controller.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
            runCurrent()
            assertFalse("a trip to another app", session.isClosed)

            controller.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
            runCurrent()
            assertTrue(session.isClosed)
            assertNull(parked!!.picture)
            assertEquals(
                "Peeked",
                parked!!
                    .session.state.value.title,
            )

            controller.unparkPeek()
            val back = controller.peek.value!!
            assertNotSame(session, back.session)
            assertEquals(1, engine.session.snapshotRestores)
            assertEquals(LINK, engine.session.state.value.url)
            assertEquals(one, back.sourceTabId)
            assertTrue(engine.session.keepsTabLinks)
            engine.session.openInNewTab("https://next.example/")
            assertEquals("it is heard again", "https://next.example/", engine.session.loadedUrls.last())
        }

    @Test
    fun aPageIsNeverTakenFromUnderTheUser() =
        runTest {
            start()
            open("one")
            val session = park()
            controller.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
            runCurrent()
            assertFalse("still on its way", session.isClosed)
            settle()

            session.snapshotGate = CompletableDeferred()
            controller.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
            runCurrent()
            controller.unparkPeek()
            session.snapshotGate!!.complete(Unit)
            runCurrent()
            assertFalse("brought back meanwhile", session.isClosed)
            assertSame(session, controller.peek.value?.session)
        }

    private fun download() = DownloadRequest("https://link.example/file.zip", "file.zip", "application/zip")

    private companion object {
        const val LINK = "https://link.example/"
    }
}
