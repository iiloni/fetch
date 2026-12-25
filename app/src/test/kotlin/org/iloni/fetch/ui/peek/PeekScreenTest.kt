package org.iloni.fetch.ui.peek

import android.content.ClipboardManager
import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.LinkTap
import org.iloni.fetch.core.engine.PageHold
import org.iloni.fetch.core.engine.PageImage
import org.iloni.fetch.core.engine.PageLink
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.split.SPLIT_DIVIDER_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** The menu of a held link and the preview sheet (spec: Link peek), in both tiers. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w1280dp-h800dp")
class PeekScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository()
    private var window by mutableStateOf(TABLET)

    @After
    fun stopController() {
        scope.cancel()
    }

    private val tabs get() = controller.tabs.value

    private fun show(reducedMotion: Boolean = false) {
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = window,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                    downloads = testDownloadManager(scope),
                )
            }
        }
    }

    private fun openTabs(
        vararg titles: String,
        isPrivate: Boolean = false,
    ): List<String> {
        val ids = mutableListOf<String>()
        compose.runOnIdle {
            titles.forEach { title ->
                controller.openTab("https://${title.lowercase()}.example/", isPrivate = isPrivate)
                engine.session.finishLoading(title = title)
                ids += tabs.activeTabId!!
            }
            tabs.tabs.filter { it.id !in ids }.forEach { controller.closeTab(it.id) }
        }
        compose.waitForIdle()
        return ids
    }

    private fun back() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun exists(tag: String) =
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun hold(url: String = LINK) {
        val hold = PageHold(PageLink(url, "The link"), x = 600f, y = 400f)
        compose.runOnIdle { (controller.session.value as FakeEngineSession).longPress(hold) }
        compose.waitForIdle()
    }

    private fun choose(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun peek(): FakeEngineSession {
        hold()
        choose(LINK_PEEK_TAG)
        return engine.session
    }

    @Test
    fun aHeldLinkOffersWhatCanBeDoneWithIt() {
        show()
        openTabs("One")
        hold()
        compose.onNodeWithTag(LINK_MENU_TAG).assertIsDisplayed()
        compose.onNodeWithTag(LINK_MENU_URL_TAG, useUnmergedTree = true).assertTextEquals("link.example/page")
        for (tag in listOf(LINK_PEEK_TAG, LINK_NEW_TAB_TAG, LINK_SPLIT_TAG, LINK_COPY_TAG, LINK_SHARE_TAG)) {
            compose.onNodeWithTag(tag).assertIsDisplayed()
        }
        back()
        compose.waitForIdle()
        assertFalse(exists(LINK_MENU_TAG))
        assertNull(controller.linkMenu.value)
        assertEquals("One", tabs.activeTab?.title)
    }

    @Test
    fun inTheCompactTierThereIsNoSplitToOpenIn() {
        window = PHONE
        show()
        openTabs("One")
        hold()
        compose.onNodeWithTag(LINK_PEEK_TAG).assertIsDisplayed()
        assertFalse(exists(LINK_SPLIT_TAG))
        choose(LINK_PEEK_TAG)
        compose.onNodeWithTag(PEEK_WINDOW_TAG).assertIsDisplayed()
        assertFalse(exists(PEEK_SPLIT_TAG))
    }

    @Test
    fun aLinkForAnotherAppCanOnlyBeCopiedOrShared() {
        show()
        openTabs("One")
        hold("mailto:someone@example.com")
        assertFalse(exists(LINK_PEEK_TAG) || exists(LINK_NEW_TAB_TAG) || exists(LINK_SPLIT_TAG))
        choose(LINK_COPY_TAG)
        val clipboard = compose.activity.getSystemService(ClipboardManager::class.java)
        assertEquals("mailto:someone@example.com", clipboard.primaryClip?.getItemAt(0)?.text)
    }

    @Test
    fun aLinkCopiedInAPrivateTabIsMarkedSensitive() {
        show()
        openTabs("Secret", isPrivate = true)
        hold()
        choose(LINK_COPY_TAG)
        val clip = compose.activity.getSystemService(ClipboardManager::class.java).primaryClip!!
        assertTrue(clip.description.extras.getBoolean("android.content.extra.IS_SENSITIVE"))
    }

    private fun holdImage(
        url: String = IMAGE,
        link: String? = null,
    ) {
        compose.runOnIdle {
            val hold = PageHold(link?.let { PageLink(it, "The link") }, PageImage(url, "A cat"), x = 200f, y = 600f)
            (controller.session.value as FakeEngineSession).longPress(hold)
        }
        compose.waitForIdle()
    }

    private val linkRows = listOf(LINK_PEEK_TAG, LINK_NEW_TAB_TAG, LINK_COPY_TAG, LINK_SHARE_TAG)
    private val imageRows =
        listOf(IMAGE_NEW_TAB_TAG, IMAGE_COPY_TAG, IMAGE_COPY_ADDRESS_TAG, IMAGE_SAVE_TAG, IMAGE_SHARE_TAG)

    @Test
    fun aHeldImageOffersItsOwnActions() {
        show()
        openTabs("One")
        holdImage()
        compose.onNodeWithTag(LINK_MENU_URL_TAG, useUnmergedTree = true).assertTextEquals("img.example/cat.png")
        for (tag in imageRows) compose.onNodeWithTag(tag).assertIsDisplayed()
        assertFalse(linkRows.any(::exists) || exists(HOLD_LINK_TAG))
        choose(IMAGE_COPY_ADDRESS_TAG)
        val clipboard = compose.activity.getSystemService(ClipboardManager::class.java)
        assertEquals(IMAGE, clipboard.primaryClip?.getItemAt(0)?.text)
        assertFalse(exists(LINK_MENU_TAG))

        holdImage()
        choose(IMAGE_NEW_TAB_TAG)
        assertEquals(listOf("https://one.example/", IMAGE), tabs.normalTabs.map { it.url })
    }

    @Test
    fun anImageInsideItsPageHasNoAddressToOpenOrCopy() {
        show()
        openTabs("One")
        holdImage("data:image/png;base64,AAAA")
        assertFalse(exists(IMAGE_NEW_TAB_TAG) || exists(IMAGE_COPY_ADDRESS_TAG))
        for (tag in listOf(IMAGE_COPY_TAG, IMAGE_SAVE_TAG, IMAGE_SHARE_TAG)) {
            compose.onNodeWithTag(tag).assertIsDisplayed()
        }
        compose.onNodeWithTag(LINK_MENU_URL_TAG, useUnmergedTree = true).assertTextEquals("Part of this page")
    }

    @Test
    fun aLinkedImageSwitchesBetweenTheTwoInPlace() {
        window = PHONE
        show()
        openTabs("One")
        holdImage(link = LINK)
        assertTrue(linkRows.all(::exists))
        assertFalse(imageRows.any(::exists))
        compose.onNodeWithTag(LINK_MENU_URL_TAG, useUnmergedTree = true).assertTextEquals("link.example/page")
        val top =
            compose
                .onNodeWithTag(HOLD_IMAGE_TAG)
                .fetchSemanticsNode()
                .boundsInRoot.top

        choose(HOLD_IMAGE_TAG)
        assertTrue(imageRows.all(::exists))
        assertFalse(linkRows.any(::exists))
        compose.onNodeWithTag(LINK_MENU_URL_TAG, useUnmergedTree = true).assertTextEquals("img.example/cat.png")
        assertEquals(
            top,
            compose
                .onNodeWithTag(HOLD_IMAGE_TAG)
                .fetchSemanticsNode()
                .boundsInRoot.top,
        )

        back()
        compose.waitForIdle()
        holdImage(link = LINK)
        assertTrue("each hold starts with the link", linkRows.all(::exists))
    }

    @Test
    fun savingAnImageAsksTheTabItIsIn() {
        show()
        openTabs("Secret", isPrivate = true)
        holdImage()
        choose(IMAGE_SAVE_TAG)
        val session = controller.session.value as FakeEngineSession
        assertTrue(session.isPrivate)
        assertEquals(listOf(IMAGE), session.loadedImages.map { it.url })
    }

    @Test
    fun thePeekShowsWhereItIsAndHowFarItsLoadIs() {
        show()
        val (one) = openTabs("One")
        val session = peek()
        compose.onNodeWithTag(PEEK_WINDOW_TAG).assertIsDisplayed()
        compose.onNodeWithTag(PEEK_HOST_TAG, useUnmergedTree = true).assertTextEquals("link.example")
        assertTrue(exists(PEEK_PROGRESS_TAG))
        compose.runOnIdle { session.finishLoading(title = "A page") }
        compose.waitForIdle()
        assertFalse(exists(PEEK_PROGRESS_TAG))
        assertEquals("still on the page it is over", one, tabs.activeTabId)
        assertEquals(1, tabs.normalTabs.size)
    }

    @Test
    fun thePeekIsAtItsPageUntilAnotherIsThere() {
        show()
        openTabs("One")
        val session = peek()
        compose.runOnIdle {
            session.finishLoading(title = "A page")
            session.startLoad()
        }
        compose.onNodeWithTag(PEEK_HOST_TAG, useUnmergedTree = true).assertTextEquals("link.example")
        assertTrue(exists(PEEK_PROGRESS_TAG))

        compose.runOnIdle { session.sendTo("https://next.example/") }
        compose.onNodeWithTag(PEEK_HOST_TAG, useUnmergedTree = true).assertTextEquals("next.example")
    }

    @Test
    fun closeBackATapOutsideAndADragAnyWayAllDismissIt() {
        show()
        openTabs("One")
        val ways =
            listOf<() -> Unit>(
                { choose(PEEK_CLOSE_TAG) },
                { back() },
                { compose.onNodeWithTag(PEEK_SCRIM_TAG).performTouchInput { click(Offset(10f, 10f)) } },
                { dragSite(Offset(0f, 60f), millis = 40) },
                { dragSite(Offset(0f, -300f)) },
                { dragSite(Offset(300f, 0f)) },
            )
        for (dismiss in ways) {
            val session = peek()
            dismiss()
            compose.waitForIdle()
            assertNull(controller.peek.value)
            assertFalse(exists(PEEK_WINDOW_TAG))
            shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
            assertTrue(session.isClosed)
            assertEquals(1, tabs.normalTabs.size)
        }
    }

    private fun dragSite(
        by: Offset,
        millis: Long = 200,
    ) = compose.onNodeWithTag(PEEK_HOST_TAG, useUnmergedTree = true).performTouchInput {
        swipe(center, center + by, durationMillis = millis)
    }

    @Test
    fun theBarMakesWayForThePreviewsControls() {
        show()
        openTabs("One")
        val bar = compose.onNodeWithTag(ADDRESS_TAG).fetchSemanticsNode().boundsInRoot
        peek()
        for (tag in listOf(PEEK_CLOSE_TAG, PEEK_PROMOTE_TAG, PEEK_SPLIT_TAG)) {
            val control =
                compose
                    .onNodeWithTag(tag)
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                    .boundsInRoot
            assertTrue("$tag is a touch target", control.width >= 48f && control.height >= 48f)
        }
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val hidden = compose.onAllNodesWithTag(ADDRESS_TAG).fetchSemanticsNodes()
        assertTrue(hidden.all { it.positionInRoot.y >= root.bottom - 1f })
        choose(PEEK_CLOSE_TAG)
        assertEquals(bar, compose.onNodeWithTag(ADDRESS_TAG).fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun aLinksMenuOpensItAsUsualOnlyWhileATapWouldNot() {
        show()
        openTabs("One")
        hold()
        assertFalse(exists(LINK_OPEN_TAG))
        back()
        compose.runOnIdle { runBlocking { settings.setLinkPreviews(LinkPreviewMode.OtherSites) } }
        compose.waitForIdle()
        hold()
        choose(LINK_OPEN_TAG)
        assertNull(controller.peek.value)
        assertEquals(LINK, (controller.session.value as FakeEngineSession).loadedUrls.last())
    }

    @Test
    fun aTappedLinkOpensThePreviewOutOfItself() {
        show()
        openTabs("One")
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            (controller.session.value as FakeEngineSession)
                .tapLink(LinkTap(LINK, Rect(100f, 300f, 300f, 330f), opensNewTab = false, sendsReferrer = true))
        }
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        val early = compose.onNodeWithTag(PEEK_WINDOW_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue("$early", early.width < 500f && early.left > 50f)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue(
            compose
                .onNodeWithTag(PEEK_WINDOW_TAG)
                .fetchSemanticsNode()
                .boundsInRoot.width > 600f,
        )
        assertEquals("link.example", compose.onNodeWithTag(PEEK_HOST_TAG, useUnmergedTree = true).text())
    }

    private fun SemanticsNodeInteraction.text() =
        fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }

    @Test
    fun aShortPullOnTheHeaderSpringsBack() {
        show()
        openTabs("One")
        peek()
        val at = compose.onNodeWithTag(PEEK_WINDOW_TAG).fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag(PEEK_HOST_TAG, useUnmergedTree = true).performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(0f, 8f), delayMillis = 60) }
            advanceEventTime(300)
            up()
        }
        compose.waitForIdle()
        assertNotNull(controller.peek.value)
        assertEquals(at, compose.onNodeWithTag(PEEK_WINDOW_TAG).fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun oneTapKeepsThePageAsATab() {
        show()
        openTabs("One")
        val session = peek()
        compose.runOnIdle { session.finishLoading(title = "Kept") }
        choose(PEEK_PROMOTE_TAG)
        assertFalse(exists(PEEK_WINDOW_TAG) || exists(PEEK_KEPT_TAG))
        assertEquals("Kept", tabs.activeTab?.title)
        assertSame(session, controller.session.value)
        assertEquals(1, session.loadedUrls.size)
    }

    @Test
    fun itsPictureIsUpBeforeThePageIsATabs() {
        show()
        openTabs("One")
        val session = peek()
        compose.runOnIdle {
            session.thumbnail = Bitmap.createBitmap(4, 8, Bitmap.Config.ARGB_8888)
            session.finishLoading(title = "Kept")
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(PEEK_PROMOTE_TAG).performClick()
        var frames = 0
        while (!exists(PEEK_KEPT_TAG)) {
            assertNotNull(controller.peek.value)
            assertTrue(frames++ < 30)
            compose.mainClock.advanceTimeByFrame()
        }
        // The page leaves the window's surface empty as it goes: not before the picture hides that.
        assertSame(session, controller.peek.value?.session)
        assertTrue(exists(PEEK_WINDOW_TAG))
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertSame(session, controller.session.value)
    }

    @Test
    fun itsPictureNeverStaysOverAnotherTab() {
        show()
        val (one) = openTabs("One")
        val session = peek()
        compose.runOnIdle { session.finishLoading(title = "Kept") }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(PEEK_PROMOTE_TAG).performClick()
        var frames = 0
        while (controller.session.value !== session) {
            assertTrue(frames++ < 30)
            compose.mainClock.advanceTimeByFrame()
        }
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        assertTrue("still growing", exists(PEEK_KEPT_TAG))
        compose.runOnUiThread { controller.selectTab(one) }
        // Far less than it would wait for the page it was kept as.
        compose.mainClock.advanceTimeBy(700)
        assertFalse(exists(PEEK_KEPT_TAG))
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(one, tabs.activeTabId)
    }

    @Test
    fun openInSplitKeepsItBesideThePage() {
        show()
        val (one) = openTabs("One")
        val session = peek()
        compose.runOnIdle { session.finishLoading(title = "Beside") }
        choose(PEEK_SPLIT_TAG)
        assertEquals(one, tabs.split?.leftId)
        assertEquals(one, tabs.activeTabId)
        assertSame(session, controller.pairedSession.value)
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).assertIsDisplayed()
    }

    @Test
    fun theMenusOpenInSplitOpensTheLinkInTheOtherPane() {
        show()
        val (one) = openTabs("One")
        hold()
        choose(LINK_SPLIT_TAG)
        assertEquals(one, tabs.activeTabId)
        assertEquals(LINK, tabs.pairedTab?.url)
    }

    @Test
    fun aPrivateTabsPeekIsPrivate() {
        show()
        openTabs("Secret", isPrivate = true)
        assertTrue(peek().isPrivate)
        choose(PEEK_PROMOTE_TAG)
        assertTrue(tabs.activeTab!!.isPrivate)
        assertEquals(2, tabs.privateTabs.size)
    }

    @Test
    fun foldingKeepsThePeekAndItsPage() {
        show(reducedMotion = true)
        openTabs("One")
        val session = peek()
        window = PHONE
        compose.waitForIdle()
        compose.onNodeWithTag(PEEK_WINDOW_TAG).assertIsDisplayed()
        assertSame(session, controller.peek.value?.session)
        assertEquals(0, session.reloads)
        assertFalse(exists(PEEK_SPLIT_TAG))
    }

    private companion object {
        const val LINK = "https://link.example/page"
        const val IMAGE = "https://img.example/cat.png"
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
    }
}
