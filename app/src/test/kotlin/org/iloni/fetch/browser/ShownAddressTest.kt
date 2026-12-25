package org.iloni.fetch.browser

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.temporaryDirectory
import org.iloni.fetch.testing.testBrowserController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** A tab is its page on screen, whatever else is on its way there. */
@RunWith(AndroidJUnit4::class)
class ShownAddressTest {
    private val engine = FakeBrowserEngine()
    private val thumbnails = temporaryDirectory()
    private lateinit var controller: BrowserController

    private fun TestScope.start() {
        controller =
            testBrowserController(
                engine = engine,
                scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                thumbnails = TabThumbnailStore(thumbnails, io = StandardTestDispatcher(testScheduler)),
            )
        runCurrent()
    }

    private fun TestScope.settle() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    private val active get() = checkNotNull(controller.tabs.value.activeTab)

    private fun openPage(): FakeEngineSession {
        controller.openTab(PAGE)
        return engine.session.also { it.finishLoading(title = "Page") }
    }

    @Test
    fun aTabKeepsItsPageUntilAnotherIsThere() =
        runTest {
            start()
            val session = openPage()
            for (asked in listOf(null, OTHER)) {
                session.startLoad(asked)
                settle()
                assertEquals(PAGE, active.url)
                assertEquals("Page", active.title)
                assertEquals("https://page.example", controller.desktopSite.value.origin)
                session.stop()
            }
            session.sendTo(OTHER)
            assertEquals(OTHER, active.url)
        }

    @Test
    fun thePictureOfAPageThatIsGoneIsNotKeptForAnother() =
        runTest {
            start()
            val session = openPage()
            session.thumbnail = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            session.finishLoading()
            settle()
            val picture = File(thumbnails, "${active.id}.webp")
            assertTrue(picture.exists())

            session.awaitPage(OTHER)
            session.stop()
            settle()
            assertEquals("the address that failed", OTHER, active.url)
            assertFalse(picture.exists())
        }

    @Test
    fun aPictureBeingTakenAsItsPageGoesIsNotKept() =
        runTest {
            start()
            val session = openPage()
            session.thumbnail = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            controller.refreshActiveThumbnail()
            session.awaitPage(OTHER)
            session.stop()
            settle()
            assertFalse(File(thumbnails, "${active.id}.webp").exists())
        }

    @Test
    fun aLinkIsNotOneOfAPageThatNeverCame() =
        runTest {
            start()
            val session = openPage()
            session.awaitPage(PAGE)
            controller.openLinkInNewTab(OTHER, PAGE)
            controller.selectTab(
                controller.tabs.value.normalTabs
                    .single { it.url == OTHER }
                    .id,
            )
            assertTrue(engine.session.isLink)
            assertNull(engine.session.linkedFrom)
        }

    private companion object {
        const val PAGE = "https://page.example/"
        const val OTHER = "https://other.example/"
    }
}
