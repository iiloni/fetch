package org.iloni.fetch.ui.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.rememberFetchPageEdge
import org.iloni.fetch.core.engine.RenderBackend
import org.iloni.fetch.ui.tabs.TabPictures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Which page has a tap while the active tab changes. */
@RunWith(AndroidJUnit4::class)
class PageStageTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var stack: PageStack
    private var content by mutableStateOf(tapped("a"))
    private val taps = mutableListOf<String?>()

    private fun show(first: PageContent) {
        content = first
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FetchTheme {
                stack = rememberPageStack(content, cut = false)
                PageStage(
                    stack = stack,
                    pictures = NoPictures,
                    backend = RenderBackend.Default,
                    edge = rememberFetchPageEdge(),
                    pictureInPicture = false,
                    onPull = { false },
                    onPullEnd = {},
                    onCover = {},
                    newTabPage = { page, _ -> Box(Modifier.fillMaxSize().clickable { taps += page.tabId }) },
                )
            }
        }
        frames(2)
    }

    @Test
    fun aPageGoneBackToHasItsTapsWhileTheOtherStillFadesOverIt() {
        show(tapped("a"))
        fadeHalfwayTo(plain("b"))
        select(tapped("a"))
        frames(1)
        assertEquals("b is still over it", listOf("a", "b"), onScreen())
        tap()
        assertEquals(listOf("a"), taps)
    }

    @Test
    fun aPageFadingOutOverAnotherHasNoTaps() {
        show(plain("a"))
        fadeHalfwayTo(tapped("b"))
        select(plain("a"))
        frames(1)
        assertEquals("b is still over it", listOf("a", "b"), onScreen())
        tap()
        assertTrue("$taps", taps.isEmpty())
    }

    /** What the user would tap is not in sight yet, and what is in sight is no longer theirs to tap. */
    @Test
    fun noPageHasATapWhileTheNextWaitsUnderTheLast() {
        show(tapped("a"))
        select(plain("b").copy(opening = true))
        frames(2)
        assertEquals("b waits", listOf("b", "a"), onScreen())
        tap()
        assertTrue("$taps", taps.isEmpty())
    }

    private fun fadeHalfwayTo(page: PageContent) {
        select(page)
        frames(1)
        val layer = stack.layers.single { it.content.tabId == page.tabId }
        var waited = 0
        while (!(layer.isRevealed && layer.alpha.value > 0.2f) && waited++ < MANY) frames(1)
        assertTrue("caught mid-fade: ${layer.alpha.value}", layer.alpha.value in 0.2f..0.95f)
    }

    private fun tap() {
        compose.onRoot().performTouchInput { click() }
        compose.waitForIdle()
    }

    private fun select(page: PageContent) {
        compose.runOnUiThread { content = page }
        compose.waitForIdle()
    }

    private fun frames(count: Int) = repeat(count) { compose.mainClock.advanceTimeByFrame() }

    private fun onScreen() = stack.layers.map { it.content.tabId }

    private object NoPictures : TabPictures {
        override val changes: StateFlow<Long> = MutableStateFlow(0L)

        override suspend fun load(tabId: String): ImageBitmap? = null
    }

    private companion object {
        const val MANY = 100

        /** Fetch's own page, which tells of its taps. */
        fun tapped(tab: String) = plain(tab).copy(showsNewTabPage = true)

        fun plain(tab: String) =
            PageContent(tab, session = null, isPrivate = false, showsNewTabPage = false, opening = false)
    }
}
