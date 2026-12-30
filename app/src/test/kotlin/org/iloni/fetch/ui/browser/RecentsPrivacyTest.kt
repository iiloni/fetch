package org.iloni.fetch.ui.browser

import android.app.Activity
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.downloads.ArrivingBody
import org.iloni.fetch.downloads.FakeDownloadStorage
import org.iloni.fetch.downloads.FakeSystemDownloadManager
import org.iloni.fetch.downloads.FetchDownloadManager
import org.iloni.fetch.downloads.InMemoryDownloadRepository
import org.iloni.fetch.downloads.TestFileTypes
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.CoverDrawable
import org.iloni.fetch.ui.RecentsCover
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.tabs.TAB_SEGMENT_PRIVATE_TAG
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** What Android is told of the picture in its app switcher (spec: Private tabs). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp", shadows = [RecentsShadow::class])
class RecentsPrivacyTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val downloads =
        FetchDownloadManager(
            FakeDownloadStorage(),
            FakeSystemDownloadManager(),
            InMemoryDownloadRepository(),
            scope,
            types = TestFileTypes,
            onError = { _, _ -> },
        )
    private val body = ArrivingBody()

    @Before
    fun forget() {
        RecentsShadow.isPictured = true
    }

    @After
    fun stop() {
        body.breakOff()
        scope.cancel()
    }

    private lateinit var cover: RecentsCover

    private fun show() {
        compose.runOnUiThread { cover = RecentsCover(compose.activity) }
        compose.setContent {
            FetchTheme {
                Box {
                    BrowserScreen(
                        controller = controller,
                        settings = FakeSettingsRepository(),
                        window = WindowGeometry(widthDp = 411f, heightDp = 914f),
                        shortcuts = FakeShortcutRepository(),
                        library = fakeLibrary(),
                        downloads = downloads,
                        recentsCover = cover,
                    )
                }
            }
        }
        open(isPrivate = false)
        // A download's ring turns for as long as it runs.
        compose.mainClock.autoAdvance = false
        settle()
    }

    private fun open(isPrivate: Boolean): String {
        var id = ""
        compose.runOnUiThread {
            id = controller.openTab("https://example.com/", isPrivate = isPrivate)
            engine.session.finishLoading(title = "Example")
        }
        return id
    }

    private fun settle() = compose.mainClock.advanceTimeBy(PRIVATE_LEAVES_MS * 2)

    private fun askToSave(isPrivate: Boolean): DownloadRequest {
        val request =
            DownloadRequest("https://example.com/a.pdf", "a.pdf", "application/pdf", isPrivate = isPrivate, body = body)
        compose.runOnUiThread { downloads.request(request) }
        settle()
        return checkNotNull(downloads.pending.value)
    }

    @Test
    fun anyOneOfThemIsEnough() {
        assertFalse(showsPrivateBrowsing(false, false, false, false))
        assertTrue(showsPrivateBrowsing(true, false, false, false))
        assertTrue(showsPrivateBrowsing(false, true, false, false))
        assertTrue(showsPrivateBrowsing(false, false, true, false))
        assertTrue(showsPrivateBrowsing(false, false, false, true))
    }

    @Test
    fun aPrivateTabIsLeftOutFromItsFirstFramesUntilWellAfterItHasGone() {
        show()
        val regular = checkNotNull(controller.tabs.value.activeTabId)
        assertTrue(RecentsShadow.isPictured)

        val private = open(isPrivate = true)
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        assertFalse(RecentsShadow.isPictured)

        compose.runOnUiThread { controller.selectTab(regular) }
        compose.mainClock.advanceTimeBy(PRIVATE_LEAVES_MS / 2)
        assertFalse(RecentsShadow.isPictured)
        settle()
        assertTrue(RecentsShadow.isPictured)

        // There and back at once: the wait for the regular tab's picture is called off.
        compose.runOnUiThread { controller.selectTab(private) }
        settle()
        compose.runOnUiThread { controller.selectTab(regular) }
        compose.mainClock.advanceTimeBy(PRIVATE_LEAVES_MS / 2)
        compose.runOnUiThread { controller.selectTab(private) }
        settle()
        assertFalse(RecentsShadow.isPictured)
    }

    @Test
    fun theSwitcherIsLeftOutWhileItListsThePrivateTabs() {
        show()
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        settle()
        assertTrue(RecentsShadow.isPictured)

        compose.onNodeWithTag(TAB_SEGMENT_PRIVATE_TAG).performClick()
        settle()
        assertFalse(controller.tabs.value.isPrivate)
        assertFalse(RecentsShadow.isPictured)

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
        assertTrue(RecentsShadow.isPictured)
    }

    @Test
    fun aPrivateFilesNameOverARegularTabIsLeftOut() {
        show()
        val request = askToSave(isPrivate = true)
        assertFalse(RecentsShadow.isPictured)

        compose.runOnUiThread { downloads.confirm(request) }
        settle()
        assertTrue(RecentsShadow.isPictured)

        compose.runOnUiThread { downloads.requestList() }
        // The file is listed once another thread has a place for it.
        val end = System.currentTimeMillis() + 10_000
        while (RecentsShadow.isPictured) {
            check(System.currentTimeMillis() < end) { "Still pictured with a private file listed" }
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(50)
            Thread.sleep(5)
        }
    }

    /** Waits as long as it takes to tell the app switcher from what pauses Fetch. */
    private fun leaveTop() {
        compose.runOnUiThread { cover.onTopResumedChanged(false) }
        ShadowLooper.idleMainLooper(RecentsCover.PAUSE_FOLLOWS_MS, TimeUnit.MILLISECONDS)
    }

    @Test
    fun theLiveWindowIsCoveredInTheAppSwitcherOnlyInPrivateBrowsing() {
        show()
        leaveTop()
        assertFalse(cover.isCovering)
        compose.runOnUiThread { cover.onTopResumedChanged(true) }

        open(isPrivate = true)
        settle()
        leaveTop()
        assertTrue(cover.isCovering)
        compose.runOnUiThread { cover.onTopResumedChanged(true) }
        assertFalse(cover.isCovering)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theCoverSaysWhatItIsAndFillsAWindowThatHasGrown() {
        lateinit var label: TextLayoutResult
        compose.setContent { label = rememberTextMeasurer().measure("Private tab", TextStyle(color = Color.Black)) }
        compose.waitForIdle()
        val view = View(compose.activity)
        val drawable = CoverDrawable(view, android.graphics.Color.WHITE, label)
        drawable.setBounds(0, 0, 10, 10)
        view.layout(0, 0, 600, 400)
        val drawn = createBitmap(600, 400).also { drawable.draw(Canvas(it)) }

        val text =
            (0 until 600).flatMap { x -> (0 until 400).map { y -> x to y } }.filter { (x, y) ->
                drawn[x, y] != android.graphics.Color.WHITE
            }
        assertTrue(text.isNotEmpty())
        assertTrue(text.all { (x, y) -> x in 150..450 && y in 150..250 })
    }

    /** A share sheet or a permission's dialog: the page stays in sight behind it. */
    @Test
    fun whatPausesFetchDoesNotCoverIt() {
        show()
        open(isPrivate = true)
        settle()
        compose.runOnUiThread { cover.onTopResumedChanged(false) }
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        ShadowLooper.idleMainLooper(RecentsCover.PAUSE_FOLLOWS_MS, TimeUnit.MILLISECONDS)
        assertFalse(cover.isCovering)
    }

    /** A swipe that is called off at once. */
    @Test
    fun backOnTopInTimeItIsNeverCovered() {
        show()
        open(isPrivate = true)
        settle()
        compose.runOnUiThread {
            cover.onTopResumedChanged(false)
            cover.onTopResumedChanged(true)
        }
        ShadowLooper.idleMainLooper(RecentsCover.PAUSE_FOLLOWS_MS, TimeUnit.MILLISECONDS)
        assertFalse(cover.isCovering)
    }

    @Test
    fun aRegularFilesNameIsNoReason() {
        show()
        val request = askToSave(isPrivate = false)
        assertTrue(RecentsShadow.isPictured)
        compose.runOnUiThread {
            downloads.confirm(request)
            downloads.requestList()
        }
        settle()
        assertTrue(RecentsShadow.isPictured)
    }
}

/** Robolectric keeps no word of it. */
@Implements(Activity::class)
class RecentsShadow : ShadowActivity() {
    @Implementation(minSdk = 33)
    protected fun setRecentsScreenshotEnabled(enabled: Boolean) {
        isPictured = enabled
    }

    companion object {
        var isPictured = true
    }
}
