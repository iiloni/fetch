package org.iloni.fetch.ui.devconsole

import android.content.ClipDescription
import android.content.ClipboardManager
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.allViews
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchRadii
import org.iloni.fetch.core.design.FetchSpacing
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.FetchTypography
import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.ConsoleLevel
import org.iloni.fetch.core.engine.DevConsoleEvent
import org.iloni.fetch.core.engine.EvalResult
import org.iloni.fetch.core.engine.HttpHeader
import org.iloni.fetch.core.engine.NetworkEntry
import org.iloni.fetch.core.engine.StorageArea
import org.iloni.fetch.core.engine.StorageOutcome
import org.iloni.fetch.core.engine.StorageRead
import org.iloni.fetch.core.engine.StoredCookie
import org.iloni.fetch.core.engine.StoredItem
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.keyboardMayLearn
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.Fold
import org.iloni.fetch.tier.FoldOrientation
import org.iloni.fetch.tier.FoldState
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.browser.MENU_BOOKMARKS_TAG
import org.iloni.fetch.ui.browser.MENU_SPLIT_TAG
import org.iloni.fetch.ui.browser.MENU_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.LIBRARY_SEARCH_TAG
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.split.SPLIT_DIVIDER_TAG
import org.iloni.fetch.ui.tabs.TAB_PICK_CANCEL_TAG
import org.iloni.fetch.ui.window.PARK_HANDLE_TAG
import org.iloni.fetch.ui.window.ScreenEdge
import org.iloni.fetch.ui.window.WINDOW_GRIP_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** The dev console over the browser: where it is, what it follows, and what it makes way for. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w750dp-h960dp")
class DevConsoleScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val bridge = engine.devConsole
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository(BrowserSettings(developerMode = true, devConsoleEnabled = true))
    private var window by mutableStateOf(PHONE)
    private var covered by mutableStateOf(false)
    private var fontScale by mutableFloatStateOf(1f)
    private var direction by mutableStateOf(LayoutDirection.Ltr)

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(
        geometry: WindowGeometry = PHONE,
        fontScale: Float = 1f,
    ) {
        window = geometry
        this.fontScale = fontScale
        bridge.setEnabled(settings.current.value.isDevConsoleOn)
        val library = fakeLibrary()
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, this.fontScale),
                LocalLayoutDirection provides direction,
            ) {
                FetchTheme {
                    BrowserScreen(
                        controller = controller,
                        settings = settings,
                        window = window,
                        shortcuts = FakeShortcutRepository(),
                        library = library,
                        covered = covered,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun load(url: String = "https://example.com/"): FakeEngineSession {
        compose.runOnIdle {
            controller.openSession().loadUrl(url)
            engine.session.finishLoading(title = "A page")
        }
        compose.waitForIdle()
        return engine.session
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun toggle() {
        tap(MENU_BUTTON_TAG)
        tap(MENU_DEV_CONSOLE_TAG)
    }

    private fun park() {
        compose.onNodeWithContentDescription("Dev console options").performClick()
        compose.onNodeWithText("Park at the edge").performClick()
        settle()
    }

    private fun showOpen(geometry: WindowGeometry = PHONE): FakeEngineSession {
        show(geometry)
        val session = load()
        toggle()
        return session
    }

    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun log(
        text: String,
        level: ConsoleLevel = ConsoleLevel.Log,
    ) {
        compose.runOnIdle { bridge.tell(DevConsoleEvent.Logged(listOf(entry(text, level)))) }
        settle()
    }

    /** Past the next time that the list is brought up to date, or that something is waited for. */
    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    private fun assertOpen() {
        compose.onNodeWithTag(DEV_CONSOLE_TAG).assertIsDisplayed()
        compose.onNodeWithTag(PARK_HANDLE_TAG).assertDoesNotExist()
    }

    private fun assertParked() {
        compose.onNodeWithTag(DEV_CONSOLE_TAG).assertDoesNotExist()
        compose.onNodeWithTag(PARK_HANDLE_TAG).assertIsDisplayed()
    }

    private fun assertGone() {
        compose.onNodeWithTag(DEV_CONSOLE_TAG).assertDoesNotExist()
        compose.onNodeWithTag(PARK_HANDLE_TAG).assertDoesNotExist()
    }

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun giveAKeyboard(height: Dp) {
        compose.waitForIdle()
        compose.runOnUiThread {
            val ime = WindowInsetsCompat.Type.ime()
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(ime, Insets.of(0, 0, 0, (height.value * compose.density.density).roundToInt()))
                    .setVisible(ime, height > 0.dp)
                    .build()
            val content = compose.activity.findViewById<ViewGroup>(android.R.id.content)
            ViewCompat.dispatchApplyWindowInsets(content.getChildAt(0), insets)
        }
        settle()
    }

    /** As a field in the page does, which is a view of its own to Compose. */
    private fun focusThePage() {
        compose.runOnUiThread {
            val page = View(compose.activity).apply { isFocusableInTouchMode = true }
            compose.activity.findViewById<ViewGroup>(android.R.id.content).addView(page, 1, 1)
            assertTrue(page.requestFocus())
        }
        settle()
    }

    /** The first row in sight, and where it is. */
    private fun SemanticsNodeInteraction.topRow(): Pair<String, Float> =
        fetchSemanticsNode()
            .children
            .filter { it.boundsInRoot.height > 0 }
            .minBy { it.boundsInRoot.top }
            .let { it.config[SemanticsProperties.Text].first().text to it.positionInRoot.y }

    @Test
    fun withEitherSwitchOffThereIsNothingOfIt() {
        for (off in listOf(BrowserSettings(developerMode = true), BrowserSettings(devConsoleEnabled = true))) {
            settings.current.value = off
            if (engine.sessions.isEmpty()) {
                show()
                load()
            }
            tap(MENU_BUTTON_TAG)
            compose.onNodeWithTag(MENU_TAG).assertIsDisplayed()
            compose.onNodeWithTag(MENU_DEV_CONSOLE_TAG).assertDoesNotExist()
            back()
        }
        assertGone()
        assertEquals(emptyList<Any>(), bridge.attachments)
    }

    @Test
    fun turningItOffClosesItAndEndsIt() {
        showOpen()
        compose.runOnIdle {
            settings.current.value = settings.current.value.copy(developerMode = false)
            bridge.setEnabled(false)
        }
        settle()
        assertGone()
        assertNull(bridge.attached)

        // Its own switch is as it was, and it comes back closed.
        compose.runOnIdle {
            settings.current.value = settings.current.value.copy(developerMode = true)
            bridge.setEnabled(true)
        }
        settle()
        assertGone()
        assertNull(bridge.attached)
    }

    @Test
    fun itLooksAtThePageWhileOpenOrParkedAlone() {
        show()
        val session = load()
        assertNull(bridge.attached)
        toggle()
        assertOpen()
        assertEquals(session, bridge.attached)
        park()
        assertParked()
        log("while parked")
        tap(PARK_HANDLE_TAG)
        compose.onNodeWithText("while parked").assertIsDisplayed()
        toggle()
        assertGone()
        settle()
        assertNull(bridge.attached)
        toggle()
        compose.onNodeWithText("while parked").assertDoesNotExist()
        assertEquals(listOf(session, session), bridge.attachments)
    }

    @Test
    fun onAPhoneItIsAtTheTopAndThePageBelowStaysInUse() {
        showOpen()
        val root = bounds(DEV_CONSOLE_TAG)
        assertTrue("$root", root.bottom < compose.activity.window.decorView.height * 0.6f)
        assertTrue(
            compose
                .onNodeWithTag(ADDRESS_TAG)
                .fetchSemanticsNode()
                .boundsInRoot.top > root.bottom,
        )
        tap(ADDRESS_TAG)
        // The address has the screen while it is typed.
        compose.onNodeWithTag(DEV_CONSOLE_TAG).assertDoesNotExist()
        back()
        assertOpen()
    }

    @Test
    fun foldingAndUnfoldingKeepItWithWhatItHas() {
        showOpen()
        log("kept")
        compose.onNodeWithTag(DEV_CONSOLE_INPUT_TAG).performTextInput("a + b")
        val top = bounds(DEV_CONSOLE_TAG)

        compose.runOnIdle { window = INNER }
        settle()
        assertOpen()
        val side = bounds(DEV_CONSOLE_TAG)
        assertTrue("$top then $side", side.height > top.height && side.width < top.width)
        compose.onNodeWithText("kept").assertIsDisplayed()
        compose.onNodeWithText("a + b").assertIsDisplayed()

        park()
        assertParked()
        compose.runOnIdle { window = PHONE }
        settle()
        assertParked()
        tap(PARK_HANDLE_TAG)
        assertOpen()
        compose.onNodeWithText("kept").assertIsDisplayed()
        assertEquals(1, bridge.attachments.size)
    }

    @Test
    fun aPhoneOnItsSideHasItAtTheSide() {
        assertEquals(
            ScreenEdge.Right,
            devConsoleEdge(
                WindowGeometry(widthDp = 914f, heightDp = 411f),
                UrlPillSide.Right,
                isAcross = false,
            ),
        )
        assertEquals(
            ScreenEdge.Top,
            devConsoleEdge(PHONE, UrlPillSide.Right, isAcross = true),
        )
    }

    @Test
    fun itMovesToTheOtherSideForAPaneBehindIt() {
        showOpen(INNER)
        val before = bounds(DEV_CONSOLE_TAG)
        compose.onNodeWithContentDescription("Dev console options").performClick()
        compose.onNodeWithText("Move to the other side").performClick()
        settle()
        val after = bounds(DEV_CONSOLE_TAG)
        assertTrue("$before then $after", after.right < before.right && after.left < before.left)
    }

    @Test
    fun backClosesWhatIsOpenInItThenParksItThenIsThePages() {
        val session = showOpen()
        load("https://example.com/next")
        compose.onNodeWithContentDescription("Search messages").performClick()
        compose.onNodeWithContentDescription("Close search").assertIsDisplayed()
        back()
        compose.onNodeWithContentDescription("Close search").assertDoesNotExist()
        assertOpen()
        back()
        assertParked()
        assertEquals("https://example.com/next", session.state.value.url)
        back()
        assertParked()
        assertEquals("https://example.com/", session.state.value.url)
    }

    @Test
    fun anotherTabHasItsOwnLogAndNothingOfTheLast() {
        val first = showOpen()
        log("the first's")
        lateinit var id: String
        compose.runOnIdle {
            id = controller.tabs.value.activeTabId!!
            controller.openTab("https://second.example/")
            engine.session.finishLoading()
        }
        settle()
        compose.onNodeWithText("the first's").assertDoesNotExist()
        assertEquals(engine.session, bridge.attached)
        log("the second's")
        compose.runOnIdle { controller.selectTab(id) }
        settle()
        compose.onNodeWithText("the second's").assertDoesNotExist()
        compose.onNodeWithText("the first's").assertDoesNotExist()
        assertEquals(first, bridge.attached)
    }

    @Test
    fun itGoesWithTheFocusedPane() {
        show(INNER)
        load()
        lateinit var first: String
        lateinit var second: String
        compose.runOnIdle {
            first = controller.tabs.value.activeTabId!!
            controller.openTab("https://second.example/")
            engine.session.finishLoading()
            second = controller.tabs.value.activeTabId!!
            controller.openInSplit(first, SplitSlot.First)
        }
        compose.waitForIdle()
        toggle()
        compose.runOnIdle { controller.selectTab(second) }
        settle()
        assertEquals(controller.session.value, bridge.attached)
        compose.runOnIdle { controller.selectTab(first) }
        settle()
        assertOpen()
        assertEquals(controller.session.value, bridge.attached)
        assertEquals(engine.sessions.first(), bridge.attached)
    }

    @Test
    fun overTwoPanesOnAPhoneTheirHandleIsAwayWhileItIsOpen() {
        show()
        load()
        compose.runOnIdle {
            val first = controller.tabs.value.activeTabId!!
            controller.openTab("https://second.example/")
            engine.session.finishLoading()
            controller.openPair(first, controller.tabs.value.activeTabId!!)
        }
        settle()
        val between = bounds(SPLIT_DIVIDER_TAG)
        toggle()
        settle()
        assertOpen()
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).assertDoesNotExist()

        park()
        assertParked()
        assertEquals(between, bounds(SPLIT_DIVIDER_TAG))
    }

    @Test
    fun aPrivateTabsEntriesAndCodeGoWithIt() {
        show()
        load()
        compose.runOnIdle {
            controller.openTab("https://private.example/", isPrivate = true)
            engine.session.finishLoading()
        }
        compose.waitForIdle()
        toggle()
        log("private entry")
        compose.onNodeWithTag(DEV_CONSOLE_INPUT_TAG).performClick()
        assertFalse(compose.keyboardMayLearn())
        compose.onNodeWithTag(DEV_CONSOLE_INPUT_TAG).performTextInput("privateCode()")
        compose.onNodeWithTag(DEV_CONSOLE_INPUT_TAG).performImeAction()
        settle()
        compose.onNodeWithText("privateCode()").assertIsDisplayed()
        compose.onNodeWithTag(DEV_CONSOLE_INPUT_TAG).performTextInput("draft")

        compose.runOnIdle { controller.closeAllPrivateTabs() }
        settle()
        assertOpen()
        for (text in listOf("private entry", "privateCode()", "draft")) {
            compose.onNodeWithText(text).assertDoesNotExist()
        }
        compose.onNodeWithContentDescription("Older code").assertDoesNotExist()
        compose.onNodeWithTag(DEV_CONSOLE_INPUT_TAG).performClick()
        assertTrue(compose.keyboardMayLearn())
    }

    @Test
    fun whatIsCopiedInPrivateIsMarkedSensitive() {
        show()
        load()
        compose.runOnIdle {
            controller.openTab("https://private.example/", isPrivate = true)
            engine.session.finishLoading()
        }
        compose.waitForIdle()
        toggle()
        log("private \u202Eentry")
        compose.onNodeWithTag(DEV_CONSOLE_ROW_TAG).performClick()
        compose.onNodeWithText("Copy").performClick()
        compose.runOnIdle {
            val clip = compose.activity.getSystemService(ClipboardManager::class.java).primaryClip!!
            assertEquals("private <U+202E>entry", clip.getItemAt(0).text)
            assertTrue(clip.description.extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
        }
    }

    @Test
    fun codeRunsInThePageAndComesBack() {
        val session = showOpen()
        bridge.answers["1 + 1"] = EvalResult.Value(number("2"))
        compose.onNodeWithTag(DEV_CONSOLE_RUN_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(DEV_CONSOLE_INPUT_TAG).performTextInput("1 + 1 ")
        compose.onNodeWithTag(DEV_CONSOLE_RUN_TAG).assertIsEnabled().performClick()
        settle()
        assertEquals(session, bridge.attached)
        assertEquals(listOf("1 + 1"), bridge.evaluated)
        compose.onNodeWithText("1 + 1").assertIsDisplayed()
        compose.onNodeWithText("2").assertIsDisplayed()
        compose.onNodeWithContentDescription("Older code").performClick()
        compose.onAllNodesWithText("1 + 1").assertCountEquals(2)
    }

    @Test
    fun errorsAreCountedOnTheHandleAndInTheirFilter() {
        showOpen()
        log("bad", ConsoleLevel.Error)
        log("fine")
        compose.onNodeWithText("Errors 1").performClick()
        compose.onNodeWithText("Errors 1").assertIsSelected()
        compose.onNodeWithText("fine").assertDoesNotExist()
        compose.onNodeWithText("bad").assertIsDisplayed()
        park()
        compose.onNodeWithContentDescription("Dev console, 1 error, parked").assertIsDisplayed()
    }

    @Test
    fun withNothingYetItOffersToReload() {
        val session = showOpen()
        compose.onNodeWithText("No messages yet").assertIsDisplayed()
        compose.onNodeWithText("Reload page").performClick()
        compose.runOnIdle { assertEquals(1, session.reloads) }
    }

    @Test
    fun oneThatEndedByItselfSaysSoAndTriesAgain() {
        showOpen()
        log("before")
        compose.runOnIdle { bridge.setEnabled(false) }
        settle()
        compose.onNodeWithText("The console has stopped").assertIsDisplayed()
        compose.onNodeWithText("before").assertIsDisplayed()
        compose.runOnIdle { bridge.setEnabled(true) }
        compose.onNodeWithText("Try again").performClick()
        settle()
        compose.onNodeWithText("The console has stopped").assertDoesNotExist()
        log("after")
        compose.onNodeWithText("before").assertIsDisplayed()
        compose.onNodeWithText("after").assertIsDisplayed()
    }

    @Test
    fun aPageThatCrashesIsNoted() {
        showOpen()
        log("before")
        compose.runOnIdle {
            bridge.tell(DevConsoleEvent.Interrupted)
            bridge.tell(DevConsoleEvent.Attached)
        }
        settle()
        compose.onNodeWithText("The page's process ended").assertIsDisplayed()
        compose.onNodeWithText("before").assertIsDisplayed()
    }

    @Test
    fun fullScreenVideoSettingsAndTheSwitcherHaveTheScreenAndItComesBack() {
        val session = showOpen()
        log("kept")
        compose.runOnIdle { session.update { it.copy(isFullScreen = true) } }
        settle()
        assertGone()
        log("meanwhile")
        compose.runOnIdle { session.update { it.copy(isFullScreen = false) } }
        settle()
        compose.onNodeWithText("meanwhile").assertIsDisplayed()

        compose.runOnIdle { covered = true }
        settle()
        assertGone()
        compose.runOnIdle { covered = false }
        settle()
        assertOpen()

        tap(TAB_COUNT_TAG)
        settle()
        assertGone()
        back()
        settle()
        compose.onNodeWithText("kept").assertIsDisplayed()
        assertEquals(1, bridge.attachments.size)
    }

    @Test
    fun itMakesWayWhileTheOtherTabOfASplitViewIsChosen() {
        show()
        load()
        compose.runOnIdle {
            controller.openTab("https://second.example/")
            engine.session.finishLoading()
        }
        toggle()
        assertOpen()
        tap(MENU_BUTTON_TAG)
        tap(MENU_SPLIT_TAG)
        settle()
        compose.onNodeWithTag(TAB_PICK_CANCEL_TAG).assertIsDisplayed()
        assertGone()
        tap(TAB_PICK_CANCEL_TAG)
        settle()
        assertOpen()
    }

    @Test
    fun itsOwnKeyboardLeavesItAndThePagesHasItMakeWay() {
        showOpen()
        compose.onNodeWithTag(DEV_CONSOLE_INPUT_TAG).performClick()
        giveAKeyboard(340.dp)
        assertOpen()
        val root = compose.activity.findViewById<ViewGroup>(android.R.id.content).height
        val keyboard = root - 340 * compose.density.density
        assertTrue(bounds(DEV_CONSOLE_INPUT_TAG).bottom <= keyboard)
        compose.onNodeWithTag(DEV_CONSOLE_INPUT_TAG).assertIsDisplayed()

        giveAKeyboard(0.dp)
        assertOpen()
        focusThePage()
        giveAKeyboard(600.dp)
        assertGone()
        giveAKeyboard(0.dp)
        assertOpen()
    }

    @Test
    fun aLinkFromAnotherAppParksIt() {
        showOpen()
        compose.runOnIdle { controller.openFromApp("https://sent.example/") }
        settle()
        assertParked()
    }

    @Test
    fun aLibraryWindowTakesItsPlaceBesideThePage() {
        showOpen(INNER)
        tap(MENU_BUTTON_TAG)
        tap(MENU_BOOKMARKS_TAG)
        settle()
        assertGone()
        back()
        settle()
        assertOpen()
    }

    @Test
    fun theListFollowsTheNewestUntilTheUserLooksBack() {
        showOpen()
        compose.runOnIdle { bridge.tell(DevConsoleEvent.Logged(List(200) { entry("line $it") })) }
        settle()
        compose.onNodeWithText("line 199").assertIsDisplayed()
        log("line 200")
        compose.onNodeWithText("line 200").assertIsDisplayed()

        compose.onNodeWithTag(DEV_CONSOLE_LIST_TAG).performTouchInput { swipeDown() }
        settle()
        compose.onNodeWithText("line 200").assertIsNotDisplayed()
        val before = compose.onNodeWithTag(DEV_CONSOLE_LIST_TAG).topRow()
        log("line 201")
        assertEquals(before, compose.onNodeWithTag(DEV_CONSOLE_LIST_TAG).topRow())
        compose.onNodeWithText("line 201").assertIsNotDisplayed()
        compose.onNodeWithContentDescription("Go to the newest message").performClick()
        settle()
        compose.onNodeWithText("line 201").assertIsDisplayed()
    }

    @Test
    fun aSwipeUpParksItFromAnywhereButAListWithMoreToShow() {
        showOpen()
        val places =
            mapOf(
                "the empty tab" to compose.onNodeWithText("No messages yet"),
                "the filters" to compose.onNodeWithText("Errors"),
                "the line for code" to compose.onNodeWithTag(DEV_CONSOLE_INPUT_TAG),
            )
        for ((place, node) in places) {
            node.performTouchInput { swipeUp(startY = centerY, endY = centerY - 400) }
            settle()
            compose.onNodeWithTag(DEV_CONSOLE_TAG).assertDoesNotExist()
            assertTrue(
                place,
                compose
                    .onNodeWithTag(PARK_HANDLE_TAG)
                    .fetchSemanticsNode()
                    .size.height > 0,
            )
            tap(PARK_HANDLE_TAG)
            assertOpen()
        }
        compose.runOnIdle { bridge.tell(DevConsoleEvent.Logged(List(200) { entry("line $it") })) }
        settle()
        // It stands at the newest, with nowhere further to go.
        compose.onNodeWithTag(DEV_CONSOLE_LIST_TAG).performTouchInput { swipeDown() }
        settle()
        val back = compose.onNodeWithTag(DEV_CONSOLE_LIST_TAG).topRow()
        compose.onNodeWithTag(DEV_CONSOLE_LIST_TAG).performTouchInput { swipeUp() }
        settle()
        assertNotEquals(back, compose.onNodeWithTag(DEV_CONSOLE_LIST_TAG).topRow())
        assertOpen()
        compose.onNodeWithTag(DEV_CONSOLE_LIST_TAG).performScrollToIndex(199)
        compose.onNodeWithTag(DEV_CONSOLE_LIST_TAG).performTouchInput { swipeUp() }
        settle()
        assertParked()
        tap(PARK_HANDLE_TAG)
        compose.onNodeWithText("Console").performTouchInput {
            swipeUp(
                startY = centerY,
                endY = centerY - 400,
            )
        }
        settle()
        assertParked()
    }

    /** How far the tabs go, and where the menu's button begins, on a small phone. */
    private fun endOfTabs(fontScale: Float): Pair<Float, Float> {
        show(WindowGeometry(widthDp = 360f, heightDp = 780f), fontScale)
        load()
        toggle()
        val storage = compose.onNodeWithText("Storage").fetchSemanticsNode()
        val more = compose.onNodeWithContentDescription("Dev console options").fetchSemanticsNode().boundsInRoot
        return storage.positionInRoot.x + storage.size.width to more.left
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun threeTabsFitASmallPhone() {
        val (end, room) = endOfTabs(fontScale = 1f)
        assertTrue("$end of $room", end <= room)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun largeTextIsWholeInTheTabs() {
        endOfTabs(fontScale = 2f)
        val name = compose.onNodeWithText("Console", useUnmergedTree = true).fetchSemanticsNode()
        val line =
            with(Density(compose.density.density, 2f)) {
                FetchTypography.Default.label.lineHeight
                    .toPx()
            }
        assertTrue("${name.size}", name.size.height >= line)
        assertEquals(name.size.height.toFloat(), name.boundsInRoot.height, 1f)
        compose.onNodeWithText("Storage").performScrollTo().performClick()
        settle()
        val last = compose.onNodeWithText("Storage").assertIsSelected().fetchSemanticsNode()
        assertEquals(last.size.width.toFloat(), last.boundsInRoot.width, 1f)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun theFillOfTheChosenTabFadesToTheNext() {
        endOfTabs(fontScale = 1f)
        settle()

        // Left of the name, halfway up. How much of the accent it has, as the glass itself is not the same everywhere.
        fun tintOf(tab: String): Float {
            val picture = compose.onNodeWithText(tab).captureToImage().toPixelMap()
            return picture[picture.width / 30, picture.height / 2].run { blue - red }
        }
        val chosen = tintOf("Console")
        val other = tintOf("Network")
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Network").performClick()
        compose.mainClock.advanceTimeBy(80)
        val between = tintOf("Network")
        compose.mainClock.autoAdvance = true
        settle()
        val then = tintOf("Network")
        assertTrue("$other, $between, $then", between > other && then > between)
        assertTrue("$chosen, ${tintOf("Console")}", tintOf("Console") < chosen / 2)
    }

    /** The fill of the chosen tab is inside the window's edge with some air, 2 dp of it at the round corners, where large text makes it high. */
    private fun assertFillIsInside(tab: String) {
        val panel = bounds(DEV_CONSOLE_TAG)
        // Of the first of its modifiers, which is all of the fill: the node itself is only the name.
        val name = compose.onNodeWithText(tab, useUnmergedTree = true).fetchSemanticsNode()
        val row = compose.onNode(hasContentDescription("Dev console") and inConsole).fetchSemanticsNode().boundsInRoot
        val fill =
            name.layoutInfo
                .getModifierInfo()
                .first()
                .coordinates
                .boundsInRoot()
                .intersect(row)
        val where = "$tab at $fontScale, $direction: $fill in $panel"
        val radii = FetchRadii()
        with(compose.density) {
            // From the middle of the corner's curve to that of the fill's, where they are not past each other.
            val apart = (radii.dockedSheet - radii.control).toPx()
            val across = (apart - minOf(fill.left - panel.left, panel.right - fill.right)).coerceAtLeast(0f)
            val down = (apart - (fill.top - panel.top)).coerceAtLeast(0f)
            val air = apart - hypot(across, down)
            assertTrue("$where, ${air.toDp()} of air", air >= 2.dp.toPx())
            assertTrue(where, fill.top - panel.top >= 4.dp.toPx())
            assertTrue(where, fill.width > 0 && fill.height > 0)
        }
    }

    private fun assertFillsAreInside() {
        for (way in LayoutDirection.entries) {
            for (scale in listOf(1f, 2f)) {
                direction = way
                fontScale = scale
                settle()
                for (tab in listOf("Network", "Storage", "Console")) {
                    // Large text leaves no room for all of them, so it can be out of a finger's reach until the row is scrolled.
                    compose.onNodeWithText(tab).performSemanticsAction(SemanticsActions.OnClick)
                    settle()
                    assertFillIsInside(tab)
                }
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun theFillOfATabStaysInsideTheRoundCorner() {
        showOpen(WindowGeometry(widthDp = 360f, heightDp = 780f))
        assertFillsAreInside()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w640dp-h360dp-xhdpi")
    fun theFillOfATabStaysInsideANarrowWindowAtTheSide() {
        showOpen(WindowGeometry(widthDp = 640f, heightDp = 360f))
        assertFillsAreInside()
        val width = with(compose.density) { bounds(DEV_CONSOLE_TAG).width.toDp() }
        assertTrue("$width", width <= 330.dp)
    }

    @Test
    fun theHeaderHasNoHostAndIsAHeadingThatCanPark() {
        showOpen()
        compose.onNode(hasText("example.com") and inConsole).assertDoesNotExist()
        val header = compose.onNode(hasContentDescription("Dev console") and inConsole).fetchSemanticsNode().config
        assertTrue(SemanticsProperties.Heading in header)
        val action = header[SemanticsActions.CustomActions].single { it.label == "Park at the edge" }
        compose.runOnIdle { action.action() }
        settle()
        assertParked()
    }

    private fun makeItSmallest() {
        compose.onNodeWithTag(WINDOW_GRIP_TAG).performTouchInput {
            swipeUp(startY = centerY, endY = centerY - 100.dp.toPx(), durationMillis = 2_000)
        }
        settle()
        assertOpen()
    }

    /** With text as high as it is on a device, which it is not without the real graphics. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun atItsSmallestItStillShowsSeveralMessages() {
        showOpen()
        compose.runOnIdle { bridge.tell(DevConsoleEvent.Logged(List(50) { entry("line $it") })) }
        settle()
        makeItSmallest()
        val rows = compose.onAllNodesWithTag(DEV_CONSOLE_ROW_TAG).fetchSemanticsNodes()
        val inSight = rows.count { it.boundsInRoot.height >= it.size.height / 2 }
        val where = rows.map { "${it.boundsInRoot} of ${it.size}" }
        assertTrue("$inSight in ${bounds(DEV_CONSOLE_LIST_TAG)}: $where", inSight >= 3)
    }

    @Test
    fun aShortListIsOnlyAsHighAsItsRows() {
        showOpen()
        log("first")
        val one = bounds(DEV_CONSOLE_LIST_TAG)
        log("second")
        val two = bounds(DEV_CONSOLE_LIST_TAG)
        assertTrue("$one, then $two", two.height > one.height * 1.5f)
        assertTrue("$two", two.bottom < bounds(DEV_CONSOLE_INPUT_TAG).top - one.height)
    }

    @Test
    fun parkedItLeavesTheStatusBarWhichOnlyAVideoHides() {
        fun assertStatusBar(isAskedFor: Boolean) = assertEquals(isAskedFor, statusBarAskedFor())
        val session = showOpen()
        assertStatusBar(true)
        park()
        assertParked()
        assertStatusBar(true)
        compose.runOnIdle { session.update { it.copy(isFullScreen = true) } }
        settle()
        compose.onNodeWithTag(PARK_HANDLE_TAG).assertDoesNotExist()
        assertStatusBar(false)
        compose.runOnIdle { session.update { it.copy(isFullScreen = false) } }
        settle()
        assertParked()
        assertStatusBar(true)
    }

    /** What Fetch asks of the system, which has no bars here. */
    private fun statusBarAskedFor(): Boolean =
        compose.runOnUiThread {
            val controller = compose.activity.window.insetsController
            val types = ReflectionHelpers.callInstanceMethod<Int>(controller, "getRequestedVisibleTypes")
            types and WindowInsetsCompat.Type.statusBars() != 0
        }

    @Test
    fun aNewTabPageHasNothingToOpenItFor() {
        show()
        compose.runOnIdle { controller.openNewTabPage(false) }
        settle()
        tap(MENU_BUTTON_TAG)
        compose.onNodeWithTag(MENU_DEV_CONSOLE_TAG).assertIsNotEnabled()
        back()
    }

    private fun ask(vararg entries: NetworkEntry) {
        compose.runOnIdle { bridge.tell(DevConsoleEvent.Requested(entries.toList())) }
        settle()
    }

    private fun showNetwork(geometry: WindowGeometry = PHONE) {
        showOpen(geometry)
        compose.onNodeWithText("Network").performClick()
        settle()
    }

    private fun copied(item: String): String {
        compose.onNodeWithContentDescription("Copy").performClick()
        compose.onNodeWithText(item).performClick()
        settle()
        return compose.runOnIdle {
            val clip = compose.activity.getSystemService(ClipboardManager::class.java).primaryClip!!
            clip.getItemAt(0).text.toString()
        }
    }

    @Test
    fun eachTabHasItsOwnListAndBothListen() {
        showNetwork()
        compose.onNodeWithText("Network").assertIsSelected()
        compose.onNodeWithText("No requests yet").assertIsDisplayed()
        log("meanwhile")
        ask(request("a", "https://api.example/items?page=2", code = 200))
        compose.onNodeWithText("GET /items?page=2").assertIsDisplayed()
        compose.onNodeWithText("1 request").assertIsDisplayed()
        compose.onNodeWithText("Console").performClick()
        compose.onNodeWithText("meanwhile").assertIsDisplayed()
        compose.onNodeWithText("GET /items?page=2").assertDoesNotExist()

        compose.onNodeWithText("Network").performClick()
        compose.runOnIdle { window = INNER }
        settle()
        compose.onNodeWithText("GET /items?page=2").assertIsDisplayed()
    }

    @Test
    fun requestsAreFilteredAndSearched() {
        showNetwork(INNER)
        ask(
            request("a", "https://api.example/good", code = 200),
            request("b", "https://api.example/missing", code = 404),
        )
        compose.onNodeWithText("Errors 1").performClick()
        compose.onNodeWithText("GET /good").assertDoesNotExist()
        compose.onNodeWithText("GET /missing").assertIsDisplayed()
        compose.onNodeWithText("1 of 2 requests").assertIsDisplayed()
        compose.onNodeWithText("All").performClick()
        compose.onNodeWithContentDescription("Search addresses").performClick()
        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).performTextInput("good")
        settle()
        compose.onNodeWithText("GET /missing").assertDoesNotExist()
        compose.onNodeWithText("GET /good").assertIsDisplayed()
    }

    @Test
    fun aRequestOpensWithAllThatIsKnownOfIt() {
        showNetwork(INNER)
        bridge.bodies["a"] = CapturedText("{\"name\":\"ada\"}", isCut = true)
        ask(
            request("a", "https://api.example/save", code = 201).copy(
                method = "POST",
                statusLine = "HTTP/2 201 Created",
                payload = CapturedText("sent=1"),
                requestHeaders = listOf(HttpHeader("Cookie", "s=1")),
                responseHeaders = listOf(HttpHeader("X-Turned", "\u202Eback")),
                hasResponseBody = true,
            ),
        )
        compose.onNodeWithText("POST /save").performClick()
        settle()
        compose.onNodeWithText("HTTP/2 201 Created", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Headers").performClick()
        compose.onNodeWithText("X-Turned: <U+202E>back").assertIsDisplayed()
        compose.onNodeWithText("Cookie: s=1").assertIsDisplayed()
        compose.onNodeWithText("Payload").performClick()
        compose.onNodeWithText("sent=1").assertIsDisplayed()
        compose.onNodeWithText("Response").performClick()
        compose.onNodeWithText("  \"name\": \"ada\"").assertIsDisplayed()
        compose.onNodeWithText("Cut short", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Show as sent").performClick()
        compose.onNodeWithText("{\"name\":\"ada\"}").assertIsDisplayed()

        assertEquals("https://api.example/save", copied("Copy URL"))
        assertEquals("{\"name\":\"ada\"}", copied("Copy response"))
        assertTrue(copied("Copy as cURL").startsWith("curl 'https://api.example/save'"))
    }

    @Test
    fun backClosesARequestThenTheSearchThenParks() {
        showNetwork()
        ask(request("a", code = 200))
        compose.onNodeWithContentDescription("Search addresses").performClick()
        compose.onNodeWithTag(DEV_CONSOLE_REQUEST_TAG).performClick()
        settle()
        compose.onNodeWithTag(DEV_CONSOLE_DETAIL_TAG).assertIsDisplayed()
        back()
        compose.onNodeWithTag(DEV_CONSOLE_DETAIL_TAG).assertDoesNotExist()
        compose.onNodeWithContentDescription("Close search").assertIsDisplayed()
        back()
        compose.onNodeWithContentDescription("Close search").assertDoesNotExist()
        assertOpen()
        back()
        assertParked()
    }

    @Test
    fun aRequestAndTheListGiveWayToEachOtherWithAFade() {
        showNetwork()
        ask(request("a", "https://api.example/a", code = 200))
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("GET /a").performClick()
        compose.mainClock.advanceTimeBy(80)
        compose.onNodeWithTag(DEV_CONSOLE_DETAIL_TAG).assertExists()
        // On its way out, it is seen but no longer there for anything else.
        compose.onNodeWithTag(DEV_CONSOLE_REQUESTS_TAG).assertDoesNotExist()
        val grip = bounds(WINDOW_GRIP_TAG)
        compose.mainClock.autoAdvance = true
        settle()
        assertEquals(grip, bounds(WINDOW_GRIP_TAG))
        compose.onNodeWithText("https://api.example/a").assertIsDisplayed()
    }

    /** What is on its way out is kept by what draws it, which another tab's page must not come up behind. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun nothingOfATabFadesOutOverAnother() {
        showNetwork()
        ask(request("a", "https://api.example/a", code = 200))
        compose.onNodeWithText("GET /a").performClick()
        settle()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            controller.openTab("https://second.example/")
            engine.session.finishLoading()
        }
        // The turn to the new tab, and no more than the first frames after it.
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        val soon = compose.onNodeWithTag(DEV_CONSOLE_TAG).captureToImage().toPixelMap()
        compose.mainClock.advanceTimeBy(300)
        val later = compose.onNodeWithTag(DEV_CONSOLE_TAG).captureToImage().toPixelMap()
        val rows = soon.height / 4 until soon.height / 2
        val changed = rows.sumOf { y -> (0 until soon.width).count { x -> soon[x, y] != later[x, y] } }
        assertEquals(0, changed)
    }

    @Test
    fun theListOfRequestsIsWhereItWasAfterOneOfThem() {
        showNetwork()
        ask(*Array(100) { request("r$it", startedAt = it.toLong(), code = 200) })
        compose.onNodeWithText("GET /r99").assertIsDisplayed()
        compose.onNodeWithTag(DEV_CONSOLE_REQUESTS_TAG).performTouchInput { swipeDown() }
        settle()
        val before = compose.onNodeWithTag(DEV_CONSOLE_REQUESTS_TAG).topRow()
        compose.onAllNodesWithTag(DEV_CONSOLE_REQUEST_TAG)[1].performClick()
        settle()
        back()
        settle()
        assertEquals(before, compose.onNodeWithTag(DEV_CONSOLE_REQUESTS_TAG).topRow())
        compose.onNodeWithContentDescription("Go to the newest request").performClick()
        settle()
        compose.onNodeWithText("GET /r99").assertIsDisplayed()
    }

    private val cookies get() = bridge.stored.getValue(StorageArea.Cookies)

    private fun showStorage(geometry: WindowGeometry = PHONE) {
        showOpen(geometry)
        compose.onNodeWithText("Storage").performClick()
        settle()
    }

    private fun press(description: String) {
        compose.onNodeWithContentDescription(description).performClick()
        settle()
    }

    @Test
    fun whatAPageStoresIsListedSearchedAndReadAnew() {
        cookies += StoredCookie("id", "se\u202Ecret", "example.com", isHostOnly = false, isHttpOnly = true)
        cookies += StoredCookie("theme", "dark", "example.com")
        bridge.stored.getValue(StorageArea.Local) += StoredItem("draft", "hello")
        showStorage()
        compose.onNodeWithText("se<U+202E>cret").assertIsDisplayed()
        compose.onNodeWithText(".example.com/").assertIsDisplayed()
        compose.onNodeWithText("HttpOnly").assertIsDisplayed()
        compose.onNodeWithText("2 cookies").assertIsDisplayed()
        press("Search names and values")
        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).performTextInput("DARK")
        settle()
        compose.onNodeWithText("id").assertDoesNotExist()
        compose.onNodeWithText("1 of 2 cookies").assertIsDisplayed()
        press("Close search")

        compose.onNodeWithText("Local").performClick()
        settle()
        compose.onNodeWithText("hello").assertIsDisplayed()
        compose.onNodeWithText("Session").performClick()
        settle()
        compose.onNodeWithText("Session storage is empty").assertIsDisplayed()
        bridge.stored.getValue(StorageArea.Session) += StoredItem("step", "3")
        press("Refresh")
        compose.onNodeWithText("step").assertIsDisplayed()
    }

    private fun assertSwipeUpParks(node: SemanticsNodeInteraction) {
        node.performTouchInput { swipeUp(startY = centerY, endY = centerY - 400) }
        settle()
        assertParked()
        tap(PARK_HANDLE_TAG)
        settle()
        assertOpen()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w411dp-h960dp-xhdpi")
    fun aSwipeUpParksStorageWhereNothingIsLeftToScroll() {
        val items = bridge.stored.getValue(StorageArea.Local)
        items += StoredItem("draft", "hello")
        showStorage()
        assertSwipeUpParks(compose.onNodeWithText("No cookies"))
        compose.onNodeWithText("Local").performClick()
        settle()
        assertSwipeUpParks(compose.onNodeWithText("hello"))
        assertSwipeUpParks(compose.onNodeWithText("1 item"))
        compose.onNodeWithText("draft").performClick()
        settle()
        compose.onNodeWithTag(DEV_CONSOLE_VALUE_TAG).performTextReplacement("typed")
        assertSwipeUpParks(compose.onNodeWithTag(DEV_CONSOLE_VALUE_TAG))
        compose.onNodeWithText("typed").assertIsDisplayed()
        press("Back to the list")

        items += List(60) { StoredItem("item $it", "$it") }
        press("Refresh")
        val list = compose.onNodeWithTag(DEV_CONSOLE_STORAGE_TAG)
        list.performTouchInput { swipeUp() }
        settle()
        assertOpen()
        compose.onNodeWithText("draft").assertDoesNotExist()
        list.performScrollToIndex(60)
        assertSwipeUpParks(list)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w411dp-h960dp-xhdpi")
    fun aCookiesFormScrollsToItsEndBeforeASwipeUpParksIt() {
        cookies += StoredCookie("id", "1", "example.com")
        showStorage()
        compose.onNodeWithText("id").performClick()
        settle()
        compose
            .onNodeWithTag(
                DEV_CONSOLE_DOMAIN_TAG,
            ).performTouchInput { swipeUp(startY = centerY, endY = centerY - 100) }
        settle()
        assertOpen()
        val end = compose.onNodeWithText("HttpOnly")
        end.performScrollTo()
        // What is left below it takes one more, which stays with the form.
        end.performTouchInput { swipeUp(startY = centerY, endY = centerY - 400) }
        settle()
        assertOpen()
        assertSwipeUpParks(end)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w411dp-h960dp-xhdpi")
    fun atItsSmallestStorageStillShowsSeveralEntriesAndAForm() {
        cookies += List(20) { StoredCookie("cookie $it", "1", "example.com") }
        showStorage()
        makeItSmallest()
        val inSight =
            compose.onAllNodesWithTag(DEV_CONSOLE_STORED_TAG).fetchSemanticsNodes().count {
                it.boundsInRoot.height >= it.size.height / 2
            }
        assertTrue("$inSight", inSight >= 3)
        compose.onNodeWithText("cookie 0").performClick()
        settle()
        for (tag in listOf(DEV_CONSOLE_NAME_TAG, DEV_CONSOLE_VALUE_TAG, DEV_CONSOLE_SAVE_TAG)) {
            val part = compose.onNodeWithTag(tag).fetchSemanticsNode()
            assertEquals(tag, part.size.height.toFloat(), part.boundsInRoot.height, 1f)
        }
    }

    @Test
    fun aNewEntryIsInSightAboveTheOthers() {
        cookies += List(40) { StoredCookie("m$it", "1", "example.com") }
        showStorage()
        // As the page adds one: the list is there meanwhile, and stays at its top.
        cookies.add(0, StoredCookie("a", "1", "example.com"))
        press("Refresh")
        compose.onNodeWithText("a").assertIsDisplayed()
        compose.onNodeWithText("41 cookies").assertIsDisplayed()
    }

    @Test
    fun allOfAFieldsRowTakesTheTap() {
        bridge.stored.getValue(StorageArea.Local) += StoredItem("draft", "hello")
        showStorage(INNER)
        compose.onNodeWithText("Local").performClick()
        settle()
        compose.onNodeWithText("draft").performClick()
        settle()
        val field = compose.onNodeWithTag(DEV_CONSOLE_VALUE_TAG)
        assertTrue(field.fetchSemanticsNode().size.width > bounds(DEV_CONSOLE_TAG).width * 0.8f)
        field.performTouchInput { click(Offset(width - 5f, 5f)) }
        settle()
        field.assertIsFocused()
    }

    @Test
    fun aStoredEntryOnItsWayOutTakesNoMoreTaps() {
        cookies += StoredCookie("id", "1", "example.com")
        showStorage()
        compose.onNodeWithText("id").performClick()
        settle()
        val delete = bounds(DEV_CONSOLE_DELETE_TAG).center
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Back to the list").performClick()
        compose.mainClock.advanceTimeBy(48)
        compose.onNodeWithTag(DEV_CONSOLE_STORAGE_TAG).assertExists()
        compose.onNodeWithTag(DEV_CONSOLE_DELETE_TAG).assertDoesNotExist()
        compose.onRoot().performTouchInput { click(delete) }
        compose.mainClock.autoAdvance = true
        settle()
        assertEquals(1, cookies.size)
        compose.onNodeWithText("id").assertIsDisplayed()
    }

    @Test
    fun aStoredEntryIsChangedAddedAndDeleted() {
        val old = StoredCookie("id", "1", "example.com", isHttpOnly = true, isSecure = true, isPartitioned = true)
        cookies += old
        showStorage(INNER)
        compose.onNodeWithText("id").performClick()
        settle()
        compose.onNodeWithTag(DEV_CONSOLE_SAVE_TAG).assertIsNotEnabled()
        assertEquals("1", copied("Copy value"))
        compose.onNodeWithTag(DEV_CONSOLE_VALUE_TAG).performTextReplacement("1; b=2")
        compose.onNodeWithText("A cookie's value can't have", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(DEV_CONSOLE_SAVE_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(DEV_CONSOLE_VALUE_TAG).performTextReplacement("2")
        tap(DEV_CONSOLE_SAVE_TAG)
        settle()
        assertEquals(listOf(old.copy(value = "2")), cookies)

        press("Add cookie")
        compose.onNodeWithTag(DEV_CONSOLE_NAME_TAG).performTextInput("new")
        compose.onNodeWithTag(DEV_CONSOLE_VALUE_TAG).performTextInput("3")
        tap(DEV_CONSOLE_SAVE_TAG)
        settle()
        assertEquals(StoredCookie("new", "3", "example.com"), cookies.last())
        compose.onNodeWithText("new").performClick()
        settle()
        tap(DEV_CONSOLE_DELETE_TAG)
        settle()
        compose.onNodeWithText("new").assertDoesNotExist()
        compose.onNodeWithText("1 cookie").assertIsDisplayed()
    }

    /** What the page has is not changed by how it is shown. */
    @Test
    fun hiddenCharactersAreWrittenOutButNeverSaved() {
        val items = bridge.stored.getValue(StorageArea.Local)
        items += StoredItem("a", "x\u200By")
        showStorage(INNER)
        compose.onNodeWithText("Local").performClick()
        settle()
        compose.onNodeWithText("a").performClick()
        settle()
        compose.onNodeWithText("Has hidden characters: x<U+200B>y").assertIsDisplayed()
        compose.onNodeWithTag(DEV_CONSOLE_NAME_TAG).performTextReplacement("b")
        tap(DEV_CONSOLE_SAVE_TAG)
        settle()
        assertEquals(listOf(StoredItem("b", "x\u200By")), items)
        compose.onNodeWithText("b").performClick()
        settle()
        assertEquals("as the page has it", "x\u200By", copied("Copy value"))
    }

    @Test
    fun clearingAsksFirstAndIsForTheAreaThatShows() {
        cookies += StoredCookie("id", "1", "example.com")
        bridge.stored.getValue(StorageArea.Local) += StoredItem("draft", "hello")
        showStorage()
        press("Dev console options")
        compose.onNodeWithText("Clear").performClick()
        settle()
        compose.onNodeWithText("Delete all cookies of example.com?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        settle()
        assertEquals(1, cookies.size)
        press("Dev console options")
        compose.onNodeWithText("Clear").performClick()
        settle()
        tap(DEV_CONSOLE_CLEAR_TAG)
        settle()
        compose.onNodeWithText("No cookies").assertIsDisplayed()
        assertEquals(1, bridge.stored.getValue(StorageArea.Local).size)
    }

    @Test
    fun anotherPageIsReadAndWhatWasTypedForTheLastCannotBeSaved() {
        cookies += StoredCookie("id", "1", "example.com")
        showStorage(INNER)
        compose.onNodeWithText("id").performClick()
        settle()
        compose.onNodeWithTag(DEV_CONSOLE_VALUE_TAG).performTextReplacement("typed")
        compose.runOnIdle {
            bridge.document = "document-2"
            cookies[0] = StoredCookie("next", "1", "example.com")
            bridge.tell(DevConsoleEvent.Navigated("https://example.com/next", null))
        }
        settle()
        compose.onNodeWithText("The page has changed", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(DEV_CONSOLE_SAVE_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(DEV_CONSOLE_DELETE_TAG).assertDoesNotExist()
        assertEquals("typed", copied("Copy value"))
        back()
        settle()
        compose.onNodeWithText("next").assertIsDisplayed()
        assertOpen()
        back()
        assertParked()
    }

    @Test
    fun aPrivateTabsStorageIsMarkedSensitiveAndNotLearnt() {
        cookies += StoredCookie("id", "1", "example.com")
        show()
        load()
        compose.runOnIdle {
            controller.openTab("https://private.example/", isPrivate = true)
            engine.session.finishLoading()
        }
        settle()
        toggle()
        compose.onNodeWithText("Storage").performClick()
        settle()
        compose.onNodeWithText("id").performClick()
        settle()
        // An entry opens at its top, however low the window.
        compose.onNodeWithTag(DEV_CONSOLE_NAME_TAG).assertIsDisplayed()
        compose.onNodeWithTag(DEV_CONSOLE_VALUE_TAG).performClick()
        settle()
        assertFalse(compose.keyboardMayLearn())
        copied("Copy value")
        val clip = compose.activity.getSystemService(ClipboardManager::class.java).primaryClipDescription!!
        assertTrue(clip.extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
    }

    @Test
    fun storageSaysSoWhenTheConsoleHasEnded() {
        cookies += StoredCookie("id", "1", "example.com")
        showStorage()
        compose.runOnIdle { bridge.setEnabled(false) }
        settle()
        compose.onNodeWithText("id").assertIsDisplayed()
        compose.runOnIdle { bridge.setEnabled(true) }
        compose.onNodeWithText("Try again").performClick()
        settle()
        compose.onNodeWithText("Try again").assertDoesNotExist()
    }

    @Test
    fun whatIsLeftOutOrCouldNotBeClearedIsSaidWithoutAnyEntries() {
        bridge.storageRead = StorageRead.Kept("document-1", "example.com", emptyList(), omitted = 1)
        bridge.storageOutcome = StorageOutcome.Refused
        showStorage()
        compose.onNodeWithText("No cookies").assertDoesNotExist()
        compose.onNodeWithText("Nothing that can be shown").assertIsDisplayed()
        press("Dev console options")
        compose.onNodeWithText("Clear").performClick()
        settle()
        tap(DEV_CONSOLE_CLEAR_TAG)
        settle()
        compose.onNodeWithText("The browser didn't accept this.").assertIsDisplayed()
        press("Refresh")
        compose.onNodeWithText("The browser didn't accept this.").assertDoesNotExist()
    }

    private fun picture(node: SemanticsNodeInteraction): PixelMap {
        // Robolectric can hand back a stale picture until a redraw.
        compose.runOnUiThread {
            compose.activity.window.decorView.allViews
                .forEach(View::invalidate)
        }
        return node.captureToImage().toPixelMap()
    }

    /** At the middle of the left and the right side, clear of icons and names. */
    private fun PixelMap.sides(): List<Color> = listOf(this[2, height / 2], this[width - 3, height / 2])

    /** How much each side has changed at a time early in a press near the left one, and while it is held. */
    private fun pressOn(node: SemanticsNodeInteraction): Pair<List<Float>, List<Float>> {
        val before = picture(node).sides()

        fun change() =
            picture(node).sides().zip(before) { now, then ->
                maxOf(abs(now.red - then.red), abs(now.green - then.green), abs(now.blue - then.blue))
            }
        compose.mainClock.autoAdvance = false
        node.performTouchInput { down(Offset(width * 0.1f, height / 2f)) }
        var early: List<Float>? = null
        repeat(24) {
            compose.mainClock.advanceTimeByFrame()
            if (early == null) early = change().takeIf { it.max() > 0.01f }
        }
        val held = change()
        // Not let go of, which would do what it is for.
        node.performTouchInput { cancel() }
        compose.mainClock.autoAdvance = true
        settle()
        return early.orEmpty() to held
    }

    private fun assertPressed(
        name: String,
        node: SemanticsNodeInteraction,
    ) {
        val before = picture(node).sides()
        val (early, held) = pressOn(node)
        assertTrue("$name never showed its press", early.isNotEmpty())
        assertTrue("$name shows it from the finger on: $early", early.max() - early.min() < 0.015f)
        assertTrue("$name held: $held", held.min() > 0.03f)
        val after = picture(node).sides()
        assertTrue(
            "$name let go: $before, $after",
            after.zip(before).all { (now, then) ->
                abs(now.red - then.red) <
                    0.01f
            },
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun whateverIsTappedInItShowsThatAsTheMenuDoes() {
        cookies += StoredCookie("id", "1", "example.com")
        showOpen()
        log("It broke", ConsoleLevel.Error)
        log("Careful", ConsoleLevel.Warning)
        ask(request("one", code = 200))
        val rows = compose.onAllNodesWithTag(DEV_CONSOLE_ROW_TAG)
        assertPressed("an error", rows[0])
        assertPressed("a warning", rows[1])
        for (name in listOf("Console", "Network", "All", "Logs")) {
            assertPressed(name, compose.onNode(hasText(name) and inConsole))
        }
        for (name in listOf("Dev console options", "Close", "Search messages")) {
            assertPressed(name, compose.onNode(hasContentDescription(name) and inConsole))
        }
        compose.onNodeWithTag(DEV_CONSOLE_INPUT_TAG).performTextInput("1")
        assertPressed("what runs code", compose.onNodeWithTag(DEV_CONSOLE_RUN_TAG))
        rows[0].performClick()
        settle()
        assertPressed("a row's button", compose.onNode(hasText("Copy") and inConsole))

        compose.onNodeWithText("Network").performClick()
        settle()
        assertPressed("a request", compose.onNodeWithTag(DEV_CONSOLE_REQUEST_TAG))

        compose.onNodeWithText("Storage").performClick()
        settle()
        assertPressed("Refresh", compose.onNodeWithContentDescription("Refresh"))
        assertPressed("an entry", compose.onNodeWithTag(DEV_CONSOLE_STORED_TAG))
        compose.onNodeWithTag(DEV_CONSOLE_STORED_TAG).performClick()
        settle()
        assertPressed("what deletes", compose.onNodeWithTag(DEV_CONSOLE_DELETE_TAG))
        compose.onNodeWithTag(DEV_CONSOLE_VALUE_TAG).performTextReplacement("2")
        settle()
        assertPressed("Save", compose.onNodeWithTag(DEV_CONSOLE_SAVE_TAG))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theMenuItOpensKeepsItsOwnWayToShowAPress() {
        showOpen()
        compose.onNodeWithContentDescription("Dev console options").performClick()
        settle()
        val (_, held) = pressOn(compose.onNodeWithText("Preserve log"))
        assertTrue("a ripple spreads from the finger: $held", held[0] > 0.03f && held[1] < 0.01f)
    }

    private companion object {
        val inConsole = hasAnyAncestor(hasTestTag(DEV_CONSOLE_TAG))
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 960f)
        val INNER =
            WindowGeometry(
                widthDp = 750f,
                heightDp = 832f,
                folds = listOf(Fold(FoldOrientation.Vertical, FoldState.Flat)),
            )
    }
}
