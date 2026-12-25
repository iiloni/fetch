package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.shortcuts.PinnedShortcut
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.barButtonTag
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.library.isSamePage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Pinning the open page to the new tab page, from the menu and from the bar (spec: New tab page). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class PinPageScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository()
    private val shortcuts = FakeShortcutRepository()

    /** Shortcuts whose pins wait for the [gate], like a slow database. */
    private val gate = CompletableDeferred<Unit>()
    private val writes = mutableListOf<String>()
    private val slow =
        object : ShortcutRepository by shortcuts {
            override suspend fun setPinned(
                title: String,
                url: String,
                pinned: Boolean,
            ) {
                writes += url
                gate.await()
                shortcuts.setPinned(title, url, pinned)
            }

            override suspend fun unpin(id: Long) {
                writes += "unpin $id"
                shortcuts.unpin(id)
            }
        }
    private val played = mutableListOf<HapticFeedbackType>()
    private val haptics =
        object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                played += hapticFeedbackType
            }
        }

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(
        repository: ShortcutRepository = shortcuts,
        onBar: Boolean = false,
    ) {
        if (onBar) {
            val buttons = BarButtons(after = listOf(BarAction.PinPage, BarAction.Tabs, BarAction.Menu))
            settings.current.value = BrowserSettings(customBarButtons = mapOf(BarForm.Pill to buttons))
        }
        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                FetchTheme {
                    BrowserScreen(
                        controller = controller,
                        settings = settings,
                        window = WindowGeometry(widthDp = 411f, heightDp = 914f),
                        shortcuts = repository,
                        library = fakeLibrary(),
                    )
                }
            }
        }
    }

    private fun load(
        url: String = PAGE,
        title: String = "An article",
        isPrivate: Boolean = false,
    ): FakeEngineSession {
        lateinit var session: FakeEngineSession
        compose.runOnIdle {
            if (isPrivate) controller.openTab(url, isPrivate = true) else controller.openSession().loadUrl(url)
            session = engine.session
            session.finishLoading(title = title)
        }
        compose.waitForIdle()
        return session
    }

    private fun openMenu() = compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()

    private fun closeMenu() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag(MENU_TAG).assertDoesNotExist()
    }

    private fun row() = compose.onNodeWithTag(MENU_PIN_PAGE_TAG)

    private fun button() = compose.onNodeWithTag(barButtonTag(BarAction.PinPage))

    private fun pinned() = compose.runOnIdle { shortcuts.state.value.map { it.title to it.url } }

    @Test
    fun theRowPinsThePageAndTheNextTimeUnpinsIt() {
        show()
        load()
        openMenu()
        row().assertContentDescriptionEquals("Pin to new tab page").performClick()
        assertEquals(listOf("An article" to PAGE), pinned())
        assertEquals(listOf(HapticFeedbackType.Confirm), played)

        // The menu stays open, with the pin filled.
        row().assertContentDescriptionEquals("Unpin from new tab page").performClick()
        assertTrue(pinned().isEmpty())
        row().assertContentDescriptionEquals("Pin to new tab page")
    }

    @Test
    fun theRowFollowsTheOpenPage() {
        shortcuts.state.value = listOf(PinnedShortcut(1, "Pinned", PAGE, 0))
        show()
        val session = load()
        openMenu()
        row().assertContentDescriptionEquals("Unpin from new tab page")

        compose.runOnIdle {
            session.loadUrl("$PAGE#part")
            session.finishLoading(title = "Elsewhere")
        }
        row().assertContentDescriptionEquals("Pin to new tab page").performClick()
        assertEquals(listOf("Pinned" to PAGE, "Elsewhere" to "$PAGE#part"), pinned())
    }

    @Test
    fun onlyAWebPageCanBePinned() {
        show()
        openMenu()
        compose.onNodeWithTag(MENU_PIN_PAGE_TAG).assertDoesNotExist()

        val session = load("about:license", title = "Licenses")
        row().assertIsNotEnabled()

        compose.runOnIdle {
            session.loadUrl(PAGE)
            session.finishLoading()
        }
        row().assertIsEnabled()
    }

    @Test
    fun aPageWithoutATitleIsNamedByItsAddress() {
        show()
        load(title = "")
        openMenu()
        row().performClick()
        assertTrue(pinned().single().first.isNotBlank())
    }

    @Test
    fun aPrivateTabsPageIsPinnedAsItIsBookmarked() {
        show()
        load(isPrivate = true)
        openMenu()
        row().performClick()
        assertEquals(listOf("An article" to PAGE), pinned())
        row().assertContentDescriptionEquals("Unpin from new tab page").performClick()
        assertTrue(pinned().isEmpty())
    }

    @Test
    fun aShortcutTypedWithoutItsSlashIsStillThePages() {
        shortcuts.state.value =
            listOf(
                PinnedShortcut(1, "Typed", "https://Example.com", 0),
                PinnedShortcut(2, "Other", "https://other.example/", 1),
                PinnedShortcut(3, "Whole", "https://example.com/", 2),
            )
        show()
        load("https://example.com/")
        openMenu()
        row().assertContentDescriptionEquals("Unpin from new tab page").performClick()
        assertEquals(listOf("Other" to "https://other.example/"), pinned())
    }

    @Test
    fun onlyTheSiteIsReadLoosely() {
        assertTrue(isSamePage("HTTPS://Example.com?q=A", "https://example.com/?q=A"))
        assertFalse(isSamePage("https://example.com/A", "https://example.com/a"))
        assertFalse(isSamePage("https://example.com/a", "https://example.com/a/"))
        assertFalse(isSamePage("https://example.com/", "https://example.com/#top"))
        assertFalse(isSamePage("http://example.com/", "https://example.com/"))
        assertFalse(isSamePage("https://www.example.com/", "https://example.com/"))
    }

    @Test
    fun onTheBarTheButtonShowsThePinAsTheMenuDoes() {
        show(onBar = true)
        load()
        button().assertContentDescriptionEquals("Pin to new tab page").performClick()
        button().assertContentDescriptionEquals("Unpin from new tab page")
        assertEquals(listOf("An article" to PAGE), pinned())
        assertEquals(listOf(HapticFeedbackType.Confirm), played)

        openMenu()
        row().assertContentDescriptionEquals("Unpin from new tab page")
        closeMenu()
        button().performClick()
        assertTrue(pinned().isEmpty())
    }

    @Test
    fun aQuickSecondTapNeitherPinsTwiceNorUnpins() {
        show(slow, onBar = true)
        load()
        button().performClick()
        // Shown at once, before the repository has written it.
        button().assertContentDescriptionEquals("Unpin from new tab page").performClick()
        button().assertContentDescriptionEquals("Unpin from new tab page")
        assertEquals("the second tap did nothing", listOf(HapticFeedbackType.Confirm), played)
        compose.runOnIdle { gate.complete(Unit) }
        assertEquals(listOf("An article" to PAGE), pinned())
        assertEquals(listOf(PAGE), writes)
        button().assertContentDescriptionEquals("Unpin from new tab page")
    }

    @Test
    fun aPinWrittenAfterTheMenuHasGoneLeavesTheRowWorking() {
        show(slow)
        load()
        openMenu()
        row().performClick()
        closeMenu()

        // Opened again before it is written, it still knows what was asked for.
        openMenu()
        row().assertContentDescriptionEquals("Unpin from new tab page").performClick()
        closeMenu()
        assertEquals(listOf(PAGE), writes)
        compose.runOnIdle { gate.complete(Unit) }
        assertEquals(listOf("An article" to PAGE), pinned())
        // As the Bookmarks sheet can, over the same page.
        compose.runOnIdle { shortcuts.state.value = emptyList() }

        openMenu()
        row().assertContentDescriptionEquals("Pin to new tab page").performClick()
        assertEquals(listOf("An article" to PAGE), pinned())
    }

    private companion object {
        const val PAGE = "https://example.com/article"
    }
}
