package org.iloni.fetch.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.appicon.AppIcons
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.ButtonHold
import org.iloni.fetch.core.data.settings.CompactBarStyle
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.data.settings.GestureChoice
import org.iloni.fetch.core.data.settings.MenuHold
import org.iloni.fetch.core.data.settings.TabCountHold
import org.iloni.fetch.core.data.settings.holds
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineInfo
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus
import org.iloni.fetch.core.engine.testing.FakeExtensionManager
import org.iloni.fetch.testing.FakeLauncherEntries
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.library.BrowsingDataCleaner
import org.iloni.fetch.ui.library.FakeDownloadRepository
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.iloni.fetch.ui.library.FakeSiteOverrideRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The toolbar editor, from the Toolbar page: dragged, tapped, by assistive technology, and left again. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w448dp-h1400dp")
class BarEditorScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val settings = FakeSettingsRepository()
    private var tier by mutableStateOf(LayoutTier.Compact)
    private var folds = false
    private var closes = 0
    private val ending = listOf(BarAction.Tabs, BarAction.Menu)

    private fun show(openPage: SettingsPage = SettingsPage.ToolbarEditor) {
        compose.setContent {
            FetchTheme {
                SettingsHost(
                    open = true,
                    onClose = { closes++ },
                    settings = settings,
                    extensions = remember { FakeExtensionManager(AdBlockerStatus.NotInstalled) },
                    cleaner =
                        remember {
                            BrowsingDataCleaner(
                                FakeHistoryRepository(emptyList()),
                                FakeSiteOverrideRepository(),
                                FakeDownloadRepository(),
                            ) {}
                        },
                    about = AboutInfo("0.1.0", 1, ReleaseChannel.Dev, EngineInfo("GeckoView", "146.0")),
                    appIcons = remember { AppIcons(ReleaseChannel.Dev, FakeLauncherEntries(AppIcon.Dev)) },
                    onOpenLink = {},
                    tier = tier,
                    foldsBetweenTiers = folds,
                    openPage = openPage,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun stored(form: BarForm = BarForm.Pill): BarButtons = settings.current.value.barButtons(form)

    private fun tile(action: BarAction) = compose.onNodeWithTag(barEditorTileTag(action))

    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun editor(block: TouchInjectionScope.() -> Unit) {
        compose.onNodeWithTag(BAR_EDITOR_TAG).performTouchInput(block)
        compose.waitForIdle()
    }

    /** Holds [action]'s tile and goes with it to [to], in the editor's own coordinates. */
    private fun drag(
        action: BarAction,
        to: Offset,
        release: Boolean = true,
    ) {
        val origin =
            compose
                .onNodeWithTag(BAR_EDITOR_TAG)
                .fetchSemanticsNode()
                .boundsInRoot.topLeft
        val tile = tile(action).fetchSemanticsNode().boundsInRoot
        // On its icon, at the top of its place.
        val from = Offset(tile.center.x, tile.top + 24f) - origin
        editor {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(8) { moveTo(from + (to - from) * ((it + 1) / 8f)) }
            if (release) up()
        }
    }

    private fun customAction(
        action: BarAction,
        label: String,
    ) {
        val actions = tile(action).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { assertTrue(actions.single { it.label == label }.action()) }
        compose.waitForIdle()
    }

    @Test
    fun itOpensFromTheToolbarPageAndGoesBackToIt() {
        show(SettingsPage.Toolbar)
        compose.onNodeWithTag(SETTINGS_TOOLBAR_EDITOR_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_PAGE_TITLE_TAG).assertTextEquals("Customize toolbar")
        compose.onNodeWithTag(BAR_EDITOR_PREVIEW_TAG).assertIsDisplayed()
        back()
        compose.onNodeWithTag(SETTINGS_PAGE_TITLE_TAG).assertTextEquals("Toolbar")
        assertEquals(0, closes)

        compose.onNodeWithTag(SETTINGS_TOOLBAR_EDITOR_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_BACK_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_PAGE_TITLE_TAG).assertTextEquals("Toolbar")
        back()
        assertEquals(1, closes)
    }

    @Test
    fun aButtonIsDraggedOntoTheBarAndOffItAgain() {
        show()
        drag(BarAction.Share, Offset(20f, 28f))
        assertEquals(BarButtons(listOf(BarAction.Share), ending), stored())
        compose.onNodeWithTag(BAR_EDITOR_COUNT_TAG).assertTextEquals("3 of 5")

        drag(BarAction.Reload, Offset(250f, 28f))
        assertEquals(BarButtons(listOf(BarAction.Share), listOf(BarAction.Reload) + ending), stored())

        drag(BarAction.Share, Offset(200f, 260f))
        assertEquals(BarButtons(after = listOf(BarAction.Reload) + ending), stored())
    }

    @Test
    fun nothingIsWrittenUntilItIsLetGoAndACalledOffDragChangesNothing() {
        show()
        drag(BarAction.Share, Offset(20f, 28f), release = false)
        assertEquals(BarForm.Pill.defaultButtons, stored())
        compose.onNodeWithTag(BAR_EDITOR_COUNT_TAG).assertTextEquals("3 of 5")
        back()
        compose.waitForIdle()
        compose.onNodeWithTag(BAR_EDITOR_COUNT_TAG).assertTextEquals("2 of 5")
        // What is left of the touch does nothing more.
        editor { up() }
        assertEquals(BarForm.Pill.defaultButtons, stored())
        compose.onNodeWithTag(SETTINGS_PAGE_TITLE_TAG).assertTextEquals("Customize toolbar")

        drag(BarAction.Share, Offset(20f, 28f), release = false)
        editor { cancel() }
        assertEquals(BarForm.Pill.defaultButtons, stored())
    }

    @Test
    fun aButtonPutBackBeforeItsWriteIsDoneIsNotLost() {
        show()
        val gate = CompletableDeferred<Unit>()
        settings.barButtonsGate = gate
        // By hand, as the editor waits for a write no longer than a second.
        compose.mainClock.autoAdvance = false
        tile(BarAction.Share).performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag(BAR_EDITOR_COUNT_TAG).assertTextEquals("3 of 5")
        assertEquals(BarForm.Pill.defaultButtons, stored())
        drag(BarAction.Share, Offset(200f, 260f), release = false)
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag(BAR_EDITOR_COUNT_TAG).assertTextEquals("2 of 5")
        editor { up() }
        compose.mainClock.autoAdvance = true
        gate.complete(Unit)
        compose.waitForIdle()
        assertEquals(BarForm.Pill.defaultButtons, stored())
        compose.onNodeWithTag(BAR_EDITOR_COUNT_TAG).assertTextEquals("2 of 5")
    }

    @Test
    fun onABoardOfAnotherSizeATileStartsAtItsPlace() {
        val state = BarEditorState(BarForm.Pill)
        val sizes = BarEditorSizes(380f, 48f, 4f, false, null, 4f, 112f, 80f, 84f, 90f)
        state.sizes = sizes
        state.tile(BarAction.Share, Offset(300f, 28f))
        state.sizes = sizes.copy()
        assertEquals(Offset(300f, 28f), state.tile(BarAction.Share, Offset(1f, 1f)).position.value)
        state.sizes = sizes.copy(width = 700f)
        assertEquals(Offset(620f, 28f), state.tile(BarAction.Share, Offset(620f, 28f)).position.value)
    }

    @Test
    fun aFullBarTakesNoMoreAndSaysSo() {
        val full = BarButtons(after = listOf(BarAction.Share, BarAction.Reload, BarAction.Bookmark) + ending)
        settings.current.value = settings.current.value.copy(customBarButtons = mapOf(BarForm.Pill to full))
        show()
        drag(BarAction.History, Offset(20f, 28f), release = false)
        compose.onNodeWithTag(BAR_EDITOR_HINT_TAG).assertTextEquals("The bar is full. Remove a button first.")
        editor { up() }
        assertEquals(full, stored())

        // Also when a button's controls stand where it is said.
        tile(BarAction.Share).performClick()
        tile(BarAction.History).performClick()
        compose.onNodeWithTag(BAR_EDITOR_HINT_TAG).assertTextEquals("The bar is full. Remove a button first.")
        assertEquals(full, stored())
    }

    @Test
    @Config(qualifiers = "w411dp-h1400dp")
    fun aNarrowPhoneHasRoomForFewer() {
        show()
        compose.onNodeWithTag(BAR_EDITOR_COUNT_TAG).assertTextEquals("2 of 4")
        listOf(BarAction.Share, BarAction.Reload, BarAction.History).forEach { tile(it).performClick() }
        assertEquals(listOf(BarAction.Share, BarAction.Reload) + ending, stored().after)
    }

    @Test
    fun withoutDraggingTapsAddMoveAndRemove() {
        show()
        tile(BarAction.Share).performClick()
        tile(BarAction.Reload).performClick()
        assertEquals(listOf(BarAction.Share, BarAction.Reload) + ending, stored().after)

        tile(BarAction.Reload).performClick()
        tile(BarAction.Reload).assertIsSelected()
        compose.onNodeWithTag(BAR_EDITOR_EARLIER_TAG).performClick()
        assertEquals(listOf(BarAction.Reload, BarAction.Share) + ending, stored().after)
        // Then over the address.
        compose.onNodeWithTag(BAR_EDITOR_EARLIER_TAG).performClick()
        assertEquals(BarButtons(listOf(BarAction.Reload), listOf(BarAction.Share) + ending), stored())
        compose.onNodeWithTag(BAR_EDITOR_REMOVE_TAG).performClick()
        assertEquals(BarButtons(after = listOf(BarAction.Share) + ending), stored())
        compose.onNodeWithTag(BAR_EDITOR_HINT_TAG).assertIsDisplayed()
    }

    @Test
    fun theTabCountMovesAndLeavesButTheMenuOnlyMoves() {
        show()
        drag(BarAction.Menu, Offset(20f, 28f))
        assertEquals(BarButtons(listOf(BarAction.Menu), listOf(BarAction.Tabs)), stored())
        drag(BarAction.Tabs, Offset(200f, 260f))
        assertEquals(BarButtons(before = listOf(BarAction.Menu)), stored())

        drag(BarAction.Menu, Offset(200f, 260f), release = false)
        compose.onNodeWithTag(BAR_EDITOR_HINT_TAG).assertTextEquals("The menu always stays on the bar.")
        editor { up() }
        assertEquals(BarButtons(before = listOf(BarAction.Menu)), stored())
        tile(BarAction.Menu).performClick()
        compose.onNodeWithTag(BAR_EDITOR_REMOVE_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(BAR_EDITOR_EARLIER_TAG).assertIsNotEnabled()
        val actions = tile(BarAction.Menu).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Move later"), actions.map { it.label })

        tile(BarAction.Tabs).performClick()
        assertTrue(BarAction.Tabs in stored())
    }

    @Test
    fun onlyAFoldableHasBothBarsToChooseFrom() {
        show()
        compose.onNodeWithTag(barEditorTierTag(LayoutTier.Compact)).assertDoesNotExist()
        compose.onNodeWithTag(barEditorTierTag(LayoutTier.Expanded)).assertDoesNotExist()
        compose.onNodeWithTag(barStyleTag(ExpandedBarStyle.TwoRows)).assertDoesNotExist()
        compose.onNodeWithTag(barStyleTag(CompactBarStyle.TwoRows)).assertExists()
        // A resized window has the bar it shows.
        compose.runOnIdle { tier = LayoutTier.Expanded }
        compose.onNodeWithTag(barStyleTag(ExpandedBarStyle.TwoRows)).assertExists()
        compose.onNodeWithTag(barStyleTag(CompactBarStyle.TwoRows)).assertDoesNotExist()
        compose.onNodeWithTag(barEditorTierTag(LayoutTier.Compact)).assertDoesNotExist()
    }

    // A phone's two rows

    private val card = BarForm.PhoneCard.defaultButtons

    private fun showTwoRows(buttons: BarButtons = card) {
        settings.current.value =
            settings.current.value.copy(
                compactBarStyle = CompactBarStyle.TwoRows,
                customBarButtons = mapOf(BarForm.PhoneCard to buttons),
            )
        show()
    }

    @Test
    fun aPhonePicksTwoRowsAndArrangesBoth() {
        show()
        compose.onNodeWithTag(barStyleTag(CompactBarStyle.OneRow)).assertIsSelected()
        compose.onNodeWithTag(barStyleTag(CompactBarStyle.TwoRows)).performClick()
        assertEquals(CompactBarStyle.TwoRows, settings.current.value.compactBarStyle)
        compose.onNodeWithTag(BAR_EDITOR_COUNT_TAG).assertTextEquals("6 of 10")

        // From the tray into each row, from one to the other, and off it.
        drag(BarAction.History, Offset(20f, 28f))
        assertEquals(card.copy(before = listOf(BarAction.History)), stored(BarForm.PhoneCard))
        drag(BarAction.Bookmark, Offset(20f, 80f))
        assertEquals(listOf(BarAction.Bookmark) + card.below.orEmpty(), stored(BarForm.PhoneCard).below)
        drag(BarAction.History, Offset(400f, 80f))
        assertEquals(emptyList<BarAction>(), stored(BarForm.PhoneCard).before)
        assertEquals(BarAction.History, stored(BarForm.PhoneCard).below?.last())
        drag(BarAction.History, Offset(200f, 300f))
        assertEquals(card.copy(below = listOf(BarAction.Bookmark) + card.below.orEmpty()), stored(BarForm.PhoneCard))

        // The pill's own are as they were, and come back with it.
        assertEquals(BarForm.Pill.defaultButtons, stored(BarForm.Pill))
        compose.onNodeWithTag(barStyleTag(CompactBarStyle.OneRow)).performClick()
        compose.onNodeWithTag(BAR_EDITOR_COUNT_TAG).assertTextEquals("2 of 5")
    }

    @Test
    fun aTapFillsTheLowerRowThenTheOther() {
        showTwoRows()
        val added = listOf(BarAction.NewTab, BarAction.History, BarAction.Downloads, BarAction.Bookmark)
        for (action in added) tile(action).performClick()
        assertEquals(
            listOf(BarAction.Back, BarAction.Forward, BarAction.Share, BarAction.NewTab, BarAction.History) + ending,
            stored(BarForm.PhoneCard).below,
        )
        assertEquals(
            listOf(BarAction.Reload, BarAction.Downloads, BarAction.Bookmark),
            stored(BarForm.PhoneCard).after,
        )
        compose.onNodeWithTag(BAR_EDITOR_COUNT_TAG).assertTextEquals("10 of 10")
        tile(BarAction.Settings).performClick()
        compose.onNodeWithTag(BAR_EDITOR_HINT_TAG).assertTextEquals("The bar is full. Remove a button first.")
    }

    @Test
    fun aFullRowSaysSoWhileTheOtherHasRoom() {
        showTwoRows(card.copy(after = listOf(BarAction.Reload, BarAction.Bookmark, BarAction.History)))
        drag(BarAction.Settings, Offset(20f, 28f), release = false)
        compose.onNodeWithTag(BAR_EDITOR_HINT_TAG).assertTextEquals("This row is full. Remove a button first.")
        editor { moveTo(Offset(20f, 80f)) }
        editor { up() }
        assertEquals(BarAction.Settings, stored(BarForm.PhoneCard).below?.first())
    }

    @Test
    fun aButtonLetGoOverAFullRowIsBackInItsOwn() {
        val more = listOf(BarAction.History, BarAction.Bookmark)
        val full = BarButtons(after = listOf(BarAction.Reload), below = more + card.below.orEmpty())
        showTwoRows(full)
        drag(BarAction.Reload, Offset(20f, 80f), release = false)
        compose.onNodeWithTag(BAR_EDITOR_HINT_TAG).assertTextEquals("This row is full. Remove a button first.")
        editor { up() }
        assertEquals(full, stored(BarForm.PhoneCard))
        compose.onNodeWithTag(BAR_EDITOR_COUNT_TAG).assertTextEquals("8 of 10")
    }

    @Test
    fun theLowerRowKeepsItsLastButton() {
        val last = BarButtons(after = ending, below = listOf(BarAction.Share))
        showTwoRows(last)
        drag(BarAction.Share, Offset(200f, 300f), release = false)
        compose.onNodeWithTag(BAR_EDITOR_HINT_TAG).assertTextEquals("The bottom row needs at least one button.")
        editor { up() }
        assertEquals(last, stored(BarForm.PhoneCard))
        tile(BarAction.Share).performClick()
        compose.onNodeWithTag(BAR_EDITOR_REMOVE_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(BAR_EDITOR_EARLIER_TAG).assertIsNotEnabled()
    }

    @Test
    fun assistiveTechnologyHearsWhichRow() {
        showTwoRows()

        fun place(action: BarAction) = tile(action).fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertEquals("Beside the address, 1 of 1", place(BarAction.Reload))
        assertEquals("In the bottom row, 1 of 5", place(BarAction.Back))
        customAction(BarAction.Back, "Move earlier")
        assertEquals("Beside the address, 2 of 2", place(BarAction.Back))
        customAction(BarAction.Back, "Move later")
        assertEquals(card, stored(BarForm.PhoneCard))
    }

    @Test
    @Config(qualifiers = "w320dp-h1400dp")
    fun theNarrowestPhoneHasRoomForTheFirstOnes() {
        showTwoRows()
        compose.onNodeWithTag(BAR_EDITOR_COUNT_TAG).assertTextEquals("6 of 7")
    }

    @Test
    fun aFoldablesTwoLayoutsAreChosenApart() {
        folds = true
        show()
        compose.onNodeWithTag(barStyleTag(CompactBarStyle.TwoRows)).performScrollTo().performClick()
        compose.onNodeWithTag(barEditorTierTag(LayoutTier.Expanded)).performScrollTo().performClick()
        compose.onNodeWithTag(barStyleTag(ExpandedBarStyle.OneRow)).assertIsSelected()
        compose.runOnIdle {
            assertEquals(CompactBarStyle.TwoRows, settings.current.value.compactBarStyle)
            assertEquals(ExpandedBarStyle.OneRow, settings.current.value.expandedBarStyle)
        }
    }

    @Test
    fun assistiveTechnologyHasTheSameAsActionsAndHearsThePlace() {
        settings.current.value =
            settings.current.value.copy(
                customBarButtons =
                    mapOf(BarForm.Pill to BarButtons(after = listOf(BarAction.Share, BarAction.Reload) + ending)),
            )
        show()
        val config = tile(BarAction.Share).fetchSemanticsNode().config
        assertEquals(listOf("Share"), config[SemanticsProperties.ContentDescription])
        assertEquals("On the bar, 1 of 4", config[SemanticsProperties.StateDescription])
        customAction(BarAction.Share, "Move later")
        assertEquals(listOf(BarAction.Reload, BarAction.Share) + ending, stored().after)
        customAction(BarAction.Share, "Remove from bar")
        assertEquals(listOf(BarAction.Reload) + ending, stored().after)
    }

    @Test
    fun eachLayoutHasButtonsOfItsOwnAndResets() {
        folds = true
        show()
        compose.onNodeWithTag(BAR_EDITOR_RESET_TAG).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag(barEditorTierTag(LayoutTier.Expanded)).performScrollTo().performClick()
        tile(BarAction.Share).performScrollTo().performClick()
        assertEquals(listOf(BarAction.Share, BarAction.Menu), stored(BarForm.OneRow).after)

        compose.onNodeWithTag(barStyleTag(ExpandedBarStyle.TwoRows)).performScrollTo().performClick()
        assertEquals(ExpandedBarStyle.TwoRows, settings.current.value.expandedBarStyle)
        compose.onNodeWithTag(BAR_EDITOR_COUNT_TAG).assertTextEquals("5 of 11")
        customAction(BarAction.Bookmark, "Remove from bar")
        assertEquals(listOf(BarAction.Menu), stored(BarForm.TwoRows).after)
        // Not by a touch: just scrolled into view, it is still under the dock.
        compose
            .onNodeWithTag(BAR_EDITOR_RESET_TAG)
            .performScrollTo()
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(BarForm.TwoRows.defaultButtons, stored(BarForm.TwoRows))
        assertEquals(listOf(BarAction.Share, BarAction.Menu), stored(BarForm.OneRow).after)
        assertEquals(BarForm.Pill.defaultButtons, stored(BarForm.Pill))
    }

    // What holding a button does

    private fun hold() = compose.onNodeWithTag(BAR_EDITOR_HOLD_TAG)

    private fun choose(choice: GestureChoice) {
        hold().performClick()
        compose.onNodeWithTag(gestureChoiceTag(BAR_EDITOR_HOLD_TAG, choice)).performClick()
        compose.waitForIdle()
    }

    private fun top(tag: String) =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .boundsInRoot.top

    @Test
    fun aTapOnAButtonOffersWhatHoldingItDoes() {
        settings.current.value =
            settings.current.value.copy(
                customBarButtons =
                    mapOf(
                        BarForm.Pill to BarButtons(after = listOf(BarAction.Bookmark, BarAction.FindInPage) + ending),
                    ),
            )
        show()
        hold().assertDoesNotExist()
        val tray = top(barEditorTileTag(BarAction.Share))
        tile(BarAction.Bookmark).performClick()
        hold().assertTextContains("Bookmarks").assertIsDisplayed()
        // Between the bar and the tray, which makes room.
        assertTrue(top(BAR_EDITOR_HOLD_TAG) > top(barEditorTileTag(BarAction.Bookmark)))
        val rowEnd =
            hold()
                .fetchSemanticsNode()
                .boundsInRoot.bottom
        assertTrue(top(barEditorTileTag(BarAction.Share)) > rowEnd)

        hold().performClick()
        for (choice in BarAction.Bookmark.holds) {
            compose.onNodeWithTag(gestureChoiceTag(BAR_EDITOR_HOLD_TAG, choice)).assertExists()
        }
        compose.onNodeWithTag(gestureChoiceTag(BAR_EDITOR_HOLD_TAG, ButtonHold.HardReload)).assertDoesNotExist()
        compose.onNodeWithTag(gestureChoiceTag(BAR_EDITOR_HOLD_TAG, ButtonHold.SearchBookmarks)).performClick()
        assertEquals(ButtonHold.SearchBookmarks, gestures.buttonHold(BarAction.Bookmark))
        choose(ButtonHold.Off)
        assertEquals(ButtonHold.Off, gestures.buttonHold(BarAction.Bookmark))
        hold().assertTextContains("Holding it shows its name.")

        tile(BarAction.FindInPage).performClick()
        hold().assertIsNotEnabled().assertTextContains("Off")
        tile(BarAction.FindInPage).performClick()
        hold().assertDoesNotExist()
        assertEquals(tray, top(barEditorTileTag(BarAction.Share)), 1f)
    }

    private val gestures get() = settings.current.value.gestures

    @Test
    fun theTabCountAndTheMenuHaveTheSettingsTheGesturesHave() {
        settings.current.value =
            settings.current.value.copy(gestures = BarGestures(holdTabCount = TabCountHold.CloseTab))
        show()
        tile(BarAction.Tabs).performClick()
        hold().assertTextContains("Close tab")
        choose(TabCountHold.Off)
        assertEquals(TabCountHold.Off, gestures.holdTabCount)
        tile(BarAction.Menu).performClick()
        hold().assertTextContains("Off")
        choose(MenuHold.NewTab)
        hold().assertTextContains("New tab")
        choose(MenuHold.Reload)
        assertEquals(BarGestures(holdTabCount = TabCountHold.Off, holdMenu = MenuHold.Reload), gestures)
    }

    @Test
    fun theCardGoesWithADragWhichStillLandsWhereItIsLetGo() {
        show()
        tile(BarAction.Share).performClick()
        tile(BarAction.Share).performClick()
        hold().assertExists()
        // The tray stays under the finger that lifts a button from it.
        val reload = top(barEditorTileTag(BarAction.Reload))
        drag(BarAction.History, Offset(20f, 28f), release = false)
        hold().assertDoesNotExist()
        assertEquals(reload, top(barEditorTileTag(BarAction.Reload)), 1f)
        editor { up() }
        assertEquals(listOf(BarAction.History), stored().before)
        assertTrue(top(barEditorTileTag(BarAction.Reload)) < reload)

        tile(BarAction.History).performClick()
        hold().assertExists()
        compose.onNodeWithTag(BAR_EDITOR_REMOVE_TAG).performClick()
        hold().assertDoesNotExist()
    }

    @Test
    fun aHoldIsTheButtonsOnEveryLayoutAndOutlivesAReset() {
        folds = true
        show()
        tile(BarAction.Reload).performScrollTo().performClick()
        tile(BarAction.Reload).performClick()
        choose(ButtonHold.Off)
        // The other bar starts without a card.
        compose.onNodeWithTag(barEditorTierTag(LayoutTier.Expanded)).performScrollTo().performClick()
        hold().assertDoesNotExist()
        compose.onNodeWithTag(barStyleTag(ExpandedBarStyle.TwoRows)).performScrollTo().performClick()
        tile(BarAction.Reload).performScrollTo().performClick()
        hold().assertTextContains("Off")

        compose.onNodeWithTag(barEditorTierTag(LayoutTier.Compact)).performScrollTo().performClick()
        // Not by a touch: just scrolled into view, it is still under the dock.
        compose.onNodeWithTag(BAR_EDITOR_RESET_TAG).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(BarForm.Pill.defaultButtons, stored())
        assertEquals(ButtonHold.Off, gestures.buttonHold(BarAction.Reload))
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp")
    fun onAShortScreenTheCardComesIntoView() {
        show()
        tile(BarAction.Menu).performScrollTo().performClick()
        hold().assertIsDisplayed()
        val dock =
            compose
                .onNodeWithTag(SETTINGS_DOCK_TAG)
                .fetchSemanticsNode()
                .boundsInRoot
        val row = hold().fetchSemanticsNode().boundsInRoot
        assertTrue("$row over $dock", row.bottom <= dock.top)
    }

    @Test
    @Config(qualifiers = "w1280dp-h900dp")
    fun onATabletItHasOnlyThatLayoutAndTheColumnKeepsToolbarSelected() {
        tier = LayoutTier.Expanded
        show()
        compose.onNodeWithTag(barEditorTierTag(LayoutTier.Compact)).assertDoesNotExist()
        compose.onNodeWithTag(barStyleTag(ExpandedBarStyle.TwoRows)).assertExists()
        compose.onNodeWithTag(settingsPageTag(SettingsPage.Toolbar)).assertIsSelected()
        compose.onNodeWithTag(settingsPageTag(SettingsPage.ToolbarEditor)).assertDoesNotExist()
        compose.onNodeWithTag(settingsPageTag(SettingsPage.Toolbar)).performClick()
        compose.onNodeWithTag(SETTINGS_PAGE_TITLE_TAG).assertTextEquals("Toolbar")
    }
}
