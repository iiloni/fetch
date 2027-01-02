package org.iloni.fetch.ui.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.FaviconStore
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.CompactBarStyle
import org.iloni.fetch.core.data.settings.SearchEngines
import org.iloni.fetch.core.data.settings.SwipeUp
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchStatusBarEdgeDefaults
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LocalFetchHaptics
import org.iloni.fetch.core.engine.ENGINE_SURFACE_TAG
import org.iloni.fetch.core.engine.PagePlace
import org.iloni.fetch.core.engine.extensions.AdBlockerProblem
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.solidIcon
import org.iloni.fetch.testing.temporaryDirectory
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.FAVICON_TAG
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.FIND_CLOSE_TAG
import org.iloni.fetch.ui.bar.GO_BUTTON_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.MINI_PILL_TAG
import org.iloni.fetch.ui.bar.NAV_BACK_TAG
import org.iloni.fetch.ui.bar.NAV_FORWARD_TAG
import org.iloni.fetch.ui.bar.NAV_PILL_TAG
import org.iloni.fetch.ui.bar.PROGRESS_TAG
import org.iloni.fetch.ui.bar.TAB_BADGE_SIZE
import org.iloni.fetch.ui.bar.TAB_BADGE_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_TAG
import org.iloni.fetch.ui.extensions.AD_BLOCKER_BANNER_TAG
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
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class BrowserScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val favicons = FaviconStore(temporaryDirectory(), io = Dispatchers.Unconfined)
    private val controller: BrowserController = testBrowserController(engine, scope, favicons = favicons)
    private val settings = FakeSettingsRepository()
    private var pictureInPicture by mutableStateOf(false)

    @After
    fun stopController() {
        scope.cancel()
    }

    private val session: FakeEngineSession get() = engine.session

    private fun show(
        window: WindowGeometry = PHONE,
        browserSettings: BrowserSettings = BrowserSettings(),
    ) {
        settings.current.value = browserSettings
        compose.setContent {
            FetchTheme {
                CompositionLocalProvider(LocalFetchHaptics provides FetchHaptics(haptics)) {
                    BrowserScreen(
                        controller = controller,
                        settings = settings,
                        window = window,
                        shortcuts = FakeShortcutRepository(),
                        library = fakeLibrary(),
                        pictureInPicture = pictureInPicture,
                    )
                }
            }
        }
    }

    /** Every haptic the screen plays, in order. */
    private val haptics =
        object : HapticFeedback {
            val played = mutableListOf<HapticFeedbackType>()

            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                played += hapticFeedbackType
            }
        }

    private fun load(url: String = "https://www.example.com/articles/1") {
        compose.runOnIdle {
            controller.openSession().loadUrl(url)
            session.finishLoading(title = "An article")
        }
    }

    private fun scrollTo(vararg positions: Int) {
        positions.forEach { y -> compose.runOnIdle { session.scrollTo(y) } }
        compose.waitForIdle()
    }

    // Editing

    @Test
    fun anAddressTypedIntoThePillLoads() {
        show()
        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused().performTextInput("example.com")
        compose.onNodeWithTag(GO_BUTTON_TAG).performClick()

        assertEquals(listOf("https://example.com"), session.loadedUrls)
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()
        compose.onNodeWithText("example.com").assertIsDisplayed()
    }

    @Test
    fun aSearchGoesToTheSearchEngineAndThePillShowsTheQuery() {
        show()
        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).performTextInput("kotlin flows")
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).performImeAction()

        assertEquals(listOf("https://www.google.com/search?q=kotlin+flows"), session.loadedUrls)
        compose.onNodeWithText("kotlin flows").assertIsDisplayed()
    }

    @Test
    fun searchesUseTheSearchEngineSetting() {
        show(browserSettings = BrowserSettings(searchEngineId = SearchEngines.DuckDuckGo.id))
        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).performTextInput("kotlin flows")
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).performImeAction()

        assertEquals(listOf("https://duckduckgo.com/?q=kotlin+flows"), session.loadedUrls)
        compose.onNodeWithText("kotlin flows").assertIsDisplayed()
    }

    @Test
    fun editingALoadedPageStartsFromItsAddressAndCanBeCleared() {
        show()
        load()
        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertEditableText("https://www.example.com/articles/1")

        compose.onNodeWithContentDescription("Clear").performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertEditableText("")
        compose.onNodeWithTag(GO_BUTTON_TAG).assertDoesNotExist()
    }

    @Test
    fun anEmptyFieldOffersToPasteTheClipboard() {
        compose.runOnIdle {
            val clipboard = compose.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("link", " https://example.org/shared "))
        }
        show()
        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.onNodeWithContentDescription("Paste").performClick()

        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertEditableText("https://example.org/shared")
        compose.onNodeWithContentDescription("Paste").assertDoesNotExist()
    }

    @Test
    fun aTapOutsideOrBackEndsEditingWithoutLoading() {
        show()
        // On the new tab page, the page itself takes the tap, so its shortcuts stay usable.
        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.onNodeWithTag(EDITING_SCRIM_TAG).assertDoesNotExist()
        compose.onNodeWithTag(NEW_TAB_TAG).performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()

        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()
        assertTrue(engine.sessions.all { it.loadedUrls.isEmpty() })
    }

    @Test
    fun aTapOutsideOverAPageEndsEditing() {
        show()
        load()
        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.onNodeWithTag(EDITING_SCRIM_TAG).performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()
        assertEquals(listOf("https://www.example.com/articles/1"), session.loadedUrls)
    }

    // Browsing

    @Test
    fun browsingShowsTheHostSecurityProgressAndTabCount() {
        show()
        compose.runOnIdle { controller.openSession().loadUrl("https://www.example.com/articles/1") }

        compose.onNodeWithText("example.com").assertIsDisplayed()
        compose.onNodeWithContentDescription("Secure connection").assertIsDisplayed()
        compose.onNodeWithTag(PROGRESS_TAG).assertIsDisplayed()
        compose.onNodeWithContentDescription("1 open tab").assertIsDisplayed()
        compose.onNodeWithTag(NEW_TAB_TAG).assertDoesNotExist()

        compose.runOnIdle { session.finishLoading() }
        compose.onNodeWithTag(PROGRESS_TAG).assertDoesNotExist()
    }

    @Test
    fun aPlainHttpPageIsMarkedNotSecure() {
        show()
        load("http://example.com/")
        compose.onNodeWithContentDescription("Not secure").assertIsDisplayed()
    }

    /** The site's icon says a page is secure, so one that is not never shows it: it could be a picture of a lock. */
    @Test
    fun onlyASecurePageShowsItsSitesIconBeforeTheAddress() {
        for (url in listOf("https://example.com/", "http://example.com/")) {
            runBlocking { favicons.save(url, isPrivate = false, solidIcon(0xFF00AA00.toInt())) }
        }
        show()
        val icon = hasTestTag(FAVICON_TAG) and hasAnyAncestor(hasTestTag(ADDRESS_TAG))
        load("https://example.com/")
        compose.waitUntil { compose.onAllNodes(icon, useUnmergedTree = true).fetchSemanticsNodes().size == 1 }
        compose.onNodeWithContentDescription("Secure connection").assertIsDisplayed()
        load("http://example.com/")
        compose.onNodeWithContentDescription("Not secure").assertIsDisplayed()
        compose.onNode(icon, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun aPageSettingOffByItselfKeepsItsAddressAndLock() {
        show()
        load()
        compose.runOnIdle { session.startLoad() }

        compose.onNodeWithTag(PROGRESS_TAG).assertIsDisplayed()
        compose.onNodeWithText("example.com").assertIsDisplayed()
        compose.onNodeWithContentDescription("Secure connection").assertIsDisplayed()
    }

    @Test
    fun whereTheUserIsGoingShowsWithoutThePagesLock() {
        show()
        load()
        compose.runOnIdle { session.startLoad("https://other.example/") }

        compose.onNodeWithText("other.example").assertIsDisplayed()
        compose.onNodeWithContentDescription("Secure connection").assertDoesNotExist()
        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertEditableText("https://other.example/")
    }

    @Test
    fun aStoppedLoadBringsThePagesAddressBack() {
        show()
        load()
        compose.runOnIdle { session.startLoad("https://other.example/") }
        compose.runOnIdle { controller.stop() }

        compose.onNodeWithText("example.com").assertIsDisplayed()
        compose.onNodeWithContentDescription("Secure connection").assertIsDisplayed()
    }

    @Test
    fun theEngineKnowsHowMuchOfThePageTheBarCovers() {
        show()
        load()
        compose.waitForIdle()
        val full = session.dynamicToolbarMaxHeight
        assertTrue(full > 0)
        assertEquals(full, session.visibleToolbarHeight)

        // Fixed content at the bottom of the page stays clear of Back and Forward too.
        assertTrue(session.visibleToolbarHeight >= root().bottom - bounds(NAV_PILL_TAG).top - 1f)

        scrollTo(200, 400)
        assertTrue(session.visibleToolbarHeight in 1 until full)
    }

    @Test
    fun whatIsAtThePagesFootGoesAlongWithTheBar() {
        show()
        load()
        compose.waitForIdle()
        val heights = mutableListOf(session.visibleToolbarHeight)

        fun follow() {
            repeat(60) {
                compose.mainClock.advanceTimeByFrame()
                session.visibleToolbarHeight.let { if (it != heights.last()) heights += it }
            }
        }
        compose.mainClock.autoAdvance = false
        for (y in listOf(200, 400)) compose.runOnUiThread { session.scrollTo(y) }
        follow()
        val small = heights.last()
        assertTrue("step by step: $heights", heights.size > 8)
        assertTrue("$heights", heights.zipWithNext().all { (one, next) -> one - next < (heights.first() - small) / 2 })
        for (y in listOf(350, 250)) compose.runOnUiThread { session.scrollTo(y) }
        follow()
        assertEquals("$heights", heights.first(), heights.last())
        compose.mainClock.autoAdvance = true
    }

    /** It would drop behind the keyboard and come up again, and a chat's list lose its place. */
    @Test
    fun theKeyboardOfThePageLeavesItsFootAsItIs() {
        show()
        load()
        giveTheWindowAKeyboard(0)
        val full = session.dynamicToolbarMaxHeight
        val covered = session.visibleToolbarHeight
        assertFalse(session.isToolbarBehindKeyboard)
        giveTheWindowAKeyboard(KEYBOARD)
        assertTrue(session.isToolbarBehindKeyboard)
        // The engine takes the page to the field.
        scrollTo(200, 400)
        assertEquals(covered, session.visibleToolbarHeight)
        assertEquals(full, session.dynamicToolbarMaxHeight)
        giveTheWindowAKeyboard(0)
        assertFalse(session.isToolbarBehindKeyboard)
        assertEquals(covered, session.visibleToolbarHeight)
    }

    /** So that a page which loads before it is on the screen is not laid out anew there (FET-230). */
    @Test
    fun theEngineExpectsPagesWhereTheScreenPutsThem() {
        show()
        load()
        giveTheWindowAStatusBar(shown = true)
        val shown = compose.onNodeWithTag(ENGINE_SURFACE_TAG).fetchSemanticsNode().size
        assertEquals(PagePlace(shown.width, shown.height, session.dynamicToolbarMaxHeight), engine.pagePlace)
        assertTrue(shown.height < root().height)

        settings.current.value = BrowserSettings(compactBarStyle = CompactBarStyle.TwoRows)
        compose.waitForIdle()
        assertEquals(session.dynamicToolbarMaxHeight, engine.pagePlace?.toolbar)
    }

    @Test
    fun aPageAboveTheKeyboardIsClearOfTheNavigationBarUnderIt() {
        show()
        load()
        giveTheWindowAKeyboard(0)
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_FIND_TAG).performClick()
        giveTheWindowAKeyboard(0)
        val full = session.dynamicToolbarMaxHeight
        val covered = session.visibleToolbarHeight
        giveTheWindowAKeyboard(KEYBOARD)
        assertEquals(covered - NAVIGATION_BAR, session.visibleToolbarHeight)
        assertEquals("the page keeps its layout", full, session.dynamicToolbarMaxHeight)
        giveTheWindowAKeyboard(0)
        assertEquals(covered, session.visibleToolbarHeight)
    }

    // Scroll collapse

    @Test
    fun scrollingDownCollapsesToACenteredMiniPill() {
        show()
        load()
        scrollTo(200, 400)

        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(ADDRESS_TAG).assertDoesNotExist()
        val pill = bounds(BAR_TAG)
        assertNear(root().center.x, pill.center.x)
        assertTrue(pill.height < 48.dp.px())
    }

    @Test
    fun aPagePutBackWhereItWasLeavesTheBarAlone() {
        show()
        load()
        compose.runOnIdle { session.placeAt(600) }
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertDoesNotExist()

        scrollTo(640, 700)
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun aPageIsCoveredUntilItsSessionFirstPaints() {
        show()
        compose.runOnIdle { controller.submit("example.com", SEARCH) }
        compose.onNodeWithTag(PAGE_COVER_TAG).assertIsDisplayed()

        compose.runOnIdle { session.paint() }
        compose.onNodeWithTag(PAGE_COVER_TAG).assertDoesNotExist()

        // The engine keeps the last page up until the next one paints.
        compose.runOnIdle { controller.submit("example.org", SEARCH) }
        compose.onNodeWithTag(PAGE_COVER_TAG).assertDoesNotExist()
    }

    @Test
    fun aPageThatLoadsWithoutPaintingIsUncovered() {
        show()
        compose.runOnIdle { controller.submit("example.com", SEARCH) }
        compose.runOnIdle { session.update { it.copy(isLoading = false) } }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag(PAGE_COVER_TAG).assertDoesNotExist()
    }

    @Test
    fun whatIsInATabWhosePageNeverCameStaysCovered() {
        show()
        load()
        compose.runOnIdle { session.awaitPage("https://other.example/") }
        compose.onNodeWithTag(PAGE_COVER_TAG).assertIsDisplayed()

        compose.runOnIdle { session.stop() }
        compose.mainClock.advanceTimeBy(10_000)
        compose.onNodeWithTag(PAGE_COVER_TAG).assertIsDisplayed()
        compose.onNodeWithText("other.example").assertIsDisplayed()
    }

    @Test
    fun aLinkOnItsWayShowsItsHostRatherThanTheNewTabPage() {
        show()
        compose.runOnIdle {
            controller.openFromApp("https://example.com/")
            // As the engine reports it: nothing yet.
            session.update { it.copy(url = "", isLoading = false) }
        }
        compose.onNodeWithTag(NEW_TAB_TAG).assertDoesNotExist()
        compose.onNodeWithText("example.com").assertIsDisplayed()
        // The last tab's page stays up a moment for one that paints quickly.
        compose.mainClock.advanceTimeBy(PageStack.HOLD_MS + 100)
        compose.onNodeWithTag(PAGE_COVER_TAG).assertIsDisplayed()

        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertEditableText("https://example.com/")
    }

    @Test
    fun aLinkThatNeverStartsLoadingLeavesTheNewTabPage() {
        show()
        compose.runOnIdle {
            controller.openFromApp("https://example.com/")
            session.update { it.copy(url = "", isLoading = false) }
        }
        compose.onNodeWithTag(NEW_TAB_TAG).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(10_500)
        compose.onNodeWithTag(NEW_TAB_TAG).assertIsDisplayed()
        compose.onNodeWithTag(PAGE_COVER_TAG).assertDoesNotExist()
    }

    @Test
    fun theSideStrategyCollapsesToTheThumbsCorner() {
        show(browserSettings = BrowserSettings(collapseStrategy = CollapseStrategy.Side))
        load()
        scrollTo(200, 400)
        assertNear(root().right - GUTTER.px(), bounds(BAR_TAG).right)

        compose.runOnIdle { settings.current.value = BrowserSettings(CollapseStrategy.Side, UrlPillSide.Left) }
        compose.waitForIdle()
        assertNear(GUTTER.px(), bounds(BAR_TAG).left)
    }

    @Test
    fun theHideStrategySlidesTheBarOffScreenUntilThePageScrollsUp() {
        show(browserSettings = BrowserSettings(collapseStrategy = CollapseStrategy.Hide))
        load()
        scrollTo(200, 400)
        compose.onNodeWithTag(BAR_TAG).assertIsNotDisplayed()
        assertTrue(session.visibleToolbarHeight <= session.dynamicToolbarMaxHeight - 56.dp.px())

        scrollTo(370)
        compose.onNodeWithTag(BAR_TAG).assertIsDisplayed()
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()
    }

    @Test
    fun aTapOnTheMiniPillExpandsIt() {
        show()
        load()
        scrollTo(200, 400)
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).performClick()

        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertDoesNotExist()
        // The page asking for the bar works the same way.
        scrollTo(800)
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.runOnIdle { session.requestToolbar() }
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()
    }

    @Test
    fun expandOnlyOnTapKeepsTheBarSmallWhileThePageScrollsUp() {
        show(browserSettings = BrowserSettings(expandOnlyOnTap = true))
        load()
        scrollTo(200, 400)
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertIsDisplayed()

        scrollTo(370, 300, 120)
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(ADDRESS_TAG).assertDoesNotExist()

        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).performClick()
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()
        // It still collapses as the page scrolls down, and the top of the page still shows it.
        scrollTo(400)
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertIsDisplayed()
        scrollTo(0)
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()
    }

    @Test
    fun turningExpandOnlyOnTapOffBringsScrollingUpBack() {
        show(browserSettings = BrowserSettings(expandOnlyOnTap = true))
        load()
        scrollTo(200, 400)
        compose.runOnIdle { settings.current.value = BrowserSettings(expandOnlyOnTap = false) }
        scrollTo(370)
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()
    }

    @Test
    fun aHiddenBarComesBackOnScrollingUpEvenWithExpandOnlyOnTap() {
        show(browserSettings = BrowserSettings(collapseStrategy = CollapseStrategy.Hide, expandOnlyOnTap = true))
        load()
        scrollTo(200, 400)
        compose.onNodeWithTag(BAR_TAG).assertIsNotDisplayed()

        scrollTo(370)
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()
    }

    @Test
    fun theBarExpandsWithoutAHaptic() {
        show()
        load()
        scrollTo(200, 400)
        scrollTo(370)
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()

        scrollTo(800)
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).performClick()
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()

        compose.runOnIdle { assertEquals(emptyList<HapticFeedbackType>(), haptics.played) }
    }

    // Back and Forward

    @Test
    fun backAndForwardFloatOverALoadedPage() {
        show()
        compose.onNodeWithTag(NAV_PILL_TAG).assertDoesNotExist()

        load("https://one.example/")
        compose.onNodeWithTag(NAV_PILL_TAG).assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Forward").assertIsNotEnabled()

        load("https://two.example/")
        compose.onNodeWithTag(NAV_BACK_TAG).assertIsEnabled().performClick()
        assertEquals("https://one.example/", session.state.value.url)
        compose.onNodeWithTag(NAV_BACK_TAG).assertIsNotEnabled()

        compose.onNodeWithTag(NAV_FORWARD_TAG).assertIsEnabled().performClick()
        assertEquals("https://two.example/", session.state.value.url)
        compose.onNodeWithTag(NAV_FORWARD_TAG).assertIsNotEnabled()
    }

    @Test
    fun backAndForwardSitAboveTheStartOfThePill() {
        show()
        load()
        val nav = bounds(NAV_PILL_TAG)
        val pill = bounds(BAR_TAG)
        assertTrue("above the pill", nav.bottom < pill.top)
        assertNear(pill.left, nav.left)
        assertTrue("a small pill", nav.width < pill.width / 2)
        assertTrue("full touch targets", nav.height >= 48.dp.px() - 1f)
    }

    @Test
    fun backAndForwardStepAsideForTheOtherBarStates() {
        show()
        load()
        compose.onNodeWithTag(NAV_PILL_TAG).assertIsDisplayed()

        scrollTo(200, 400)
        compose.onNodeWithTag(NAV_PILL_TAG).assertDoesNotExist()
        scrollTo(0)
        compose.onNodeWithTag(NAV_PILL_TAG).assertIsDisplayed()

        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.onNodeWithTag(NAV_PILL_TAG).assertDoesNotExist()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag(NAV_PILL_TAG).assertIsDisplayed()

        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(NAV_PILL_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MENU_FIND_TAG).performClick()
        compose.onNodeWithTag(NAV_PILL_TAG).assertDoesNotExist()
        compose.onNodeWithTag(FIND_CLOSE_TAG).performClick()
        compose.onNodeWithTag(NAV_PILL_TAG).assertIsDisplayed()

        compose.runOnIdle { session.update { it.copy(isFullScreen = true) } }
        compose.onNodeWithTag(NAV_PILL_TAG).assertDoesNotExist()
    }

    @Test
    fun backAndForwardFlyOutToTheLeftAsThePillCollapses() {
        show()
        load()
        val atRest = bounds(NAV_PILL_TAG)

        compose.mainClock.autoAdvance = false
        compose.runOnIdle {
            session.scrollTo(200)
            session.scrollTo(400)
        }
        compose.mainClock.advanceTimeBy(FLIGHT_SAMPLE_MS)
        val leaving = bounds(NAV_PILL_TAG)
        assertTrue("flying left, at ${leaving.left}", leaving.left < atRest.left - 8.dp.px())
        assertNear(atRest.width, leaving.width)
        assertNear(atRest.top, leaving.top)

        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag(NAV_PILL_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theExpandedTierFloatsBackAndForwardAtTheEdgeAwayFromTheUrlPill() {
        show(window = TABLET)
        load()
        val nav = bounds(NAV_PILL_TAG)
        val strip = bounds(TAB_STRIP_TAG)
        assertTrue("above the strip", nav.bottom < strip.top)
        assertAtEdge(nav.left)
        assertTrue("away from the URL pill", nav.right < bounds(BAR_TAG).left)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun backAndForwardFollowTheUrlPillToTheOtherEdge() {
        show(window = TABLET, browserSettings = BrowserSettings(urlPillSide = UrlPillSide.Left))
        load()
        val nav = bounds(NAV_PILL_TAG)
        assertTrue("above the strip", nav.bottom < bounds(TAB_STRIP_TAG).top)
        assertAtEdge(root().right - nav.right)
        assertTrue("away from the URL pill", nav.left > bounds(BAR_TAG).right)
    }

    @Test
    fun backAndForwardRiseWithThePillAsASwipeLiftsIt() {
        // Dragged to the tabs, the page leaves instead.
        show(browserSettings = BrowserSettings(gestures = BarGestures(swipeUp = SwipeUp.TabSwitcher)))
        load()
        val navAtRest = bounds(NAV_PILL_TAG)
        val pillAtRest = bounds(BAR_TAG)

        compose.onNodeWithTag(BAR_TAG).performTouchInput {
            down(center)
            moveBy(Offset(0f, -40f))
            moveBy(Offset(0f, -40f))
        }
        val lift = pillAtRest.top - bounds(BAR_TAG).top
        assertTrue("the pill lifts, by $lift", lift > 8.dp.px())
        assertNear(navAtRest.top - lift, bounds(NAV_PILL_TAG).top)
        assertTrue("never underneath", bounds(NAV_PILL_TAG).bottom < bounds(BAR_TAG).top)
        compose.onNodeWithTag(BAR_TAG).performTouchInput { cancel() }
    }

    @Test
    fun theAdBlockerBannerSitsAboveBackAndForward() {
        show()
        load()
        compose.runOnIdle { engine.extensions.status.value = AdBlockerStatus.OfflineRetry(AdBlockerProblem.Network) }
        compose.waitForIdle()
        assertTrue(bounds(AD_BLOCKER_BANNER_TAG).bottom <= bounds(NAV_PILL_TAG).top)
    }

    // Tiers

    @Test
    fun theCompactTierIsTheFloatingPillWithoutATabStrip() {
        show()
        load()
        compose.onNodeWithTag(TAB_STRIP_TAG).assertDoesNotExist()
        compose.onNodeWithTag(TAB_COUNT_TAG).assertIsDisplayed()
        // The count sits on a rounded square, concentric with its button.
        compose
            .onNodeWithTag(TAB_BADGE_TAG, useUnmergedTree = true)
            .assertWidthIsEqualTo(TAB_BADGE_SIZE)
            .assertHeightIsEqualTo(TAB_BADGE_SIZE)
        val pill = bounds(BAR_TAG)
        assertNear(root().center.x, pill.center.x)
        assertNear(root().width - 2 * GUTTER.px(), pill.width)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theExpandedTierIsOneRowWithTheUrlPillOnTheRight() {
        show(window = TABLET)
        load()
        val pill = bounds(BAR_TAG)
        val strip = bounds(TAB_STRIP_TAG)
        assertTrue(strip.right < pill.left)
        assertNear(pill.bottom, strip.bottom)
        assertAtEdge(root().right - pill.right)
        compose.onNodeWithText("An article").assertIsDisplayed()
        compose.onNodeWithTag(TAB_COUNT_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theUrlPillMovesToTheLeftWhenSetThere() {
        show(window = TABLET, browserSettings = BrowserSettings(urlPillSide = UrlPillSide.Left))
        load()
        val pill = bounds(BAR_TAG)
        val strip = bounds(TAB_STRIP_TAG)
        assertTrue(pill.right < strip.left)
        assertAtEdge(pill.left)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theExpandedAddressFieldOpensInTheMiddleOfTheRow() {
        show(window = TABLET, browserSettings = BrowserSettings(urlPillSide = UrlPillSide.Left))
        load()
        val atSide = bounds(BAR_TAG).center.x

        // It glides there on the bar spring, rather than jumping.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.mainClock.advanceTimeBy(FLIGHT_SAMPLE_MS)
        val moving = bounds(BAR_TAG).center.x
        assertTrue("on its way, at $moving", moving > atSide + 8.dp.px() && moving < root().center.x - 8.dp.px())
        compose.mainClock.autoAdvance = true

        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused()
        assertNear(root().center.x, bounds(BAR_TAG).center.x)

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertAtEdge(bounds(BAR_TAG).left)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theNewTabControlStartsEditing() {
        show(window = TABLET)
        load()
        compose.onNodeWithContentDescription("New tab").performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused().assertEditableText("")
        compose.onNodeWithTag(TAB_STRIP_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theExpandedTierAsksForDesktopSites() {
        show(window = TABLET)
        load()
        assertTrue(session.state.value.desktopMode)
    }

    // Back

    @Test
    fun backGoesBackInThePageThenLeavesTheApp() {
        show()
        load("https://one.example/")
        load("https://two.example/")
        val dispatcher = compose.activity.onBackPressedDispatcher

        compose.runOnIdle { dispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals("https://one.example/", session.state.value.url)
        compose.waitForIdle()
        assertFalse("nothing left to go back to: back leaves the app", dispatcher.hasEnabledCallbacks())
    }

    @Test
    fun backClosesTheMenuBeforeGoingBack() {
        show()
        load("https://one.example/")
        load("https://two.example/")
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_TAG).assertIsDisplayed()

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag(MENU_TAG).assertDoesNotExist()
        assertEquals("https://two.example/", session.state.value.url)
    }

    @Test
    fun backLeavesPageFullscreenFirst() {
        show()
        load("https://one.example/")
        load("https://video.example/")
        compose.runOnIdle { session.update { it.copy(isFullScreen = true) } }
        compose.onNodeWithTag(BAR_TAG).assertIsNotDisplayed()

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertFalse(session.state.value.isFullScreen)
        assertEquals("https://video.example/", session.state.value.url)
        compose.onNodeWithTag(BAR_TAG).assertIsDisplayed()
    }

    // Status bar edge

    @Test
    fun aPageGetsAStatusBarEdgeButTheNewTabPageDoesNot() {
        show()
        compose.onNodeWithTag(STATUS_BAR_EDGE_TAG).assertDoesNotExist()

        load()
        compose
            .onNodeWithTag(STATUS_BAR_EDGE_TAG)
            .assertExists()
            .assertTopPositionInRootIsEqualTo(0.dp)
            .assertWidthIsEqualTo(PHONE.widthDp.dp)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }

    @Test
    fun thePageStaysClearOfTheStatusBarUntilItGoesFullscreen() {
        show()
        load()
        giveTheWindowAStatusBar(shown = true)
        compose.onNodeWithTag(ENGINE_SURFACE_TAG).assertTopPositionInRootIsEqualTo(STATUS_BAR)
        // The status bar, and the feather over the top of the page.
        compose
            .onNodeWithTag(
                STATUS_BAR_EDGE_TAG,
            ).assertHeightIsEqualTo(STATUS_BAR + FetchStatusBarEdgeDefaults.Feather)

        // In fullscreen the bars hide, but the window still knows where the status bar goes.
        compose.runOnIdle { session.update { it.copy(isFullScreen = true) } }
        giveTheWindowAStatusBar(shown = false)
        compose.onNodeWithTag(ENGINE_SURFACE_TAG).assertTopPositionInRootIsEqualTo(0.dp)

        compose.runOnIdle { session.update { it.copy(isFullScreen = false) } }
        giveTheWindowAStatusBar(shown = true)
        compose.onNodeWithTag(ENGINE_SURFACE_TAG).assertTopPositionInRootIsEqualTo(STATUS_BAR)
    }

    @Test
    fun theStatusBarEdgeStepsAsideForFullscreenAndComesBack() {
        show()
        load("https://video.example/")
        compose.runOnIdle { session.update { it.copy(isFullScreen = true) } }
        compose.onNodeWithTag(STATUS_BAR_EDGE_TAG).assertDoesNotExist()

        compose.runOnIdle { session.update { it.copy(isFullScreen = false) } }
        compose.onNodeWithTag(STATUS_BAR_EDGE_TAG).assertExists()
    }

    @Test
    fun pictureInPictureShowsThePageWithoutTheStatusBarEdge() {
        show()
        load()
        compose.runOnIdle { pictureInPicture = true }
        compose.onNodeWithTag(STATUS_BAR_EDGE_TAG).assertDoesNotExist()
        compose.onNodeWithTag(BAR_TAG).assertIsNotDisplayed()

        compose.runOnIdle { pictureInPicture = false }
        compose.onNodeWithTag(STATUS_BAR_EDGE_TAG).assertExists()
    }

    // Menu

    @Test
    fun theMenuSwitchesToTheDesktopSite() {
        show()
        load("https://two.example/")
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_DESKTOP_TAG).performClick()
        assertTrue(session.state.value.desktopMode)
        assertEquals(1, session.desktopReloads)
    }

    /**
     * Hands the page the insets of a status bar, [shown] or hidden. Robolectric's window has no
     * system bars, and redelivers its own insets whenever the bars are shown or hidden, so a test
     * hands them over again once each change has settled.
     */
    private fun giveTheWindowAStatusBar(shown: Boolean) {
        compose.waitForIdle()
        compose.runOnUiThread {
            val bar = Insets.of(0, STATUS_BAR.px().roundToInt(), 0, 0)
            val statusBars = WindowInsetsCompat.Type.statusBars()
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(statusBars, if (shown) bar else Insets.NONE)
                    .setInsetsIgnoringVisibility(statusBars, bar)
                    .setVisible(statusBars, shown)
                    .build()
            val content = compose.activity.findViewById<ViewGroup>(android.R.id.content)
            ViewCompat.dispatchApplyWindowInsets(content.getChildAt(0), insets)
        }
        compose.waitForIdle()
    }

    /** Hands the page the insets of a navigation bar, and of a keyboard over it that is [height] tall, or 0 for none. */
    private fun giveTheWindowAKeyboard(height: Int) {
        compose.waitForIdle()
        compose.runOnUiThread {
            val ime = WindowInsetsCompat.Type.ime()
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, NAVIGATION_BAR))
                    .setInsets(ime, Insets.of(0, 0, 0, height))
                    .setVisible(ime, height > 0)
                    .build()
            val content = compose.activity.findViewById<ViewGroup>(android.R.id.content)
            ViewCompat.dispatchApplyWindowInsets(content.getChildAt(0), insets)
        }
        compose.waitForIdle()
    }

    // The mini-pill's tap target merges the pill into one button, so tags are found unmerged.
    private fun bounds(tag: String): Rect =
        compose.onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot().let {
            Rect(it.left.px(), it.top.px(), it.right.px(), it.bottom.px())
        }

    private fun root(): Rect =
        compose.onRoot().getBoundsInRoot().let { Rect(it.left.px(), it.top.px(), it.right.px(), it.bottom.px()) }

    private fun Dp.px(): Float = value * compose.activity.resources.displayMetrics.density

    /** Within the gutter of the window's edge, plus whatever system inset sits there. */
    private fun assertAtEdge(gap: Float) =
        assertTrue("gap $gap", gap >= GUTTER.px() - 1f && gap <= (GUTTER + 8.dp).px())

    private fun SemanticsNodeInteraction.assertEditableText(text: String) =
        this.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(text)))

    private fun assertNear(
        expected: Float,
        actual: Float,
    ) = assertTrue("expected $expected, was $actual", abs(expected - actual) <= 1.5f.dp.px())

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)

        const val SEARCH = "https://search.example/?q=%s"

        /** Into a bar spring's move: the Back / Forward pill's flight out, the field's glide to the middle. */
        const val FLIGHT_SAMPLE_MS = 80L
        val GUTTER = 16.dp
        val STATUS_BAR = 32.dp
        const val NAVIGATION_BAR = 48
        const val KEYBOARD = 300
    }
}
