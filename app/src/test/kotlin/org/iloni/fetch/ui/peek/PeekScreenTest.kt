package org.iloni.fetch.ui.peek

import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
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
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.data.settings.CompactBarStyle
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.iloni.fetch.core.data.settings.PreviewExpansion
import org.iloni.fetch.core.data.settings.UrlPillSide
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
import org.iloni.fetch.ui.HOLD_TOOLTIP_TAG
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.browser.FLOATING_PAGE_TAG
import org.iloni.fetch.ui.floating.FLOATING_ROW_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.split.SPLIT_DIVIDER_TAG
import org.iloni.fetch.ui.window.PARK_HANDLE_TAG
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
    fun aWindowTooSmallForTwoHasNoSplitToOpenIn() {
        window = SMALL
        show()
        openTabs("One")
        hold()
        compose.onNodeWithTag(LINK_PEEK_TAG).assertIsDisplayed()
        assertFalse(exists(LINK_SPLIT_TAG))
        choose(LINK_PEEK_TAG)
        compose.onNodeWithTag(PEEK_WINDOW_TAG).assertIsDisplayed()
        assertFalse(exists(PEEK_SPLIT_TAG))
        assertEquals("a tab can still float", "Open in floating window" to null, floatLabels())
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
    fun closeBackATapOutsideAndADragToASideAllDismissIt() {
        show()
        openTabs("One")
        val ways =
            listOf<() -> Unit>(
                { choose(PEEK_CLOSE_TAG) },
                { back() },
                { compose.onNodeWithTag(PEEK_SCRIM_TAG).performTouchInput { click(Offset(10f, 10f)) } },
                { dragSite(Offset(60f, 0f), millis = 40) },
                { dragSite(Offset(-300f, 40f)) },
                { dragSite(Offset(300f, 0f)) },
            )
        for (dismiss in ways) {
            val session = peek()
            dismiss()
            compose.waitForIdle()
            assertNull(controller.peek.value)
            assertNull(controller.parkedPeek.value)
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
        for (tag in listOf(PEEK_CLOSE_TAG, PEEK_PARK_TAG, PEEK_PROMOTE_TAG, PEEK_SPLIT_TAG, PEEK_FLOAT_TAG)) {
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

    private fun chooses(expansion: PreviewExpansion) = runBlocking { settings.setPreviewExpansion(expansion) }

    private fun promoteLabels(): Pair<String?, String?> {
        val config = compose.onNodeWithTag(PEEK_PROMOTE_TAG).fetchSemanticsNode().config
        val label = config.getOrNull(SemanticsProperties.ContentDescription)?.single()
        return label to config.getOrNull(SemanticsActions.OnLongClick)?.label
    }

    private fun holdPromote() {
        compose.onNodeWithTag(PEEK_PROMOTE_TAG).performTouchInput { longClick() }
        compose.waitForIdle()
    }

    @Test
    fun expandingReplacesThePageOnceTheUserSaysSo() {
        chooses(PreviewExpansion.CurrentTab)
        show()
        val (one) = openTabs("One")
        val before = controller.session.value
        val session = peek()
        compose.runOnIdle { session.finishLoading(title = "Instead") }
        assertEquals("Replace current tab" to "Open in new tab", promoteLabels())
        choose(PEEK_PROMOTE_TAG)
        assertFalse(exists(PEEK_WINDOW_TAG) || exists(PEEK_KEPT_TAG) || exists(PEEK_BAR_TAG))
        assertEquals(listOf(one), tabs.tabs.map { it.id })
        assertEquals("Instead", tabs.activeTab?.title)
        assertSame(session, controller.session.value)
        assertEquals(1, session.loadedUrls.size)

        back()
        compose.waitForIdle()
        assertSame(before, controller.session.value)
        assertEquals("One", tabs.activeTab?.title)
        assertEquals(0, (before as FakeEngineSession).reloads)
    }

    @Test
    fun holdingExpandDoesTheOtherOfTheTwo() {
        show()
        val (one) = openTabs("One")
        val instead = peek()
        assertEquals("Open in new tab" to "Replace current tab", promoteLabels())
        holdPromote()
        assertEquals("no tab more", listOf(one), tabs.tabs.map { it.id })
        assertSame(instead, controller.session.value)

        chooses(PreviewExpansion.CurrentTab)
        compose.waitForIdle()
        val another = peek()
        holdPromote()
        assertEquals(2, tabs.tabs.size)
        assertSame(another, controller.session.value)
    }

    @Test
    fun holdingExpandSaysWhatItDid() {
        show()
        openTabs("One")
        val session = peek()
        compose.runOnIdle { session.finishLoading(title = "Kept") }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(PEEK_PROMOTE_TAG).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithTag(HOLD_TOOLTIP_TAG).assertTextEquals("Replaced current tab")
        // The button is on its way out by now.
        compose.onRoot().performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertFalse(exists(HOLD_TOOLTIP_TAG))
        assertEquals(1, tabs.tabs.size)
    }

    private fun bounds(tag: String) =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /** Expands the preview frame by frame, with [onFrame] told of each until the bar is itself again. */
    private fun expand(onFrame: () -> Unit) {
        val session = engine.session
        compose.runOnIdle { session.finishLoading(title = "Kept") }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(PEEK_PROMOTE_TAG).performClick()
        var frames = 0
        while (controller.session.value !== session) {
            assertTrue(frames++ < 30)
            compose.mainClock.advanceTimeByFrame()
        }
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
        while (exists(PEEK_BAR_TAG)) {
            assertTrue(frames++ < 200)
            onFrame()
            compose.mainClock.advanceTimeByFrame()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    @Test
    fun itsAddressTurnsIntoTheBarInWhateverFormThatHas() {
        val forms =
            listOf(
                Triple(PHONE, CompactBarStyle.OneRow, UrlPillSide.Right),
                Triple(PHONE, CompactBarStyle.TwoRows, UrlPillSide.Right),
                Triple(TABLET, ExpandedBarStyle.OneRow, UrlPillSide.Right),
                Triple(TABLET, ExpandedBarStyle.OneRow, UrlPillSide.Left),
                Triple(TABLET, ExpandedBarStyle.TwoRows, UrlPillSide.Right),
            )
        show()
        openTabs("One")
        for ((shape, style, side) in forms) {
            window = shape
            runBlocking {
                if (style is CompactBarStyle) settings.setCompactBarStyle(style)
                if (style is ExpandedBarStyle) settings.setExpandedBarStyle(style)
                settings.setUrlPillSide(side)
            }
            compose.waitForIdle()
            peek()
            val from = compose.onNodeWithTag(PEEK_HOST_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val way = mutableListOf<Rect>()
            val bar = mutableListOf<Rect>()
            expand {
                way += bounds(PEEK_BAR_TAG)
                bar += bounds(BAR_TAG)
            }
            val form = "$style $side"
            val rest = bounds(BAR_TAG)
            assertTrue("$form starts at the site: ${way.first()}", way.first().overlaps(from))
            assertTrue("$form has a way: ${way.size}", way.distinct().size > 5)
            assertEquals("$form is in its place from the start", listOf(rest), bar.distinct())
            for (edge in listOf<(Rect) -> Float>({ it.left }, { it.top }, { it.right }, { it.bottom })) {
                assertEquals("$form ends as the bar", edge(rest), edge(way.last()), 2f)
            }
        }
    }

    @Test
    fun aNewTabJoinsTheOthersOnceTheBarIsThere() {
        window = PHONE
        show()
        openTabs("One")
        peek()

        fun count() =
            compose
                .onNodeWithTag(TAB_COUNT_TAG)
                .fetchSemanticsNode()
                .config[SemanticsProperties.ContentDescription]
                .single()
        val seen = mutableListOf<String>()
        expand { if (compose.onAllNodesWithTag(PEEK_KEPT_TAG).fetchSemanticsNodes().isNotEmpty()) seen += count() }
        assertEquals("1 open tab", seen.first())
        assertEquals("2 open tabs", count())
        assertEquals(2, tabs.tabs.size)
    }

    /** Has the preview's page open a window, frame by frame until the bar is itself again. */
    private fun openWindow(onFrame: (frame: Int) -> Unit = {}): FakeEngineSession {
        val session = engine.session
        val window = FakeEngineSession(isPrivate = session.isPrivate)
        compose.runOnIdle { session.finishLoading(title = "Kept") }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { session.openInNewTab("https://accounts.example/", window = window) }
        var frames = 0
        var hasGrown = false
        while (!hasGrown || exists(PEEK_KEPT_TAG)) {
            compose.mainClock.advanceTimeByFrame()
            val isGrowing = exists(PEEK_KEPT_TAG)
            // The last one is without it: it is over.
            if (isGrowing || !hasGrown) onFrame(frames)
            hasGrown = hasGrown || isGrowing
            frames++
            assertTrue("it ends", frames < 300)
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertFalse(exists(PEEK_WINDOW_TAG) || exists(PEEK_KEPT_TAG) || exists(PEEK_BAR_TAG))
        return window
    }

    @Test
    fun aPageThatOpensAWindowGrowsIntoItsTabFirst() {
        window = PHONE
        show()
        val (one) = openTabs("One")
        peek()

        fun count() =
            compose
                .onNodeWithTag(TAB_COUNT_TAG)
                .fetchSemanticsNode()
                .config[SemanticsProperties.ContentDescription]
                .single()
        val bottom =
            compose
                .onRoot()
                .fetchSemanticsNode()
                .boundsInRoot.bottom

        fun isBarAway() =
            compose.onAllNodesWithTag(ADDRESS_TAG).fetchSemanticsNodes().all { it.positionInRoot.y >= bottom - 1f }
        assertTrue(isBarAway())
        val seen = mutableListOf<String>()
        val way = mutableListOf<Rect>()
        val opened =
            openWindow {
                assertTrue("it never leaves the page bare", exists(PEEK_WINDOW_TAG) || exists(PEEK_KEPT_TAG))
                if (!exists(PEEK_KEPT_TAG)) assertTrue("no bar before that", isBarAway())
                if (!isBarAway()) seen += count()
                if (exists(PEEK_BAR_TAG)) way += bounds(PEEK_BAR_TAG)
            }
        assertTrue("${way.distinct().size}", way.distinct().size > 5)
        assertEquals("1 open tab", seen.first())
        assertEquals("3 open tabs", count())
        assertSame(opened, controller.session.value)
        assertEquals(one, tabs.find(tabs.activeTab!!.parentId!!)?.parentId)
    }

    @Test
    fun aWindowGoneBeforeThePageHasGrownLeavesThePage() {
        window = PHONE
        show()
        openTabs("One")
        val session = peek()
        val back = mutableListOf<Boolean>()
        openWindow { frame ->
            if (frame == 0) compose.runOnUiThread { (controller.session.value as FakeEngineSession).requestClose() }
            back += controller.session.value === session
        }
        assertTrue(back.last())
        assertEquals(2, tabs.tabs.size)
        compose.onNodeWithTag(BAR_TAG).assertIsDisplayed()
    }

    /** That choice is for what the user does: the page under the preview is not to be lost to a window. */
    @Test
    fun aWindowNeverHasThePreviewReplaceThePage() {
        show(reducedMotion = true)
        chooses(PreviewExpansion.CurrentTab)
        val (one) = openTabs("One")
        val under = controller.session.value
        peek()
        openWindow()
        assertEquals(3, tabs.tabs.size)
        compose.runOnIdle { controller.selectTab(one) }
        assertSame(under, controller.session.value)
    }

    @Test
    fun theTabStripWaitsForTheAddressToHavePassed() {
        show()
        openTabs("One")
        peek()
        var isThere = false
        expand {
            if (!isThere && exists(TAB_STRIP_TAG)) {
                isThere = true
                val left = bounds(BAR_TAG).left - bounds(PEEK_BAR_TAG).left
                assertTrue("over the address: $left", left < bounds(BAR_TAG).width / 4)
            }
        }
        compose.onNodeWithTag(TAB_STRIP_TAG).assertIsDisplayed()
    }

    @Test
    fun withReducedMotionTheBarOnlyFadesInWhereItIs() {
        window = PHONE
        show(reducedMotion = true)
        openTabs("One")
        peek()
        val way = mutableListOf<Rect>()
        expand { way += bounds(PEEK_BAR_TAG) }
        val rest = bounds(BAR_TAG)
        assertTrue("$way", way.all { (it.topLeft - rest.topLeft).getDistance() < 2f })
    }

    @Test
    fun aFoldOnTheWayEndsInTheOtherBar() {
        show()
        openTabs("One")
        val session = peek()
        var frames = 0
        expand { if (++frames == 4) compose.runOnUiThread { window = PHONE } }
        assertSame(session, controller.session.value)
        assertFalse(exists(PEEK_KEPT_TAG))
        compose.onNodeWithTag(BAR_TAG).assertIsDisplayed()
        compose.onNodeWithTag(TAB_COUNT_TAG).assertIsDisplayed()
    }

    @Test
    fun replacedInSplitViewItStaysInItsPane() {
        chooses(PreviewExpansion.CurrentTab)
        show()
        val (one, two) = openTabs("One", "Two")
        compose.runOnIdle { controller.openInSplit(one, SplitSlot.First) }
        compose.waitForIdle()
        val pair = tabs.split
        assertNotNull(pair)
        val active = tabs.activeTabId
        val session = peek()
        compose.runOnIdle { session.finishLoading(title = "Pane") }
        choose(PEEK_PROMOTE_TAG)
        assertEquals(pair, tabs.split)
        assertEquals(active, tabs.activeTabId)
        assertSame(session, controller.session.value)
        assertEquals(setOf(one, two), tabs.tabs.map { it.id }.toSet())
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).assertIsDisplayed()
    }

    @Test
    fun openInSplitKeepsItBesideThePage() {
        show()
        val (one) = openTabs("One")
        val session = peek()
        compose.runOnIdle { session.finishLoading(title = "Beside") }
        choose(PEEK_SPLIT_TAG)
        assertEquals(one, tabs.split?.firstId)
        assertEquals(one, tabs.activeTabId)
        assertSame(session, controller.pairedSession.value)
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).assertIsDisplayed()
    }

    private fun floatLabels(): Pair<String?, String?> {
        val config = compose.onNodeWithTag(PEEK_FLOAT_TAG).fetchSemanticsNode().config
        val label = config.getOrNull(SemanticsProperties.ContentDescription)?.single()
        return label to config.getOrNull(SemanticsActions.OnLongClick)?.label
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp")
    fun onAPhoneItsFloatingButtonOpensSplitViewWhenHeld() {
        window = PHONE
        show()
        val (one) = openTabs("One")
        val session = peek()
        compose.runOnIdle { session.finishLoading(title = "Beside") }
        assertEquals("Open in floating window" to "Open in split view", floatLabels())
        assertFalse("one button is for both", exists(PEEK_SPLIT_TAG))
        compose.onNodeWithTag(PEEK_FLOAT_TAG).performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals(one, tabs.split?.firstId)
        assertNull(tabs.floating)
        assertSame(session, controller.pairedSession.value)
    }

    private fun assertFloats(session: FakeEngineSession) {
        assertFalse(exists(PEEK_WINDOW_TAG) || exists(PEEK_KEPT_TAG) || exists(PEEK_BAR_TAG))
        assertSame(session, controller.floatingSession.value)
        assertEquals(1, session.loadedUrls.size)
        assertEquals(0, session.reloads)
        compose.onNodeWithTag(FLOATING_ROW_TAG).assertIsDisplayed()
        compose.onNodeWithTag(FLOATING_PAGE_TAG).assertIsDisplayed()
        compose.onNodeWithTag(ADDRESS_TAG).assertTextContains("link.example", substring = true)
    }

    /** Presses the button and follows the picture of the page, frame by frame, to where it was last. */
    private fun float(session: FakeEngineSession): List<Rect> {
        compose.runOnIdle { session.finishLoading(title = "Floats") }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(PEEK_FLOAT_TAG).performClick()
        var frames = 0
        while (controller.floatingSession.value !== session) {
            assertTrue(frames++ < 30)
            compose.mainClock.advanceTimeByFrame()
        }
        val pages = mutableListOf<Rect>()
        while (exists(PEEK_KEPT_TAG) || frames < 5) {
            assertTrue(frames++ < 300)
            if (exists(FLOATING_PAGE_TAG)) pages += bounds(FLOATING_PAGE_TAG)
            compose.mainClock.advanceTimeByFrame()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        return pages
    }

    @Test
    fun itTurnsIntoTheFloatingWindow() {
        show()
        val (one) = openTabs("One")
        val session = peek()
        val pages = float(session)
        assertFloats(session)
        assertEquals(one, tabs.stageTabId)
        val rest = bounds(FLOATING_PAGE_TAG)
        assertEquals(
            "it waits out of sight, and is then in its place at once",
            listOf(rest),
            pages
                .filter {
                    it.left <
                        1280f
                }.distinct(),
        )
        assertTrue("$pages", pages.first().left >= 1280f)
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp")
    fun itTurnsIntoTheWindowAtTheTopOfAPhone() {
        window = PHONE
        show(reducedMotion = true)
        openTabs("One")
        val session = peek()
        compose.runOnIdle { session.finishLoading(title = "Floats") }
        choose(PEEK_FLOAT_TAG)
        assertFloats(session)
    }

    @Test
    fun aParkedWindowMakesWayForIt() {
        show()
        val (_, two) = openTabs("One", "Two")
        compose.runOnIdle {
            controller.floatTab(two, ScreenSide.Right)
            controller.parkFloating()
        }
        compose.waitForIdle()
        val session = peek()
        float(session)
        assertFloats(session)
        assertEquals(ScreenSide.Right, tabs.floating?.side)
        assertFalse(exists(PARK_HANDLE_TAG))
        assertTrue("still open", tabs.tabs.any { it.id == two })
    }

    @Test
    fun aFoldOnTheWayEndsInTheWindowThere() {
        show()
        openTabs("One")
        val session = peek()
        compose.runOnIdle { session.finishLoading(title = "Floats") }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(PEEK_FLOAT_TAG).performClick()
        repeat(6) { compose.mainClock.advanceTimeByFrame() }
        window = PHONE
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertFloats(session)
    }

    @Test
    fun backRightAfterItParksTheWindow() {
        show()
        openTabs("One")
        val session = peek()
        compose.runOnIdle { session.finishLoading(title = "Floats") }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(PEEK_FLOAT_TAG).performClick()
        var frames = 0
        while (controller.floatingSession.value !== session) {
            assertTrue(frames++ < 30)
            compose.mainClock.advanceTimeByFrame()
        }
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
        back()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(true, tabs.floating?.isParked)
        assertFalse(compose.activity.isFinishing)
        assertFalse(exists(PEEK_KEPT_TAG))
    }

    @Test
    fun aPrivatePreviewFloatsInPrivateBrowsing() {
        show()
        openTabs("Secret", isPrivate = true)
        val session = peek()
        float(session)
        assertFloats(session)
        assertTrue(tabs.isPrivate)
        assertNull(tabs.normalFloating)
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
        assertTrue("above each other there is room for both", exists(PEEK_SPLIT_TAG))
        window = SMALL
        compose.waitForIdle()
        assertSame(session, controller.peek.value?.session)
        assertFalse(exists(PEEK_SPLIT_TAG))
    }

    /** What the share sheet was last asked to share: the address and the title. */
    private fun shared(): Pair<String?, String?> {
        val chooser = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        return send.getStringExtra(Intent.EXTRA_TEXT) to send.getStringExtra(Intent.EXTRA_SUBJECT)
    }

    @Test
    fun whereThereIsRoomAButtonSharesThePageItShowsNow() {
        show()
        openTabs("One")
        val session = peek()
        compose.runOnIdle {
            session.finishLoading(title = "A page")
            session.sendTo("https://next.example/")
            session.finishLoading(title = "The next")
        }
        choose(PEEK_SHARE_TAG)
        assertEquals("https://next.example/" to "The next", shared())
        assertSame("it stays open", session, controller.peek.value?.session)
        compose.onNodeWithTag(PEEK_WINDOW_TAG).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun onAPhoneTheSitesMenuSharesAndCopies() {
        window = WindowGeometry(widthDp = 360f, heightDp = 800f)
        show()
        openTabs("Secret", isPrivate = true)
        val session = peek()
        compose.runOnIdle { session.finishLoading(title = "A page") }
        compose.waitForIdle()
        assertFalse(exists(PEEK_SHARE_TAG))
        assertTrue(exists(PEEK_FLOAT_TAG))
        val site = bounds(PEEK_SITE_TAG)
        assertTrue("$site", site.width >= 128f && site.height >= 48f)

        choose(PEEK_SITE_TAG)
        compose.onNodeWithTag(PEEK_MENU_URL_TAG, useUnmergedTree = true).assertTextEquals("link.example/page")
        val menu = bounds(PEEK_MENU_TAG)
        assertTrue("$menu", menu.left >= 0f && menu.right <= 360f && menu.bottom <= site.top)
        choose(PEEK_MENU_SHARE_TAG)
        assertEquals(LINK to "A page", shared())
        assertFalse(exists(PEEK_MENU_TAG))
        assertSame(session, controller.peek.value?.session)

        choose(PEEK_SITE_TAG)
        choose(PEEK_MENU_COPY_TAG)
        val clip = compose.activity.getSystemService(ClipboardManager::class.java).primaryClip!!
        assertEquals(LINK, clip.getItemAt(0).text)
        assertTrue(clip.description.extras.getBoolean("android.content.extra.IS_SENSITIVE"))
        assertSame(session, controller.peek.value?.session)
    }

    @Test
    fun backAndATapOutsideCloseTheSitesMenuBeforeThePreview() {
        window = PHONE
        show()
        openTabs("One")
        peek()
        val ways =
            listOf<() -> Unit>(
                { back() },
                { compose.onNodeWithTag(PEEK_MENU_SCRIM_TAG).performTouchInput { click(Offset(10f, 10f)) } },
            )
        for (close in ways) {
            choose(PEEK_SITE_TAG)
            assertTrue(exists(PEEK_MENU_TAG))
            close()
            compose.waitForIdle()
            assertFalse(exists(PEEK_MENU_TAG))
            assertNotNull(controller.peek.value)
        }
        back()
        compose.waitForIdle()
        assertNull(controller.peek.value)
    }

    @Test
    fun aPageThatIsNotOnTheWebCannotBeShared() {
        show()
        openTabs("One")
        val session = peek()
        compose.onNodeWithTag(PEEK_SHARE_TAG).assertIsEnabled()
        compose.runOnIdle {
            session.sendTo("data:text/plain,hello")
            session.finishLoading()
        }
        compose.waitForIdle()
        compose.onNodeWithTag(PEEK_SHARE_TAG).assertIsNotEnabled()
        assertTrue(siteActions().isEmpty())
        choose(PEEK_SITE_TAG)
        for (tag in listOf(PEEK_MENU_SHARE_TAG, PEEK_MENU_COPY_TAG)) compose.onNodeWithTag(tag).assertIsNotEnabled()
    }

    private fun siteActions() =
        compose
            .onNodeWithTag(PEEK_SITE_TAG)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.CustomActions)
            .orEmpty()

    @Test
    fun assistiveTechnologySharesWithoutTheMenu() {
        window = PHONE
        show()
        openTabs("One")
        val session = peek()
        compose.runOnIdle { session.finishLoading(title = "A page") }
        compose.waitForIdle()
        val share = siteActions().single { it.label == "Share link" }
        compose.runOnIdle { assertTrue(share.action()) }
        assertEquals(LINK to "A page", shared())
    }

    @Test
    fun aSwipeThatBeginsOnShareOrTheSiteIsTheWindows() {
        show()
        openTabs("One")
        for (tag in listOf(PEEK_SHARE_TAG, PEEK_SITE_TAG)) {
            for ((by, parks) in listOf(Offset(-300f, 0f) to false, Offset(0f, -300f) to true)) {
                val session = peek()
                compose.onNodeWithTag(tag).performTouchInput { swipe(center, center + by, durationMillis = 200) }
                compose.waitForIdle()
                assertNull("$tag $by", controller.peek.value)
                // One parked before stays so when this one is closed.
                assertEquals("$tag $by", parks, controller.parkedPeek.value?.session === session)
                assertNull("no tap", shadowOf(compose.activity).nextStartedActivity)
                assertFalse(exists(PEEK_MENU_TAG))
            }
        }
    }

    @Test
    @Config(qualifiers = "w740dp-h360dp-land")
    fun aPhoneOnItsSideHasRoomForShareInTheColumn() {
        window = WindowGeometry(widthDp = 740f, heightDp = 360f)
        show()
        openTabs("One")
        peek()
        val tags =
            listOf(PEEK_CLOSE_TAG, PEEK_PARK_TAG, PEEK_SHARE_TAG, PEEK_SPLIT_TAG, PEEK_FLOAT_TAG, PEEK_PROMOTE_TAG)
        val buttons = tags.map(::bounds)
        assertTrue("$buttons", buttons.all { it.width >= 48f && it.height >= 48f && it.bottom <= 360f })
        for ((i, one) in buttons.withIndex()) assertFalse(buttons.drop(i + 1).any(one::overlaps))
        assertEquals("two rows", 2, buttons.map { it.top }.distinct().size)
        assertTrue(bounds(PEEK_SITE_TAG).height >= 48f)
    }

    private companion object {
        const val LINK = "https://link.example/page"
        const val IMAGE = "https://img.example/cat.png"
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)

        /** Half of a phone, in Android's own split screen. */
        val SMALL = WindowGeometry(widthDp = 411f, heightDp = 440f)
    }

    @Test
    fun goingOnMeanwhileItsAddressStillGoesAllTheWay() {
        window = PHONE
        show()
        val (one) = openTabs("One")
        peek()
        val way = mutableListOf<Rect>()
        expand {
            if (way.size == 3) compose.runOnUiThread { controller.selectTab(one) }
            way += bounds(PEEK_BAR_TAG)
        }
        val rest = bounds(BAR_TAG)
        assertTrue("$rest ${way.last()}", (way.last().topLeft - rest.topLeft).getDistance() < 2f)
        assertEquals(one, tabs.activeTabId)
    }
}
