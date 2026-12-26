package org.iloni.fetch.ui.split

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.R
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.TAB_CHIP_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** A tab let go away from the sides, which is its chip again by the time it is back in the strip. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp")
class TabReturnTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(
        titles: List<String>,
        isPrivate: Boolean = false,
        dark: Boolean = false,
        reducedMotion: Boolean = false,
        reducedTransparency: Boolean = false,
        bar: ExpandedBarStyle = ExpandedBarStyle.OneRow,
    ) {
        compose.setContent {
            FetchTheme(
                darkTheme = dark,
                reducedMotion = reducedMotion,
                reducedTransparency = reducedTransparency,
            ) {
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(BrowserSettings(expandedBarStyle = bar)),
                    window = WindowGeometry(widthDp = 1280f, heightDp = 800f),
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                    downloads = testDownloadManager(scope),
                )
            }
        }
        compose.runOnIdle {
            val ids =
                titles.map { title ->
                    controller.openTab("https://${title.lowercase()}.example/", isPrivate = isPrivate)
                    engine.session.finishLoading(title = title)
                    controller.tabs.value.activeTabId
                }
            controller.tabs.value.tabs
                .filter { it.id !in ids }
                .forEach { controller.closeTab(it.id) }
        }
        compose.waitForIdle()
    }

    private fun chip(title: String) = compose.onNode(hasText(title) and hasTestTag(TAB_CHIP_TAG))

    private fun chipBounds(title: String) = chip(title).fetchSemanticsNode().boundsInRoot

    /** Holds [title]'s chip, takes the tab to the middle of the page and lets it go there, the clock stopped. */
    private fun letGo(title: String) {
        val from = chipBounds(title)
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val to = Offset(root.width * 0.5f, root.height * 0.4f)
        chip(title).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(STEPS) { moveBy((to - from.center) / STEPS.toFloat()) }
        }
        compose.waitForIdle()
        assertTrue(cardIsUp())
        compose.mainClock.autoAdvance = false
        compose.onRoot().performTouchInput { up() }
    }

    private fun cardIsUp() =
        compose.onAllNodes(hasTestTag(LIFTED_TAB_TAG), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun cardBounds() =
        compose.onNodeWithTag(LIFTED_TAB_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /** The strip as it shows, whatever is drawn over it. */
    private fun strip(): PixelMap {
        val at = compose.onNodeWithTag(TAB_STRIP_TAG).fetchSemanticsNode().boundsInRoot
        return compose.onRoot().captureToImage().crop(at)
    }

    private fun ImageBitmap.crop(at: Rect): PixelMap =
        toPixelMap(at.left.toInt(), at.top.toInt(), at.width.toInt(), at.height.toInt())

    /** The strip in each frame from when the card has all but arrived until it is gone, that one included. */
    private fun lastFrames(): List<PixelMap> {
        compose.mainClock.advanceTimeBy(TRAVEL_MS)
        assertTrue("still on its way", cardIsUp())
        val frames = mutableListOf<PixelMap>()
        while (cardIsUp()) {
            frames += strip()
            compose.mainClock.advanceTimeByFrame()
            assertTrue("it never arrives", frames.size < 100)
        }
        return frames + strip()
    }

    /** How many pixels differ to the eye. */
    private fun PixelMap.differsFrom(other: PixelMap): Int {
        assertEquals(width to height, other.width to other.height)
        var count = 0
        for (x in 0 until width) {
            for (y in 0 until height) {
                val a = this[x, y]
                val b = other[x, y]
                if (maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue)) > 0.04f) count++
            }
        }
        return count
    }

    private fun assertTurnsIntoItsChip(title: String) {
        val before = strip()
        letGo(title)
        val frames = lastFrames()
        val settled = frames.last()
        frames.takeLast(HAND_OVER_FRAMES).forEach {
            assertEquals("nothing changes as the chip takes over", 0, it.differsFrom(settled))
        }
        assertEquals("the strip is as it was", 0, settled.differsFrom(before))
    }

    @Test
    fun aTabInTheBackgroundIsItsChipBeforeTheCardGoes() {
        show(listOf("One", "Two"))
        assertTurnsIntoItsChip("One")
    }

    @Test
    fun theActiveTabIsItsChipBeforeTheCardGoes() {
        show(listOf("One", "Two"), dark = true)
        assertTurnsIntoItsChip("Two")
    }

    @Test
    fun aPrivateTabIsItsChipBeforeTheCardGoes() {
        show(listOf("One", "Two"), isPrivate = true)
        assertTurnsIntoItsChip("Two")
    }

    @Test
    fun aTitleTooLongForItsChipIsCutAsTheChipCutsIt() {
        // Narrow chips, of which only the active one has a close button.
        val titles = listOf("One", "Two", "Three", "Four", LONG_TITLE)
        show(titles)
        assertTurnsIntoItsChip(LONG_TITLE)
    }

    @Test
    fun aNewTabIsItsChipBeforeTheCardGoes() {
        show(listOf("One"))
        compose.runOnIdle { controller.openNewTabPage(isPrivate = false) }
        compose.waitForIdle()
        assertTurnsIntoItsChip(compose.activity.getString(R.string.tab_untitled))
    }

    @Test
    fun aTabInAGroupIsItsChipOnTheGroupsTint() {
        show(listOf("One", "Two", "Three"), dark = true)
        compose.runOnIdle {
            controller.groupTabs(
                controller.tabs.value.tabs
                    .take(2)
                    .map { it.id },
                name = "Group",
                color = TabGroupColor.Teal,
            )
        }
        compose.waitForIdle()
        assertTurnsIntoItsChip("Two")
    }

    @Test
    fun onTheCardOfTwoRowsItIsItsChipToo() {
        show(listOf("One", "Two"), bar = ExpandedBarStyle.TwoRows)
        assertTurnsIntoItsChip("Two")
    }

    @Test
    fun withoutTransparencyItIsItsChipToo() {
        show(listOf("One", "Two"), reducedTransparency = true)
        assertTurnsIntoItsChip("One")
    }

    @Test
    fun aTabOfASplitViewHasTheWayOutOfIt() {
        show(listOf("One", "Two"))
        compose.runOnIdle {
            controller.openInSplit(
                controller.tabs.value.tabs
                    .first()
                    .id,
                SplitSlot.First,
            )
        }
        compose.waitForIdle()
        assertTurnsIntoItsChip("Two")
    }

    @Test
    fun itGoesToWhereItsChipIsByThen() {
        show(listOf("One", "Two", "Three"))
        val from = chipBounds("Three")
        letGo("Three")
        val first =
            controller.tabs.value.tabs
                .first { it.title == "One" }
        compose.runOnUiThread { controller.closeTab(first.id) }
        var last = Rect.Zero
        var frames = 0
        while (cardIsUp()) {
            cardBounds().takeUnless { it.isEmpty }?.let { last = it }
            compose.mainClock.advanceTimeByFrame()
            assertTrue("it never arrives", frames++ < 200)
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val now = chipBounds("Three")
        assertTrue("the chip moved: $from $now", abs(from.left - now.left) > 20f)
        assertEquals(now.left, last.left, 2f)
        assertEquals(now.width, last.width, 2f)
    }

    @Test
    fun itsGlassIsWholeForAsLongAsItIsOverThePage() {
        show(listOf("One", "Two"), dark = true)
        letGo("One")
        val strip = compose.onNodeWithTag(TAB_STRIP_TAG).fetchSemanticsNode().boundsInRoot
        val held = glassColor()
        var frames = 0
        compose.mainClock.advanceTimeByFrame()
        while (cardBounds().bottom < strip.top - 1f) {
            val now = glassColor()
            val off = maxOf(abs(now.red - held.red), abs(now.green - held.green), abs(now.blue - held.blue))
            assertTrue("the page shows through it in frame $frames: $held $now", off < 0.01f)
            compose.mainClock.advanceTimeByFrame()
            frames++
        }
        assertTrue("it was on its way: $frames", frames > 4)
    }

    /** What the card is made of, beside its short title. */
    private fun glassColor(): Color {
        val card = cardBounds()
        val at = Offset(card.left + card.width * 0.6f, card.top + 24f)
        return compose.onRoot().captureToImage().crop(Rect(at, Size(1f, 1f)))[0, 0]
    }

    @Test
    fun withReducedMotionItIsBackAtOnce() {
        show(listOf("One", "Two"), reducedMotion = true)
        val before = strip()
        letGo("One")
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        assertFalse(cardIsUp())
        assertEquals(0, strip().differsFrom(before))
    }

    @Test
    fun anotherTabCanBeLiftedWhileOneIsOnItsWay() {
        show(listOf("One", "Two"))
        letGo("One")
        compose.mainClock.advanceTimeBy(100)
        assertTrue(cardIsUp())
        compose.mainClock.autoAdvance = true
        chip("Two").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveBy(Offset(0f, -200f))
        }
        compose.waitForIdle()
        assertTrue("the second is up", cardIsUp())
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        assertFalse(cardIsUp())
    }

    private companion object {
        const val STEPS = 8
        const val HAND_OVER_FRAMES = 4
        const val TRAVEL_MS = 260L
        const val LONG_TITLE = "Five has a title far longer than any chip has room for in the strip"
    }
}
