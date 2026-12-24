package org.iloni.fetch.browser

import android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSavedTabRepository
import org.iloni.fetch.testing.temporaryDirectory
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Bringing back a tab the user closed ([BrowserController.reopenTab]). */
@RunWith(AndroidJUnit4::class)
class ReopenTabTest {
    private val engine = FakeBrowserEngine()
    private val savedTabs = FakeSavedTabRepository()
    private val history = FakeHistoryRepository()
    private val thumbnailDirectory = temporaryDirectory()
    private lateinit var controller: BrowserController

    private fun TestScope.start() {
        controller =
            testBrowserController(
                engine = engine,
                scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                savedTabs = savedTabs,
                history = history,
                thumbnails = TabThumbnailStore(thumbnailDirectory, io = StandardTestDispatcher(testScheduler)),
            )
        runCurrent()
    }

    private fun TestScope.settle() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    /** Opens a tab at [name]'s site, shown and loaded. The first takes the place of the new tab page. */
    private fun open(name: String): Pair<String, FakeEngineSession> {
        val id = controller.openTab("https://$name.example/")
        val session = engine.session
        session.finishLoading(title = name)
        state.normalTabs.firstOrNull { it.isBlank }?.let { controller.closeTab(it.id) }
        return id to session
    }

    private val state get() = controller.tabs.value
    private val order get() = state.normalTabs.map { it.title }

    @Test
    fun aClosedTabComesBackWithItsPageInItsPlaceAndOnScreen() =
        runTest {
            start()
            open("one")
            val (two, session) = open("two")
            open("three")
            controller.selectTab(two)

            controller.closeTab(two)
            assertEquals(listOf("one", "three"), order)
            assertEquals("two", controller.reopenable.value?.title)
            assertFalse("nothing on the page is lost", session.isClosed)
            assertTrue("but it is silent and hidden", session.isShelved)

            assertTrue(controller.reopenTab())
            assertEquals(listOf("one", "two", "three"), order)
            assertEquals(two, state.activeTabId)
            assertSame(session, controller.session.value)
            assertFalse(session.isShelved)
            assertEquals("never loaded again", listOf("https://two.example/"), session.loadedUrls)
            assertNull(controller.reopenable.value)
            assertFalse("only once", controller.reopenTab())
        }

    @Test
    fun aTabClosedInTheBackgroundComesBackThere() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            controller.closeTab(one)
            controller.reopenTab()
            assertEquals(listOf("one", "two"), order)
            assertEquals(two, state.activeTabId)
        }

    @Test
    fun severalComeBackInTurnTheLastClosedFirst() =
        runTest {
            start()
            val ids = listOf("one", "two", "three", "four").map { open(it).first }
            controller.closeTab(ids[1])
            controller.closeTab(ids[2])
            controller.closeTab(ids[0])

            controller.reopenTab()
            assertEquals(listOf("one", "four"), order)
            assertEquals("three", controller.reopenable.value?.title)
            controller.reopenTab()
            assertEquals(listOf("one", "three", "four"), order)
            controller.reopenTab()
            assertEquals(listOf("one", "two", "three", "four"), order)
            assertEquals(ids[3], state.activeTabId)
        }

    @Test
    fun onceForgottenItIsGoneForGood() =
        runTest {
            start()
            val (one, first) = open("one")
            val (two, second) = open("two")
            open("three")
            controller.closeTab(one)
            controller.closeTab(two)
            controller.forgetClosedTabs()
            assertTrue(first.isClosed && second.isClosed)
            assertNull(controller.reopenable.value)
            assertFalse(controller.reopenTab())
            assertEquals(listOf("three"), order)
        }

    @Test
    fun itIsSavedAsClosedAtOnceAndForgottenAsTheAppLeavesTheScreen() =
        runTest {
            start()
            open("one")
            val (two, session) = open("two")
            settle()
            controller.closeTab(two)
            settle()
            assertEquals(listOf("one"), savedTabs.state.value.map { it.title })

            controller.reopenTab()
            settle()
            assertEquals(listOf("one", "two"), savedTabs.state.value.map { it.title })
            assertEquals(
                session.saveState(),
                savedTabs.state.value
                    .last()
                    .sessionStateJson,
            )

            controller.closeTab(two)
            controller.onBackground()
            assertTrue(session.isClosed)
            assertFalse(controller.reopenTab())
        }

    @Test
    fun theLastTabTakesItsPlaceBackFromTheNewTabPage() =
        runTest {
            start()
            val (one, _) = open("one")
            controller.closeTab(one)
            assertTrue(state.normalTabs.single().isBlank)
            controller.reopenTab()
            assertEquals(listOf(one), state.normalTabs.map { it.id })
            assertEquals(one, state.activeTabId)
        }

    @Test
    fun aNewTabPageUsedMeanwhileStays() =
        runTest {
            start()
            val (one, _) = open("one")
            controller.closeTab(one)
            controller.submit("other.example", "https://search.example/?q=%s")
            engine.session.finishLoading(title = "other")
            controller.reopenTab()
            assertEquals(setOf("one", "other"), order.toSet())
            assertEquals(one, state.activeTabId)
        }

    @Test
    fun aNewTabPageNothingWasDoneWithIsNotOffered() =
        runTest {
            start()
            val (one, _) = open("one")
            controller.closeTab(one)
            val blank = controller.openTab()
            controller.closeTab(blank)
            assertEquals("the one before still is", "one", controller.reopenable.value?.title)
        }

    @Test
    fun privateTabsAreNeverOfferedAndNothingOfThemIsKept() =
        runTest {
            start()
            val (one, _) = open("one")
            controller.closeTab(one)
            controller.openTab("https://secret.example/one", isPrivate = true)
            val first = engine.session
            val second = controller.openTab("https://secret.example/two", isPrivate = true)
            controller.closeTab(second)
            assertTrue(engine.session.isClosed)
            controller.closeTab(state.activeTabId!!)
            assertTrue(first.isClosed)
            assertEquals("one", controller.reopenable.value?.title)
        }

    @Test
    fun onlyATabClosedOnPurposeIsOffered() =
        runTest {
            start()
            val (one, _) = open("one")
            controller.openTab("https://child.example/", parentId = one)
            controller.backFromFirstPage()
            assertNull("not one that Back left", controller.reopenable.value)
            val (two, _) = open("two")
            controller.closeTabs(listOf(two))
            assertNull("nor the switcher's, which has its own undo", controller.reopenable.value)
        }

    // Groups, openers and split view

    @Test
    fun itComesBackIntoItsGroup() =
        runTest {
            start()
            val ids = listOf("one", "two", "three").map { open(it).first }
            val group = controller.groupTabs(ids.take(2), "Trip", TabGroupColor.entries.first())!!
            controller.closeTab(ids[1])
            controller.reopenTab()
            assertEquals(listOf("one", "two", "three"), order)
            assertEquals(listOf(group, group, null), state.normalTabs.map { it.groupId })
        }

    @Test
    fun aGroupThatEndedWithItComesBackToo() =
        runTest {
            start()
            val ids = listOf("one", "two", "three").map { open(it).first }
            val group = controller.groupTabs(ids.take(2), "Trip", TabGroupColor.entries.last())!!
            controller.closeTab(ids[0])
            controller.closeTab(ids[1])
            assertTrue(state.normalGroups.isEmpty())
            controller.reopenTab()
            assertEquals("Trip", state.normalGroups.single().name)
            controller.reopenTab()
            assertEquals(listOf(group, group, null), state.normalTabs.map { it.groupId })
            assertEquals(listOf("one", "two", "three"), order)
        }

    @Test
    fun aGroupTheUserDissolvedMeanwhileStaysSo() =
        runTest {
            start()
            val ids = listOf("one", "two", "three").map { open(it).first }
            val group = controller.groupTabs(ids.take(2), "Trip", TabGroupColor.entries.first())!!
            controller.closeTab(ids[1])
            controller.ungroup(group)
            controller.reopenTab()
            assertEquals(listOf("one", "two", "three"), order)
            assertTrue(state.normalGroups.isEmpty())
            assertTrue(state.normalTabs.all { it.groupId == null })
        }

    @Test
    fun itNeverPartsAGroupFormedAroundItsPlace() =
        runTest {
            start()
            val ids = listOf("one", "two", "three").map { open(it).first }
            controller.closeTab(ids[1])
            controller.groupTabs(listOf(ids[0], ids[2]), "New", TabGroupColor.entries.first())
            controller.reopenTab()
            assertEquals(listOf("one", "three", "two"), order)
        }

    @Test
    fun theTabsItOpenedReturnToItAgain() =
        runTest {
            start()
            val (one, _) = open("one")
            val child = controller.openTab("https://child.example/", parentId = one)
            controller.closeTab(one)
            assertNull(state.find(child)?.parentId)
            controller.reopenTab()
            assertEquals(one, state.find(child)?.parentId)
        }

    @Test
    fun itsSplitViewComesBackWhileThereIsRoomForOne() =
        runTest {
            start()
            controller.onTierChanged(LayoutTier.Expanded)
            val (one, _) = open("one")
            val (two, _) = open("two")
            controller.openInSplit(one, SplitSide.Left)
            val pair = state.split
            assertNotNull(pair)

            controller.closeTab(one)
            assertNull(state.split)
            controller.reopenTab()
            assertEquals(pair, state.split)
            assertEquals(one, state.activeTabId)

            controller.closeTab(one)
            controller.onTierChanged(LayoutTier.Compact)
            controller.reopenTab()
            assertNull(state.split)
            assertEquals(setOf(one, two), state.normalTabs.map { it.id }.toSet())
        }

    // The page meanwhile

    @Test
    fun oneWithMediaClosesAtOnceAndComesBackFromItsState() =
        runTest {
            start()
            open("one")
            val (two, session) = open("two")
            session.loadUrl("https://two.example/video")
            session.finishLoading(title = "Video")
            session.updateMedia { it.activated().playing() }
            controller.closeTab(two)
            runCurrent()
            assertTrue(session.isClosed)
            assertEquals("still offered", "Video", controller.reopenable.value?.title)

            controller.reopenTab()
            val back = engine.session
            assertSame(back, controller.session.value)
            assertEquals("https://two.example/video", back.state.value.url)
            assertTrue(back.state.value.canGoBack)
            assertTrue("restored, not loaded anew", back.loadedUrls.isEmpty())
        }

    @Test
    fun aPageThatStartsToRecordOnceClosedIsClosedToo() =
        runTest {
            start()
            open("one")
            val (two, session) = open("two")
            controller.closeTab(two)
            assertFalse(session.isClosed)
            session.update { it.copy(isCapturing = true) }
            runCurrent()
            assertTrue(session.isClosed)
            assertTrue(controller.reopenTab())
        }

    @Test
    fun whenMemoryIsShortOnlyItsStateIsKept() =
        runTest {
            start()
            open("one")
            val (two, session) = open("two")
            controller.closeTab(two)
            controller.onTrimMemory(TRIM_MEMORY_BACKGROUND)
            runCurrent()
            assertTrue(session.isClosed)
            controller.reopenTab()
            assertEquals(
                "https://two.example/",
                engine.session.state.value.url,
            )
            assertEquals(two, state.activeTabId)
        }

    @Test
    fun aTabWhosePageWasNeverOpenedComesBackAsItWas() =
        runTest {
            start()
            open("one")
            val background = controller.openTab("https://later.example/", select = false)
            val sessions = engine.sessions.size
            controller.closeTab(background)
            controller.reopenTab()
            assertEquals("still without a session", sessions, engine.sessions.size)
            controller.selectTab(background)
            assertEquals(listOf("https://later.example/"), engine.session.loadedUrls)
        }

    @Test
    fun aPageThatWentOnMeanwhileIsCaughtUpWith() =
        runTest {
            start()
            open("one")
            val (two, session) = open("two")
            settle()
            val visits = history.state.value.size
            controller.closeTab(two)
            session.sendTo("https://two.example/next")
            session.finishLoading(title = "Next")
            session.emit(EngineEvent.PageVisited("https://two.example/next"))
            session.emit(EngineEvent.OpenInNewTab("https://popup.example/"))
            settle()
            assertEquals("a closed tab opens nothing", listOf("one"), order)
            assertEquals("and visits nothing", visits, history.state.value.size)

            controller.reopenTab()
            settle()
            assertEquals("Next", state.find(two)?.title)
            assertEquals("https://two.example/next", state.find(two)?.url)
            assertEquals(visits + 1, history.state.value.size)
        }

    @Test
    fun itsPictureIsTakenAsItClosesAndGoesOnceForgotten() =
        runTest {
            start()
            open("one")
            val (two, session) = open("two")
            settle()
            session.thumbnail = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            controller.closeTab(two)
            settle()
            val file = File(thumbnailDirectory, "$two.webp")
            assertTrue(file.exists())
            controller.forgetClosedTabs()
            settle()
            assertFalse(file.exists())
        }
}
