package org.iloni.fetch.ui.browser

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.R
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.core.data.shortcuts.PinnedShortcut
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

// No window qualifiers: with them, Robolectric never idles while a dialog holds text fields.
@RunWith(AndroidJUnit4::class)
class NewTabPageTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val shortcuts = FakeShortcutRepository()
    private val opened = mutableListOf<String>()
    private var backgroundTaps = 0
    private var reducedMotion = false

    /** The window's size once the device was folded. */
    private var folded by mutableStateOf<IntSize?>(null)
    private var appIcon by mutableStateOf(AppIcon.Stable)
    private val appName get() = compose.activity.getString(R.string.app_name)

    private fun show(isPrivate: Boolean = false) {
        compose.setContent {
            val window = LocalWindowInfo.current
            val shown =
                object : WindowInfo by window {
                    override val containerSize get() = folded ?: window.containerSize
                }
            FetchTheme(reducedMotion = reducedMotion) {
                CompositionLocalProvider(LocalWindowInfo provides shown) {
                    NewTabPage(
                        appIcon = appIcon,
                        shortcuts = shortcuts,
                        searchTemplate = SEARCH,
                        onOpen = { opened += it },
                        isPrivate = isPrivate,
                        onBackgroundTap = { backgroundTaps++ },
                    )
                }
            }
        }
    }

    private fun pin(vararg pinned: Pair<String, String>) {
        shortcuts.state.value =
            pinned.mapIndexed { index, (title, url) -> PinnedShortcut(index + 1L, title, url, index) }
    }

    @Test
    fun showsThePinnedShortcutsInOrderUnderTheWordmark() {
        pin("Mail" to "https://mail.example/", "News" to "https://news.example/")
        show()
        compose.onNodeWithTag(WORDMARK_TAG).assertIsDisplayed()
        compose.onNodeWithText("Mail").assertIsDisplayed()
        compose.onNodeWithText("News").assertIsDisplayed()
        val tiles = compose.onAllNodesWithTag(SHORTCUT_TAG).fetchSemanticsNodes()
        assertEquals(2, tiles.size)
        assertTrue(tiles[0].boundsInRoot.left < tiles[1].boundsInRoot.left)
        val wordmark = compose.onNodeWithTag(WORDMARK_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue(wordmark.bottom <= tiles[0].boundsInRoot.top)
    }

    @Test
    fun theWordmarkIsAPictureThatNamesTheApp() {
        show()
        compose.onNodeWithContentDescription(appName).assertIsDisplayed()
        // The channel shows in the icon, and the build in Settings: neither is spelled out here.
        compose.onNodeWithText(appName).assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(R.string.channel_dev)).assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theWordmarkWearsTheAppIconInUse() {
        show()
        val colors =
            AppIcon.entries.map { icon ->
                compose.runOnIdle { appIcon = icon }
                iconColor()
            }
        assertEquals("each icon has its own color: $colors", AppIcon.entries.size, colors.toSet().size)
        // From Stable's deep iris over Preview's violet to Dev's sky blue.
        assertEquals("$colors", colors.sortedBy { it.green }, colors)
    }

    /** The icon's tile near its left edge, clear of the drawing on it. */
    private fun iconColor(): Color {
        val pixels = compose.onNodeWithTag(WORDMARK_TAG).captureToImage().toPixelMap()
        val icon = pixels.width / WORDMARK_WIDTH_IN_ICONS
        return pixels[(pixels.width / 2 - icon * 0.45f).toInt(), (icon / 2).toInt()]
    }

    @Test
    fun aTapOpensTheShortcut() {
        pin("Mail" to "https://mail.example/")
        show()
        compose.onNodeWithText("Mail").performClick()
        assertEquals(listOf("https://mail.example/"), opened)
    }

    @Test
    fun aTapOutsideTheShortcutsIsReported() {
        show()
        compose.onNodeWithTag(NEW_TAB_TAG).performTouchInput { click(topLeft + Offset(40f, 40f)) }
        assertEquals(1, backgroundTaps)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun addsAShortcutResolvingItsAddress() {
        show()
        compose.onNodeWithContentDescription("Add a shortcut").performClick()
        compose.onNodeWithTag(SHORTCUT_DIALOG_TAG).assertIsDisplayed()
        compose.onNodeWithText("Save").assertIsNotEnabled()

        compose.onNodeWithTag(SHORTCUT_URL_FIELD_TAG).performTextInput("docs.example/start")
        compose.onNodeWithText("Save").performClick()

        compose.onNodeWithTag(SHORTCUT_DIALOG_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(
                listOf("docs.example/start" to "https://docs.example/start"),
                shortcuts.state.value.map {
                    it.title to
                        it.url
                },
            )
        }
        compose.onNodeWithText("docs.example/start").assertIsDisplayed()
    }

    @Test
    fun theKeyboardCapitalizesTheWordsOfANameButNotOfAnAddress() {
        show()
        compose.onNodeWithContentDescription("Add a shortcut").performClick()
        assertTrue(capitalizesWords(SHORTCUT_TITLE_FIELD_TAG))
        assertFalse(capitalizesWords(SHORTCUT_URL_FIELD_TAG))
    }

    /** What the field with [tag] in the dialog asks of the keyboard. */
    private fun capitalizesWords(tag: String): Boolean {
        compose.onNodeWithTag(tag).performClick()
        return compose.runOnIdle {
            val editor = EditorInfo()
            val field = checkNotNull(ShadowDialog.getLatestDialog().window).decorView.findFocus()
            checkNotNull(field.onCreateInputConnection(editor)) { "nothing to type into" }
            editor.inputType and InputType.TYPE_TEXT_FLAG_CAP_WORDS != 0
        }
    }

    @Test
    fun anAddressThatIsNotAWebPageIsRefused() {
        show()
        compose.onNodeWithContentDescription("Add a shortcut").performClick()
        compose.onNodeWithTag(SHORTCUT_TITLE_FIELD_TAG).performTextInput("Blank")
        compose.onNodeWithTag(SHORTCUT_URL_FIELD_TAG).performTextInput("about:blank")
        compose.onNodeWithText("Enter a web address").assertIsDisplayed()
        compose.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test
    fun aLongPressEditsOrRemovesTheShortcut() {
        pin("Mail" to "https://mail.example/", "News" to "https://news.example/")
        show()
        compose.onNodeWithText("Mail").performTouchInput { longClick() }
        compose.onNodeWithText("Edit shortcut").assertIsDisplayed()
        compose.onNodeWithTag(SHORTCUT_TITLE_FIELD_TAG).performTextReplacement("Inbox")
        compose.onNodeWithText("Save").performClick()
        compose.runOnIdle {
            assertEquals("an edit keeps its place", listOf("Inbox", "News"), titles())
            assertEquals(
                "https://mail.example/",
                shortcuts.state.value
                    .first()
                    .url,
            )
        }

        compose.onNodeWithText("News").performTouchInput { longClick() }
        compose.onNodeWithText("Remove").performClick()
        compose.onNodeWithText("News").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("Inbox"), titles()) }
        assertTrue("editing never opens a page", opened.isEmpty())
    }

    private fun titles() = shortcuts.state.value.map { it.title }

    /** The labels in the order they are on screen, all in one row. */
    private fun shownLabels() =
        listOf("One", "Two", "Three", "New")
            .filter { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }
            .sortedBy { left(it) }

    private fun left(label: String) =
        compose
            .onNodeWithText(label)
            .fetchSemanticsNode()
            .boundsInRoot.left

    private fun pinThree() =
        pin("One" to "https://one.example/", "Two" to "https://two.example/", "Three" to "https://three.example/")

    /** Holds [label] and takes it to where [target] is, without letting go. */
    private fun drag(
        label: String,
        target: String,
    ) {
        val by = left(target) - left(label)
        val tile = compose.onNodeWithText(label)
        tile.performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
        }
        compose.mainClock.advanceTimeBy(1_000)
        grid().performTouchInput { repeat(DRAG_STEPS) { moveBy(Offset(by / DRAG_STEPS, 0f)) } }
        compose.waitForIdle()
    }

    private fun grid() = compose.onNodeWithTag(SHORTCUT_GRID_TAG)

    private fun assertNothingOpened() {
        compose.onNodeWithTag(SHORTCUT_DIALOG_TAG).assertDoesNotExist()
        assertTrue(opened.isEmpty())
    }

    @Test
    fun draggingAHeldShortcutMovesItOnceItIsLetGo() {
        pinThree()
        show()
        drag("One", target = "Three")
        assertEquals(listOf("Two", "Three", "One"), shownLabels())
        assertTrue("nothing is written on the way", shortcuts.reorders.isEmpty())

        grid().performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(listOf("Two", "Three", "One"), titles())
            assertEquals(1, shortcuts.reorders.size)
        }
        assertEquals(listOf("Two", "Three", "One"), shownLabels())
        assertNothingOpened()
    }

    @Test
    fun withReducedMotionADragStillMovesTheShortcut() {
        reducedMotion = true
        pinThree()
        show()
        drag("Three", target = "One")
        grid().performTouchInput { up() }
        compose.runOnIdle { assertEquals(listOf("Three", "One", "Two"), titles()) }
        assertEquals(listOf("Three", "One", "Two"), shownLabels())
    }

    @Test
    fun aHeldShortcutBroughtBackIsLeftAlone() {
        pinThree()
        show()
        drag("One", target = "Two")
        grid().performTouchInput { moveBy(Offset(-(TILE_STEP.toPx()), 0f)) }
        grid().performTouchInput { up() }
        compose.runOnIdle { assertTrue(shortcuts.reorders.isEmpty()) }
        assertEquals(listOf("One", "Two", "Three"), shownLabels())
        assertNothingOpened()
    }

    @Test
    fun aDragTakenAwayChangesNothing() {
        pinThree()
        show()
        drag("One", target = "Three")
        grid().performTouchInput { cancel() }
        compose.waitForIdle()
        assertEquals(listOf("One", "Two", "Three"), shownLabels())
        assertTrue(shortcuts.reorders.isEmpty())
        assertNothingOpened()
    }

    @Test
    fun backCallsTheDragOff() {
        pinThree()
        show()
        drag("One", target = "Three")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(listOf("One", "Two", "Three"), shownLabels())
        assertFalse("Back went no further", compose.activity.isFinishing)

        grid().performTouchInput {
            moveBy(Offset(TILE_STEP.toPx(), 0f))
            up()
        }
        compose.waitForIdle()
        assertTrue(shortcuts.reorders.isEmpty())
        assertNothingOpened()
    }

    @Test
    fun aFoldCallsTheDragOff() {
        pinThree()
        show()
        drag("One", target = "Three")
        compose.runOnIdle { folded = IntSize(700, 900) }
        assertEquals(listOf("One", "Two", "Three"), shownLabels())
        grid().performTouchInput { up() }
        compose.waitForIdle()
        assertTrue(shortcuts.reorders.isEmpty())
        assertNothingOpened()
    }

    @Test
    fun aSecondFingerCallsTheDragOff() {
        pinThree()
        show()
        drag("One", target = "Three")
        grid().performTouchInput {
            down(1, centerRight)
            up(1)
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("One", "Two", "Three"), shownLabels())
        assertTrue(shortcuts.reorders.isEmpty())
        assertNothingOpened()
    }

    @Test
    fun aShortcutPinnedDuringADragStays() {
        pinThree()
        show()
        drag("One", target = "Three")
        compose.runOnIdle { runBlocking { shortcuts.pin("New", "https://new.example/") } }
        grid().performTouchInput { up() }
        compose.runOnIdle { assertEquals(listOf("Two", "Three", "One", "New"), titles()) }
    }

    @Test
    fun theHeldShortcutUnpinnedDuringADragIsGone() {
        pinThree()
        show()
        drag("One", target = "Three")
        compose.runOnIdle { runBlocking { shortcuts.unpin(1) } }
        grid().performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(listOf("Two", "Three"), shownLabels())
        assertEquals(listOf("Two", "Three"), titles())
        assertNothingOpened()
    }

    @Test
    fun anOrderThatCouldNotBeWrittenIsGivenUp() {
        shortcuts.keepsOrder = false
        pinThree()
        show()
        drag("One", target = "Three")
        grid().performTouchInput { up() }
        compose.waitForIdle()
        assertEquals("it waits for the write", listOf("Two", "Three", "One"), shownLabels())
        compose.mainClock.advanceTimeBy(3_000)
        compose.waitForIdle()
        assertEquals(listOf("One", "Two", "Three"), shownLabels())
    }

    @Test
    fun assistiveTechnologyMovesAShortcutWithoutADrag() {
        pinThree()
        show()

        fun actions(label: String) =
            compose
                .onNodeWithText(label)
                .fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
        assertEquals(listOf("Move later"), actions("One").map { it.label })
        assertEquals(listOf("Move earlier", "Move later"), actions("Two").map { it.label })
        assertEquals(listOf("Move earlier"), actions("Three").map { it.label })

        compose.runOnIdle { actions("Three").single().action() }
        compose.runOnIdle { assertEquals(listOf("One", "Three", "Two"), titles()) }
        compose.onNodeWithText("Three").assert(hasStateDescription("2 of 3"))

        // Holding without a finger has nothing to drag: it edits.
        compose.onNodeWithText("Three").performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithText("Edit shortcut").assertIsDisplayed()
    }

    @Test
    fun holdingAShortcutNearTheEndOfALongPageScrollsIt() {
        shortcuts.state.value = (1L..60L).map { PinnedShortcut(it, "Site $it", "https://$it.example/", it.toInt()) }
        show()
        compose.onNodeWithText("Site 1").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
        }
        compose.mainClock.advanceTimeBy(1_000)
        val page = compose.onNodeWithTag(NEW_TAB_TAG).fetchSemanticsNode().boundsInRoot
        val tile = compose.onNodeWithText("Site 1").fetchSemanticsNode().boundsInRoot
        grid().performTouchInput {
            repeat(
                DRAG_STEPS,
            ) { moveBy(Offset(0f, (page.bottom - tile.center.y) / DRAG_STEPS)) }
        }
        compose.waitForIdle()
        grid().performTouchInput { up() }
        compose.runOnIdle {
            val at = shortcuts.state.value.indexOfFirst { it.id == 1L }
            assertTrue("the page scrolled to its end under the finger: $at", at >= 56)
            assertEquals(60, shortcuts.state.value.size)
        }
    }

    @Test
    fun aPrivateTabExplainsItselfAndShowsNoShortcuts() {
        pin("Mail" to "https://mail.example/")
        show(isPrivate = true)
        compose.onNodeWithTag(PRIVATE_NEW_TAB_TAG).assertIsDisplayed()
        compose.onNodeWithText("Private tab").assertIsDisplayed()
        compose.onNodeWithText("Mail").assertDoesNotExist()
        compose.onNodeWithTag(WORDMARK_TAG).assertDoesNotExist()
        compose.onNodeWithTag(ADD_SHORTCUT_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SHORTCUT_GRID_TAG).assertDoesNotExist()
    }

    private companion object {
        /** The lettering, the wordmark's widest part, over the icon's width. */
        const val WORDMARK_WIDTH_IN_ICONS = 1.5f
        const val DRAG_STEPS = 12

        /** From one tile to the next. */
        val TILE_STEP = 88.dp
        const val SEARCH = "https://search.example/?q=%s"
    }
}
