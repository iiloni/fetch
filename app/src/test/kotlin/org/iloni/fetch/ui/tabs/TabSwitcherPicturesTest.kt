package org.iloni.fetch.ui.tabs

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.browser.BrowsingMode
import org.iloni.fetch.browser.FaviconStore
import org.iloni.fetch.browser.TabGroup
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.browser.TabThumbnailStore
import org.iloni.fetch.browser.changingGroup
import org.iloni.fetch.browser.grouping
import org.iloni.fetch.browser.removingFromGroups
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.testing.solidIcon
import org.iloni.fetch.testing.temporaryDirectory
import org.iloni.fetch.ui.FAVICON_TAG
import org.iloni.fetch.ui.LocalFavicons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.coroutines.CoroutineContext

/**
 * The cards' page pictures, frame by frame, with files that are never read again once the switcher is up: a
 * card that lost its picture would keep its stand-in.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class TabSwitcherPicturesTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val files = HeldFiles()
    private val pictureFiles = temporaryDirectory()
    private var store = TabThumbnailStore(pictureFiles, io = files)
    private val faviconFiles = temporaryDirectory()
    private val favicons = FaviconStore(faviconFiles, io = files)
    private var open by mutableStateOf(true)
    private var tabs by mutableStateOf(state(3))

    /** Another one composes the switcher anew, as a new activity does. */
    private var visit by mutableIntStateOf(0)
    private var height by mutableStateOf(Dp.Unspecified)

    private fun show(
        count: Int,
        withPictures: Boolean = true,
    ) {
        tabs = state(count)
        if (withPictures) tabs.normalTabs.forEach { picture(it.id) }
        val pictures = store.asTabPictures()
        compose.setContent {
            FetchTheme {
                CompositionLocalProvider(LocalFavicons provides favicons) {
                    key(visit) {
                        TabSwitcherHost(
                            modifier = Modifier.height(height),
                            open = open,
                            tabs = tabs,
                            showingPrivate = false,
                            callbacks =
                                TabSwitcherCallbacks(
                                    onSelect = {},
                                    onClose = { ids ->
                                        tabs = tabs.copy(normalTabs = tabs.normalTabs.filter { it.id !in ids })
                                    },
                                    onNewTab = { _, _ -> },
                                    onShowPrivate = {},
                                    onDismiss = { open = false },
                                    onToggleGroup = { id ->
                                        tabs = tabs.changingGroup(id) { it.copy(isCollapsed = !it.isCollapsed) }!!
                                    },
                                ),
                            title = { it.title },
                            host = { HOST },
                            pictures = pictures,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        files.held = true
    }

    @Test
    fun theOthersKeepTheirPicturesAsASwipedTabCloses() {
        show(4)
        swipeAway("Tab 4")
        assertPicturesStay()
    }

    @Test
    fun theOthersKeepTheirPicturesAsAButtonClosesATab() {
        show(4)
        compose.onNodeWithContentDescription("Close Tab 1").performClick()
        assertPicturesStay()
    }

    @Test
    fun aClosingCardKeepsItsPictureThoughTheStoreForgetsIt() {
        show(4)
        compose.onNodeWithContentDescription("Close Tab 1").performClick()
        frames(1)
        files.held = false
        runBlocking { store.remove("tab-1") }
        assertPicturesStay()
    }

    @Test
    fun theOthersKeepTheirCardsAsATabCloses() {
        show(4)
        val before = card("Tab 1").fetchSemanticsNode().id
        swipeAway("Tab 4")
        frames(3)
        assertEquals("the card is still the same one", before, card("Tab 1").fetchSemanticsNode().id)
    }

    @Test
    fun aSwipedCardFadesOutFromWhereItWasLetGo() {
        show(4)
        val rest = left("Tab 4")
        card("Tab 4").performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(-width * 0.06f, 0f), delayMillis = 32) }
        }
        frames(1)
        val letGo = left("Tab 4")
        assertTrue("the card follows the finger, from $rest to $letGo", letGo < rest - 60)
        compose.onNodeWithTag(TAB_GRID_TAG).performTouchInput { up() }
        var seen = 0
        repeat(FRAMES) {
            frames(1)
            if (inGrid("Tab 4").fetchSemanticsNodes().isEmpty()) return@repeat
            seen++
            assertEquals("the card jumped", letGo, left("Tab 4"), 1f)
        }
        assertTrue("it was on its way out for $seen frames", seen > 3)
    }

    @Test
    fun aTabBroughtBackHasItsPictureAtOnce() {
        show(4)
        swipeAway("Tab 4")
        frames(FRAMES)
        compose.onNodeWithText("Undo").performClick()
        assertPicturesStay()
    }

    @Test
    fun foldingAndRegroupingKeepThePictures() {
        show(4)
        tabs = tabs.grouping(setOf("tab-3", "tab-4"), GROUP)!!
        assertPicturesStay()
        tabs = tabs.changingGroup(GROUP.id) { it.copy(isCollapsed = true) }!!
        assertPicturesStay()
        tabs = tabs.changingGroup(GROUP.id) { it.copy(isCollapsed = false) }!!
        assertPicturesStay()
        tabs = tabs.removingFromGroups(setOf("tab-3"))!!
        assertPicturesStay()
    }

    @Test
    fun scrollingALongListShowsNoStandIns() {
        show(16)
        repeat(2) { turn ->
            compose.onNodeWithTag(TAB_GRID_TAG).scrollFar(down = turn == 0)
            assertPicturesStay()
        }
    }

    @Test
    fun aNewerPictureTakesTheOldOnesPlace() {
        show(4)
        files.held = false
        picture("tab-1")
        files.held = true
        assertPicturesStay()
    }

    @Test
    fun comingBackWithAClosedTabKeepsThePictures() {
        // Closing it is over as the app leaves, and the cards settle back over the room of the undo bar once it is
        // back. How tall the window is decides whether that takes a card in or out of what is composed.
        show(24)
        val lost = mutableSetOf<Int>()
        repeat(8) { turn ->
            files.held = false
            height = (560 + turn * 40).dp
            frames(FRAMES)
            compose.onNodeWithTag(TAB_GRID_TAG).scrollFar()
            frames(FRAMES)
            compose.onNodeWithContentDescription("Close Tab ${24 - turn}").performClick()
            frames(FRAMES)
            files.held = true
            leaveAndComeBack()
            repeat(FRAMES) {
                frames(1)
                if (standIns() > 0) lost += turn
            }
            assertEquals(23 - turn, tabs.normalTabs.size)
        }
        assertEquals("stand-ins on coming back, by turn", emptySet<Int>(), lost)
    }

    @Test
    fun composedAnewAfterAndroidAskedForMemoryTheCardsHaveTheirPictures() {
        show(4)
        store.trimMemory()
        visit++
        assertPicturesStay()
    }

    @Test
    fun aPictureStillBeingReadShowsNoStandIn() {
        // The app's next run: the files are there, and nothing is decoded.
        state(3).normalTabs.forEach { picture(it.id) }
        store = TabThumbnailStore(pictureFiles, io = files)
        runBlocking { store.retainOnly(state(3).normalTabs.map { it.id }.toSet()) }
        files.held = true
        show(3, withPictures = false)
        assertEquals("no picture can be there yet", 0, shownPictures())
        assertPicturesStay(visible = false)
        files.held = false
        frames(3)
        assertPicturesStay()
    }

    @Test
    fun composedAnewAfterAndroidAskedForMemoryTheHeadersShowNoInitials() {
        runBlocking { favicons.save("https://$HOST/", isPrivate = false, solidIcon(Color.RED)) }
        show(4)
        assertEquals(4, tagged(FAVICON_TAG))
        favicons.trimMemory()
        visit++
        repeat(FRAMES) { frame ->
            frames(1)
            assertEquals("initials in frame $frame", 0, tagged(TAB_CARD_MONOGRAM_TAG))
        }
        files.held = false
        frames(3)
        assertEquals(4, tagged(FAVICON_TAG))
        assertEquals(0, tagged(TAB_CARD_MONOGRAM_TAG))
    }

    @Test
    fun aSiteWhoseIconIsGoneHasItsInitial() {
        runBlocking { favicons.save("https://$HOST/", isPrivate = false, solidIcon(Color.RED)) }
        show(4)
        faviconFiles.listFiles()!!.forEach { it.delete() }
        favicons.trimMemory()
        visit++
        frames(3)
        files.held = false
        frames(3)
        assertEquals(4, tagged(TAB_CARD_MONOGRAM_TAG))
    }

    @Test
    fun aTabWithoutAPictureStillShowsItsStandIn() {
        show(3, withPictures = false)
        frames(1)
        assertEquals(3, standIns())
    }

    /** For a while, on every frame. */
    private fun assertPicturesStay(visible: Boolean = true) {
        repeat(FRAMES) { frame ->
            frames(1)
            assertEquals("stand-ins in frame $frame", 0, standIns())
            if (visible) assertTrue("no pictures in frame $frame", shownPictures() > 0)
        }
    }

    private fun standIns() = inGrid(HOST).fetchSemanticsNodes().size

    private fun shownPictures() = tagged(TAB_PICTURE_TAG)

    private fun tagged(tag: String) =
        compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size

    /** Those on their way out too, which are out of the merged tree. */
    private fun inGrid(text: String) =
        compose.onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag(TAB_GRID_TAG)), useUnmergedTree = true)

    private fun left(title: String) =
        inGrid(title)
            .fetchSemanticsNodes()
            .single()
            .positionInRoot.x

    private fun leaveAndComeBack() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        store.trimMemory()
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    }

    private fun card(title: String) = compose.onNode(hasText(title) and hasAnyAncestor(hasTestTag(TAB_GRID_TAG)))

    private fun swipeAway(title: String) {
        card(title).performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(-width * 0.06f, 0f), delayMillis = 16) }
            up()
        }
    }

    private fun picture(tabId: String) =
        runBlocking { store.save(tabId, isPrivate = false, Bitmap.createBitmap(48, 96, Bitmap.Config.ARGB_8888)) }

    private fun frames(count: Int) {
        repeat(count) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
        }
        compose.waitForIdle()
    }

    /** Works at once, or not at all while [held]. */
    private class HeldFiles : CoroutineDispatcher() {
        private val waiting = ArrayDeque<Runnable>()
        var held = false
            set(value) {
                field = value
                while (!value) (waiting.removeFirstOrNull() ?: break).run()
            }

        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            if (held) waiting += block else block.run()
        }
    }

    private companion object {
        const val HOST = "x.example"
        const val FRAMES = 60
        val GROUP = TabGroup("group", "Group", TabGroupColor.entries.first())

        fun state(count: Int) =
            BrowserTabsState(
                normalTabs =
                    (1..count).map {
                        TabModel("tab-$it", isPrivate = false, url = "https://$HOST/", title = "Tab $it")
                    },
                activeNormalTabId = "tab-1",
                mode = BrowsingMode.Normal,
                isRestored = true,
            )
    }
}
