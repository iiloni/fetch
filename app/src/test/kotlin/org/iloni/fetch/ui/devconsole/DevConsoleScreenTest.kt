package org.iloni.fetch.ui.devconsole

import android.content.ClipDescription
import android.content.ClipboardManager
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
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
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.SplitSide
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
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
import org.iloni.fetch.ui.browser.MENU_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.LIBRARY_SEARCH_TAG
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.window.PARK_HANDLE_TAG
import org.iloni.fetch.ui.window.ScreenEdge
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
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

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(geometry: WindowGeometry = PHONE) {
        window = geometry
        bridge.setEnabled(settings.current.value.isDevConsoleOn)
        val library = fakeLibrary()
        compose.setContent {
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
        tap(DEV_CONSOLE_PARK_TAG)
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

        tap(DEV_CONSOLE_PARK_TAG)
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
            controller.openInSplit(first, SplitSide.Left)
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
        tap(DEV_CONSOLE_PARK_TAG)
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
    fun aPushOfTheHeaderParksItAndTheListScrolls() {
        showOpen()
        compose.runOnIdle { bridge.tell(DevConsoleEvent.Logged(List(200) { entry("line $it") })) }
        settle()
        compose.onNodeWithTag(DEV_CONSOLE_LIST_TAG).performTouchInput { swipeUp() }
        assertOpen()
        compose.onNode(hasText("example.com") and inConsole).performTouchInput {
            swipeUp(
                startY = centerY,
                endY = centerY - 400,
            )
        }
        settle()
        assertParked()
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
