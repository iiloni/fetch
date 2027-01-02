package org.iloni.fetch.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.appicon.AppIcons
import org.iloni.fetch.browser.SiteDataList
import org.iloni.fetch.core.data.history.HistoryEntry
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BarShortcut
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.FloatedPageChoice
import org.iloni.fetch.core.data.settings.GestureChoice
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.iloni.fetch.core.data.settings.MenuHold
import org.iloni.fetch.core.data.settings.MiniPillHold
import org.iloni.fetch.core.data.settings.PreviewExpansion
import org.iloni.fetch.core.data.settings.PullDown
import org.iloni.fetch.core.data.settings.SearchEngines
import org.iloni.fetch.core.data.settings.SideSwipe
import org.iloni.fetch.core.data.settings.SwipeDown
import org.iloni.fetch.core.data.settings.SwipeUp
import org.iloni.fetch.core.data.settings.TabCountHold
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.data.settings.TrackingProtectionLevel
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.data.settings.VideoControlsMode
import org.iloni.fetch.core.design.BlackFetchColors
import org.iloni.fetch.core.design.DarkFetchColors
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineInfo
import org.iloni.fetch.core.engine.SiteData
import org.iloni.fetch.core.engine.extensions.AdBlockerProblem
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus
import org.iloni.fetch.core.engine.testing.FakeExtensionManager
import org.iloni.fetch.testing.FakeLauncherEntries
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.keyboardMayLearn
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.FetchAppTheme
import org.iloni.fetch.ui.extensions.AD_BLOCKER_STATUS_CARD_TAG
import org.iloni.fetch.ui.library.BrowsingDataCleaner
import org.iloni.fetch.ui.library.FakeDownloadRepository
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.iloni.fetch.ui.library.FakeSiteOverrideRepository
import org.iloni.fetch.ui.library.LIBRARY_SEARCH_TAG
import org.iloni.fetch.ui.sites.SiteDataListState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** The v1 Settings screen (spec: Settings) bound to its repository, the ad blocker and the cleaner. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class SettingsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val settings = FakeSettingsRepository()
    private val extensions =
        FakeExtensionManager(AdBlockerStatus.Installed(version = "1.62.0", enabledInPrivate = true))
    private val history =
        FakeHistoryRepository(listOf(HistoryEntry(1, "https://visited.example/", "Visited", 0, 1)))
    private val sites = FakeSiteOverrideRepository()
    private val downloads = FakeDownloadRepository()
    private var engineClears = 0
    private var engineClearFailure: Exception? = null
    private var engineClearGate: CompletableDeferred<Unit>? = null
    private val cleaner =
        BrowsingDataCleaner(history, sites, downloads) {
            engineClears++
            engineClearGate?.await()
            engineClearFailure?.let { throw it }
        }
    private var channel = ReleaseChannel.Dev
    private val launcher by lazy { FakeLauncherEntries(AppIcon.defaultFor(channel)) }
    private var open by mutableStateOf(true)
    private var openPage by mutableStateOf(SettingsPage.First)
    private var tier by mutableStateOf(LayoutTier.Compact)
    private var folds by mutableStateOf(false)
    private var closes = 0
    private var isPrivate = false
    private val openedLinks = mutableListOf<String>()

    private fun show(
        siteDataContent: (@androidx.compose.runtime.Composable (SiteDataListState) -> Unit)? = null,
        updatesContent: (@androidx.compose.runtime.Composable () -> Unit)? = null,
    ) {
        compose.setContent {
            val stored by settings.current.collectAsState()
            FetchAppTheme(mode = stored.themeMode, pureBlack = stored.pureBlack) {
                Box {
                    Text(
                        text =
                            when (FetchTheme.colors) {
                                BlackFetchColors -> "black"
                                DarkFetchColors -> "dark"
                                else -> "light"
                            },
                        modifier = Modifier.testTag(THEME_PROBE_TAG),
                    )
                    SettingsHost(
                        open = open,
                        onClose = {
                            closes++
                            open = false
                        },
                        settings = settings,
                        extensions = extensions,
                        cleaner = cleaner,
                        about = ABOUT,
                        appIcons = remember { AppIcons(channel, launcher) },
                        onOpenLink = { openedLinks += it },
                        tier = tier,
                        foldsBetweenTiers = folds,
                        updatesContent = updatesContent,
                        siteDataContent = siteDataContent,
                        openPage = openPage,
                        isPrivate = isPrivate,
                    )
                }
            }
        }
    }

    private val current: BrowserSettings get() = settings.current.value

    /** The row tagged [tag], scrolled into view and clear of the dock, which would take its taps. */
    private fun row(tag: String): SemanticsNodeInteraction {
        val row = compose.onNodeWithTag(tag).performScrollTo()
        val covered = row.getBoundsInRoot().bottom - (compose.onRoot().getBoundsInRoot().bottom - DOCK_ROOM)
        if (covered > 0.dp) {
            compose.onNodeWithTag(SETTINGS_LIST_TAG).performTouchInput {
                down(center)
                // Past the slop, then no faster than a finger that stops before it lifts.
                moveBy(Offset(0f, -viewConfiguration.touchSlop))
                moveBy(Offset(0f, -covered.toPx()))
                advanceEventTime(500)
                move()
                up()
            }
            compose.waitForIdle()
        }
        return row
    }

    /** Where the last rows are clear of the dock, which covers one that is only just scrolled into view. */
    private fun scrollToEnd() {
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performTouchInput { swipeUp(durationMillis = 100) }
        compose.waitForIdle()
    }

    private fun page(page: SettingsPage) = compose.openSettingsPage(page)

    private fun assertOnPage(page: SettingsPage) {
        compose.onNodeWithTag(SETTINGS_PAGE_TITLE_TAG).assertTextEquals(compose.activity.getString(page.label))
    }

    @Test
    fun choosingASearchEngineStoresItAndChecksIt() {
        show()
        page(SettingsPage.Search)
        row(searchEngineTag(SearchEngines.Google)).assertIsSelected()
        for (engine in SearchEngines.all) {
            row(searchEngineTag(engine)).assertIsDisplayed()
        }

        row(searchEngineTag(SearchEngines.Kagi)).performClick()

        compose.runOnIdle { assertEquals(SearchEngines.Kagi, current.searchEngine) }
        row(searchEngineTag(SearchEngines.Kagi)).assertIsSelected()
        row(searchEngineTag(SearchEngines.Google)).assertIsNotSelected()
        compose.onNodeWithText("kagi.com").assertIsDisplayed()
    }

    @Test
    fun videoControlsAreBehindAButtonUntilTheUserSaysOtherwise() {
        show()
        page(SettingsPage.Appearance)
        row(videoControlsTag(VideoControlsMode.Button)).assertIsSelected()
        for (mode in VideoControlsMode.entries) {
            row(videoControlsTag(mode)).performClick()
            compose.runOnIdle { assertEquals(mode, current.videoControls) }
            row(videoControlsTag(mode)).assertIsSelected()
        }
    }

    @Test
    fun linksArePreviewedOnlyOnceTheUserSaysWhich() {
        show()
        page(SettingsPage.Links)
        row(linkPreviewsTag(LinkPreviewMode.Off)).assertIsSelected()
        for (mode in listOf(LinkPreviewMode.OtherSites, LinkPreviewMode.AllLinks, LinkPreviewMode.Off)) {
            row(linkPreviewsTag(mode)).performClick()
            compose.runOnIdle { assertEquals(mode, current.linkPreviews) }
            row(linkPreviewsTag(mode)).assertIsSelected()
        }
    }

    @Test
    fun anExpandedPreviewIsANewTabUntilTheUserSaysOtherwise() {
        show()
        page(SettingsPage.Links)
        row(previewExpansionTag(PreviewExpansion.NewTab)).assertIsSelected()
        for (expansion in listOf(PreviewExpansion.CurrentTab, PreviewExpansion.NewTab)) {
            row(previewExpansionTag(expansion)).performClick()
            compose.runOnIdle { assertEquals(expansion, current.previewExpansion) }
            row(previewExpansionTag(expansion)).assertIsSelected()
            row(previewExpansionTag(expansion.other)).assertIsNotSelected()
        }
    }

    @Test
    fun aFloatedPageHasATabChosenUnlessTheUserSaysOtherwise() {
        show()
        page(SettingsPage.Toolbar)
        row(floatedPageTag(FloatedPageChoice.ChooseTab)).assertIsSelected()
        for (choice in listOf(FloatedPageChoice.LastTab, FloatedPageChoice.ChooseTab)) {
            row(floatedPageTag(choice)).performClick()
            compose.runOnIdle { assertEquals(choice, current.floatedPage) }
            row(floatedPageTag(choice)).assertIsSelected()
        }
    }

    @Test
    fun theScrollCollapseStrategyIsStored() {
        show()
        page(SettingsPage.Toolbar)
        row(collapseTag(CollapseStrategy.Center)).assertIsSelected()

        for (strategy in listOf(CollapseStrategy.Hide, CollapseStrategy.Side, CollapseStrategy.Center)) {
            row(collapseTag(strategy)).performClick()
            compose.runOnIdle { assertEquals(strategy, current.collapseStrategy) }
            row(collapseTag(strategy)).assertIsSelected()
        }
    }

    @Test
    fun expandOnlyOnTapIsStoredAndStepsAsideForHide() {
        show()
        page(SettingsPage.Toolbar)
        scrollToEnd()
        row(SETTINGS_EXPAND_ON_TAP_TAG).assertIsOff().assertIsEnabled().performClick()
        compose.runOnIdle { assertTrue(current.expandOnlyOnTap) }
        row(SETTINGS_EXPAND_ON_TAP_TAG).assertIsOn()

        // A hidden bar has nothing to tap: the switch shows off and cannot be changed.
        row(collapseTag(CollapseStrategy.Hide)).performClick()
        row(SETTINGS_EXPAND_ON_TAP_TAG).assertIsOff().assertIsNotEnabled()
        compose.runOnIdle { assertTrue("the stored choice is kept", current.expandOnlyOnTap) }

        row(collapseTag(CollapseStrategy.Center)).performClick()
        row(SETTINGS_EXPAND_ON_TAP_TAG).assertIsOn().assertIsEnabled().performClick()
        compose.runOnIdle { assertFalse(current.expandOnlyOnTap) }
    }

    @Test
    fun pinnedTabsAreIconsUnlessTheUserWantsTheirTitles() {
        tier = LayoutTier.Expanded
        show()
        page(SettingsPage.Toolbar)
        scrollToEnd()
        row(SETTINGS_PINNED_ICONS_TAG).assertIsOn().performClick()
        compose.runOnIdle { assertFalse(current.pinnedTabsAsIcons) }
        row(SETTINGS_PINNED_ICONS_TAG).assertIsOff()
    }

    @Test
    fun aPhoneWhoseBarHasNoTabsHasNothingToSayAboutPinnedOnes() {
        show()
        page(SettingsPage.Toolbar)
        scrollToEnd()
        compose.onNodeWithTag(SETTINGS_PINNED_ICONS_TAG).assertDoesNotExist()
    }

    @Test
    fun theGesturesStartAsTheyWereAndEachChoiceIsStored() {
        show()
        page(SettingsPage.Toolbar)
        val off = BarShortcut.Off
        for ((tag, chosen) in listOf(
            SETTINGS_SIDE_SWIPE_TAG to "Switch tabs",
            SETTINGS_SWIPE_UP_TAG to "Drag to all tabs",
            SETTINGS_SWIPE_DOWN_TAG to "Off",
            SETTINGS_HOLD_TAB_COUNT_TAG to "New tab",
            SETTINGS_HOLD_ADDRESS_TAG to "Off",
            SETTINGS_DOUBLE_TAP_TAG to "Off",
            SETTINGS_HOLD_MENU_TAG to "Off",
            SETTINGS_HOLD_MINI_PILL_TAG to "Off",
            SETTINGS_PULL_DOWN_TAG to "Refresh",
        )) {
            row(tag).assertIsEnabled().assertTextContains(chosen)
        }
        row(SETTINGS_SWIPE_UP_HOLD_TAG).assertIsNotEnabled().assertTextContains("Off")

        for (choice in SideSwipe.entries.reversed()) {
            choose(SETTINGS_SIDE_SWIPE_TAG, choice)
            compose.runOnIdle { assertEquals(choice, current.gestures.sideSwipe) }
        }
        for (choice in SwipeUp.entries) {
            choose(SETTINGS_SWIPE_UP_TAG, choice)
            compose.runOnIdle { assertEquals(choice, current.gestures.swipeUp) }
        }
        // Dragging to the tabs leaves nothing for holding to do, so that is not among its choices.
        for (choice in SwipeUp.entries - SwipeUp.DragToTabs) {
            choose(SETTINGS_SWIPE_UP_HOLD_TAG, choice)
            compose.runOnIdle { assertEquals(choice, current.gestures.swipeUpHold) }
        }
        choose(SETTINGS_SWIPE_UP_TAG, SwipeUp.DragToTabs)
        for (choice in SwipeDown.entries.reversed()) {
            choose(SETTINGS_SWIPE_DOWN_TAG, choice)
            compose.runOnIdle { assertEquals(choice, current.gestures.swipeDown) }
        }
        compose.onNodeWithTag(SETTINGS_UNFOLDED_SWIPE_UP_TAG).assertDoesNotExist()
        for (choice in TabCountHold.entries.reversed()) {
            choose(SETTINGS_HOLD_TAB_COUNT_TAG, choice)
            compose.runOnIdle { assertEquals(choice, current.gestures.holdTabCount) }
        }
        for (choice in BarShortcut.entries - off + off) {
            choose(SETTINGS_HOLD_ADDRESS_TAG, choice)
            choose(SETTINGS_DOUBLE_TAP_TAG, choice)
            compose.runOnIdle {
                assertEquals(choice, current.gestures.holdAddress)
                assertEquals(choice, current.gestures.doubleTapAddress)
            }
        }
        for (choice in MenuHold.entries.reversed()) {
            choose(SETTINGS_HOLD_MENU_TAG, choice)
            compose.runOnIdle { assertEquals(choice, current.gestures.holdMenu) }
        }
        for (choice in MiniPillHold.entries.reversed()) {
            choose(SETTINGS_HOLD_MINI_PILL_TAG, choice)
            compose.runOnIdle { assertEquals(choice, current.gestures.holdMiniPill) }
        }
        compose.runOnIdle { assertEquals(BarGestures(), current.gestures) }
        for (choice in PullDown.entries.reversed()) {
            choose(SETTINGS_PULL_DOWN_TAG, choice)
            compose.runOnIdle { assertEquals(BarGestures(pullDown = choice), current.gestures) }
        }
    }

    @Test
    fun aNewTabIsOfferedOnceWhereverTheAddressChoicesAre() {
        show()
        page(SettingsPage.Toolbar)
        val rows =
            listOf(
                SETTINGS_HOLD_ADDRESS_TAG,
                SETTINGS_DOUBLE_TAP_TAG,
                SETTINGS_HOLD_MENU_TAG,
                SETTINGS_HOLD_MINI_PILL_TAG,
            )
        for (tag in rows) {
            // Choosing it fails if two rows have its tag.
            choose(tag, BarShortcut.NewTab)
            row(tag).assertTextContains("New tab")
        }
    }

    @Test
    fun holdingTheSmallBarStepsAsideForHide() {
        show()
        page(SettingsPage.Toolbar)
        row(SETTINGS_HOLD_MENU_TAG).performClick()
        compose.onNodeWithTag(gestureChoiceTag(SETTINGS_HOLD_MENU_TAG, MiniPillHold.EditAddress)).assertDoesNotExist()
        compose.onNodeWithTag(gestureChoiceTag(SETTINGS_HOLD_MENU_TAG, MenuHold.Off)).performClick()
        choose(SETTINGS_HOLD_MINI_PILL_TAG, MiniPillHold.EditAddress)
        row(collapseTag(CollapseStrategy.Hide)).performClick()
        row(SETTINGS_HOLD_MINI_PILL_TAG)
            .assertIsNotEnabled()
            .assertTextContains("Make the bar shrink on scroll to use this.")
        compose.runOnIdle {
            assertEquals(
                "the stored choice is kept",
                MiniPillHold.EditAddress,
                current.gestures.holdMiniPill,
            )
        }

        for (strategy in listOf(CollapseStrategy.Side, CollapseStrategy.Center)) {
            row(collapseTag(strategy)).performClick()
            row(SETTINGS_HOLD_MINI_PILL_TAG).assertIsEnabled().assertTextContains("Edit address")
        }
    }

    @Test
    fun gesturesThisBarHasNoUseForStepAside() {
        tier = LayoutTier.Expanded
        show()
        page(SettingsPage.Toolbar)
        // The unfolded bar switches tabs in its strip while it is not small, and starts without a tab count.
        row(
            SETTINGS_SIDE_SWIPE_TAG,
        ).assertIsEnabled().assertTextContains("On the small bar after it shrinks on scroll.")
        row(collapseTag(CollapseStrategy.Hide)).performClick()
        row(
            SETTINGS_SIDE_SWIPE_TAG,
        ).assertIsNotEnabled().assertTextContains("Make the bar shrink on scroll to use this.")
        row(SETTINGS_SWIPE_UP_TAG).assertIsEnabled()
        row(SETTINGS_HOLD_TAB_COUNT_TAG).assertIsNotEnabled()

        compose.runOnIdle {
            settings.current.value =
                BrowserSettings(
                    customBarButtons =
                        mapOf(BarForm.OneRow to BarButtons(after = listOf(BarAction.Tabs, BarAction.Menu))),
                )
        }
        row(SETTINGS_HOLD_TAB_COUNT_TAG).assertIsEnabled()
    }

    @Test
    fun aFoldableHasItsOwnSwipesUpUnfolded() {
        folds = true
        show()
        page(SettingsPage.Toolbar)
        row(collapseTag(CollapseStrategy.Hide)).performClick()
        row(SETTINGS_SIDE_SWIPE_TAG).assertIsEnabled().assertTextContains("Only while folded.")
        row(collapseTag(CollapseStrategy.Center)).performClick()
        row(SETTINGS_SIDE_SWIPE_TAG).assertIsEnabled().assertTextContains("While unfolded, only on the small bar.")
        row(SETTINGS_SWIPE_UP_TAG).performClick()
        compose.onNodeWithTag(gestureChoiceTag(SETTINGS_SWIPE_UP_TAG, SwipeUp.ToggleRows)).assertExists()
        compose.onNodeWithTag(gestureChoiceTag(SETTINGS_SWIPE_UP_TAG, SwipeUp.TabSwitcher)).performClick()
        val shown = BarGestures(swipeUp = SwipeUp.TabSwitcher)

        compose.onNodeWithText("Unfolded gestures").performScrollTo().assertIsDisplayed()
        row(SETTINGS_UNFOLDED_SWIPE_UP_TAG).assertTextContains("Same as above")
        row(SETTINGS_UNFOLDED_SWIPE_UP_HOLD_TAG).assertTextContains("Same as above")
        for (choice in SwipeUp.entries + null) {
            choose(SETTINGS_UNFOLDED_SWIPE_UP_TAG, choice)
            compose.runOnIdle { assertEquals(shown.copy(unfoldedSwipeUp = choice), current.gestures) }
            if (choice == SwipeUp.DragToTabs) continue
            choose(SETTINGS_UNFOLDED_SWIPE_UP_HOLD_TAG, choice)
            compose.runOnIdle {
                assertEquals(
                    shown.copy(unfoldedSwipeUp = choice, unfoldedSwipeUpHold = choice),
                    current.gestures,
                )
            }
            choose(SETTINGS_UNFOLDED_SWIPE_UP_HOLD_TAG, null)
        }
        compose.runOnIdle { assertEquals(shown, current.gestures) }
    }

    @Test
    fun holdingASwipeUpIsMutedOnTheBarWhoseSwipeUpDragsToTheTabs() {
        folds = true
        show()
        page(SettingsPage.Toolbar)
        val reason = "Unavailable while Swipe up is Drag to all tabs."
        choose(SETTINGS_SWIPE_UP_TAG, SwipeUp.TabSwitcher)
        choose(SETTINGS_SWIPE_UP_HOLD_TAG, SwipeUp.NewTab)
        choose(SETTINGS_SWIPE_UP_TAG, SwipeUp.DragToTabs)
        row(SETTINGS_SWIPE_UP_TAG)
            .assertTextContains("Drag to all tabs")
            .assertTextContains("The page follows your finger. Further up are split view and a floating window.")
        // What was chosen for it is still there, for when it counts again.
        row(SETTINGS_SWIPE_UP_HOLD_TAG).assertIsNotEnabled().assertTextContains(reason).assertTextContains("New tab")
        row(SETTINGS_UNFOLDED_SWIPE_UP_HOLD_TAG).assertIsNotEnabled().assertTextContains(reason)

        // A choice of its own for the unfolded bar brings its hold back, and only that one's.
        choose(SETTINGS_UNFOLDED_SWIPE_UP_TAG, SwipeUp.TabSwitcher)
        row(SETTINGS_UNFOLDED_SWIPE_UP_HOLD_TAG).assertIsEnabled().performClick()
        compose
            .onNodeWithTag(gestureChoiceTag(SETTINGS_UNFOLDED_SWIPE_UP_HOLD_TAG, SwipeUp.DragToTabs))
            .assertDoesNotExist()
        compose.onNodeWithTag(gestureChoiceTag(SETTINGS_UNFOLDED_SWIPE_UP_HOLD_TAG, null)).performClick()
        // That goes by the choice of the folded one, which can still be made there.
        row(SETTINGS_SWIPE_UP_HOLD_TAG)
            .assertIsEnabled()
            .assertTextContains("Only applies unfolded while Swipe up is Drag to all tabs.")
        choose(SETTINGS_UNFOLDED_SWIPE_UP_HOLD_TAG, SwipeUp.Off)
        row(SETTINGS_SWIPE_UP_HOLD_TAG).assertIsNotEnabled().assertTextContains(reason)
        choose(SETTINGS_UNFOLDED_SWIPE_UP_HOLD_TAG, null)

        choose(SETTINGS_SWIPE_UP_TAG, SwipeUp.TabSwitcher)
        choose(SETTINGS_UNFOLDED_SWIPE_UP_TAG, SwipeUp.DragToTabs)
        row(SETTINGS_SWIPE_UP_HOLD_TAG).assertIsEnabled().assertTextContains("New tab")
        row(SETTINGS_UNFOLDED_SWIPE_UP_HOLD_TAG).assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(
                BarGestures(
                    swipeUp = SwipeUp.TabSwitcher,
                    swipeUpHold = SwipeUp.NewTab,
                    unfoldedSwipeUp = SwipeUp.DragToTabs,
                ),
                current.gestures,
            )
        }
    }

    @Test
    fun aTabletPicksTheRowsAmongTheStandardGestures() {
        tier = LayoutTier.Expanded
        show()
        page(SettingsPage.Toolbar)
        compose.onNodeWithTag(SETTINGS_UNFOLDED_SWIPE_UP_TAG).assertDoesNotExist()
        choose(SETTINGS_SWIPE_UP_TAG, SwipeUp.TabSwitcher)
        choose(SETTINGS_SWIPE_UP_HOLD_TAG, SwipeUp.ToggleRows)
        compose.runOnIdle { assertEquals(SwipeUp.ToggleRows, current.gestures.swipeUpHold) }
    }

    /** Picks [choice] from the options of the gesture's [row]. */
    private fun choose(
        row: String,
        choice: GestureChoice?,
    ) {
        row(row).performClick()
        compose.onNodeWithTag(gestureChoiceTag(row, choice)).performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test
    fun theUrlPillSideIsStoredButTheBarStaysAtTheBottom() {
        show()
        page(SettingsPage.Toolbar)
        scrollToEnd()
        row(pillSideTag(UrlPillSide.Right)).assertIsSelected()

        row(pillSideTag(UrlPillSide.Left)).performClick()

        compose.runOnIdle { assertEquals(UrlPillSide.Left, current.urlPillSide) }
        row(pillSideTag(UrlPillSide.Left)).assertIsSelected()
        row(pillSideTag(UrlPillSide.Right)).assertIsNotSelected()
        // v1 has no top-anchored bar to offer.
        compose.onNodeWithText("Top", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Bar position", substring = true, ignoreCase = true).assertDoesNotExist()
    }

    @Test
    fun theThemeIsStoredAndTheWholeThemeFollowsIt() {
        show()
        page(SettingsPage.Appearance)
        row(themeTag(ThemeMode.System)).assertIsSelected()
        compose.onNodeWithTag(THEME_PROBE_TAG).assertTextEquals("light")

        row(themeTag(ThemeMode.Dark)).performClick()
        compose.runOnIdle { assertEquals(ThemeMode.Dark, current.themeMode) }
        compose.onNodeWithTag(THEME_PROBE_TAG).assertTextEquals("dark")
        row(themeTag(ThemeMode.Dark)).assertIsSelected()

        row(themeTag(ThemeMode.Light)).performClick()
        compose.runOnIdle { assertEquals(ThemeMode.Light, current.themeMode) }
        compose.onNodeWithTag(THEME_PROBE_TAG).assertTextEquals("light")

        row(themeTag(ThemeMode.System)).performClick()
        compose.runOnIdle { assertEquals(ThemeMode.System, current.themeMode) }
    }

    @Test
    fun liveBlurTogglesFromTheWholeRow() {
        show()
        page(SettingsPage.Appearance)
        row(SETTINGS_LIVE_BLUR_TAG).assertIsOn().performClick()
        compose.runOnIdle { assertFalse(current.preferLiveBlur) }
        row(SETTINGS_LIVE_BLUR_TAG).assertIsOff().performClick()
        compose.runOnIdle { assertTrue(current.preferLiveBlur) }
        row(SETTINGS_LIVE_BLUR_TAG).assertIsOn()
    }

    @Test
    fun darkWebPagesTogglesFromTheWholeRow() {
        show()
        page(SettingsPage.Appearance)
        row(SETTINGS_DARK_PAGES_TAG).assertIsOff().performClick()
        compose.runOnIdle { assertTrue(current.darkPages) }
        row(SETTINGS_DARK_PAGES_TAG).assertIsOn().performClick()
        compose.runOnIdle { assertFalse(current.darkPages) }
        row(SETTINGS_DARK_PAGES_TAG).assertIsOff()
    }

    @Test
    fun darkWebPagesIsMutedUnderTheLightThemeAndKeepsItsChoice() {
        show()
        page(SettingsPage.Appearance)
        row(themeTag(ThemeMode.Dark)).performClick()
        row(SETTINGS_DARK_PAGES_TAG).assertIsEnabled().performClick()
        row(SETTINGS_DARK_PAGES_TAG).assertIsOn().assertTextContains("without a dark theme", substring = true)

        row(themeTag(ThemeMode.Light)).performClick()
        row(SETTINGS_DARK_PAGES_TAG)
            .assertIsOff()
            .assertIsNotEnabled()
            .assertTextContains("Only available in Dark or System theme", substring = true)
        compose.runOnIdle { assertTrue("the stored choice is kept", current.darkPages) }

        row(themeTag(ThemeMode.Dark)).performClick()
        row(SETTINGS_DARK_PAGES_TAG).assertIsOn().assertIsEnabled()
    }

    @Test
    fun darkWebPagesCanBeSetAheadOfTimeOnALightDevice() {
        show()
        page(SettingsPage.Appearance)
        row(SETTINGS_DARK_PAGES_TAG)
            .assertIsEnabled()
            .assertTextContains("when your device is in dark mode", substring = true)
            .performClick()
        compose.runOnIdle { assertTrue(current.darkPages) }
        row(SETTINGS_DARK_PAGES_TAG).assertIsOn()
    }

    @Test
    @Config(qualifiers = "+night")
    fun darkWebPagesRunsUnderSystemOnADarkDevice() {
        show()
        page(SettingsPage.Appearance)
        row(SETTINGS_DARK_PAGES_TAG)
            .assertIsEnabled()
            .assertTextContains("without a dark theme", substring = true)
    }

    @Test
    fun pureBlackAppliesAtOnceAndIsMutedUnderTheLightTheme() {
        show()
        page(SettingsPage.Appearance)
        row(themeTag(ThemeMode.Dark)).performClick()
        row(SETTINGS_PURE_BLACK_TAG)
            .assertIsOff()
            .assertIsEnabled()
            .assertTextContains("true black backgrounds", substring = true)
            .performClick()
        compose.runOnIdle { assertTrue(current.pureBlack) }
        row(SETTINGS_PURE_BLACK_TAG).assertIsOn()
        compose.onNodeWithTag(THEME_PROBE_TAG).assertTextEquals("black")

        row(themeTag(ThemeMode.Light)).performClick()
        row(SETTINGS_PURE_BLACK_TAG)
            .assertIsOff()
            .assertIsNotEnabled()
            .assertTextContains("Only available in Dark or System theme", substring = true)
        compose.runOnIdle { assertTrue("the stored choice is kept", current.pureBlack) }
        compose.onNodeWithTag(THEME_PROBE_TAG).assertTextEquals("light")

        row(themeTag(ThemeMode.Dark)).performClick()
        compose.onNodeWithTag(THEME_PROBE_TAG).assertTextEquals("black")
        row(SETTINGS_PURE_BLACK_TAG).assertIsOn().performClick()
        compose.runOnIdle { assertFalse(current.pureBlack) }
        compose.onNodeWithTag(THEME_PROBE_TAG).assertTextEquals("dark")
    }

    @Test
    fun pureBlackCanBeSetAheadOfTimeOnALightDevice() {
        show()
        page(SettingsPage.Appearance)
        row(SETTINGS_PURE_BLACK_TAG)
            .assertIsEnabled()
            .assertTextContains("when your device switches to dark mode", substring = true)
            .performClick()
        compose.runOnIdle { assertTrue(current.pureBlack) }
        row(SETTINGS_PURE_BLACK_TAG).assertIsOn()
        compose.onNodeWithTag(THEME_PROBE_TAG).assertTextEquals("light")
    }

    @Test
    @Config(qualifiers = "+night")
    fun pureBlackFollowsADarkDeviceUnderSystem() {
        show()
        page(SettingsPage.Appearance)
        row(SETTINGS_PURE_BLACK_TAG).performClick()
        compose.onNodeWithTag(THEME_PROBE_TAG).assertTextEquals("black")
    }

    @Test
    fun siteTintIsOffUntilTurnedOnInAnyTheme() {
        show()
        page(SettingsPage.Appearance)
        row(SETTINGS_SITE_TINT_TAG).assertIsOff().assertIsEnabled().performClick()
        compose.runOnIdle { assertTrue(current.siteTint) }
        row(themeTag(ThemeMode.Dark)).performClick()
        row(SETTINGS_SITE_TINT_TAG).assertIsOn().assertIsEnabled().performClick()
        compose.runOnIdle { assertFalse(current.siteTint) }
    }

    @Test
    fun trackingProtectionLevelIsStored() {
        show()
        page(SettingsPage.Tracking)
        row(trackingTag(TrackingProtectionLevel.Standard)).assertIsSelected()

        row(trackingTag(TrackingProtectionLevel.Strict)).performClick()

        compose.runOnIdle { assertEquals(TrackingProtectionLevel.Strict, current.trackingProtectionLevel) }
        row(trackingTag(TrackingProtectionLevel.Strict)).assertIsSelected()
        row(trackingTag(TrackingProtectionLevel.Standard)).assertIsNotSelected()
    }

    @Test
    fun theAdBlockerCardShowsItsStatusAndChecksForUpdatesOnRequest() {
        show()
        page(SettingsPage.AdBlocker)
        row(AD_BLOCKER_STATUS_CARD_TAG).assertTextContains("1.62.0", substring = true)
        row(SETTINGS_ADBLOCK_CHECK_TAG).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf(true), extensions.updateChecks) }

        // A newer release on AMO is pointed out; Fetch does not install it by itself.
        compose.runOnIdle {
            extensions.status.value =
                AdBlockerStatus.Installed("1.62.0", enabledInPrivate = true, newerOnAmo = "1.63.0")
        }
        row(SETTINGS_ADBLOCK_CHECK_TAG).assertTextContains("1.63.0", substring = true)

        // While a check runs there is nothing to start again.
        compose.runOnIdle { extensions.status.value = AdBlockerStatus.Checking }
        row(SETTINGS_ADBLOCK_CHECK_TAG).assertIsNotEnabled()
    }

    @Test
    fun aCheckOfACurrentInstallShowsItRunsAndThatItFinished() {
        show()
        page(SettingsPage.AdBlocker)
        row(SETTINGS_ADBLOCK_CHECK_TAG).performClick()
        // The installer keeps a working copy Installed while it checks, and says it is running.
        compose.runOnIdle { extensions.running.value = true }
        row(SETTINGS_ADBLOCK_CHECK_TAG).assertIsNotEnabled().assertTextContains("Checking", substring = true)

        compose.runOnIdle { extensions.running.value = false }
        row(SETTINGS_ADBLOCK_CHECK_TAG).assertIsEnabled().assertTextContains("Checked just now", substring = true)
        compose.runOnIdle { assertEquals(listOf(true), extensions.updateChecks) }
    }

    @Test
    fun aFailedInstallOffersRetryAndNoUpdateCheck() {
        extensions.status.value = AdBlockerStatus.OfflineRetry(AdBlockerProblem.Network)
        show()
        page(SettingsPage.AdBlocker)
        row(AD_BLOCKER_STATUS_CARD_TAG)
        compose.onNodeWithText("Retry").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, extensions.retries) }
        row(SETTINGS_ADBLOCK_CHECK_TAG).assertIsNotEnabled()
        compose.runOnIdle { assertTrue(extensions.updateChecks.isEmpty()) }
    }

    @Test
    fun clearingBrowsingHistoryAsksFirstAndKeepsTheRest() {
        show()
        page(SettingsPage.BrowsingData)
        row(SETTINGS_CLEAR_DATA_TAG).performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(1, history.state.value.size) }

        row(SETTINGS_CLEAR_DATA_TAG).performClick()
        compose.onNodeWithText("Browsing history").assertIsSelected()
        compose.onNodeWithText("Clear").performClick()

        compose.runOnIdle {
            assertTrue(history.state.value.isEmpty())
            assertEquals(1, sites.state.value.size)
            assertEquals(0, engineClears)
        }
        assertEquals("Browsing data cleared", ShadowToast.getTextOfLatestToast())
    }

    /** A page of [SITES] that offers its search while [offered]. */
    private fun showSearchable(offered: () -> Boolean = { true }) {
        openPage = SettingsPage.BrowsingData
        show(
            siteDataContent = { state ->
                val listed = if (offered()) SITES.map { SiteData(it, 1) } else emptyList()
                SideEffect { state.list = SiteDataList.Sites(listed, emptyList()) }
                Column {
                    SITES.filter { state.query in it }.forEach { Text(it, Modifier.height(48.dp)) }
                }
            },
        )
    }

    private val searchField get() = compose.onNodeWithTag(LIBRARY_SEARCH_TAG)

    @Test
    fun theSiteSearchFloatsAboveTheDockAndFiltersFromTheTop() {
        showSearchable()
        row(SETTINGS_CLEAR_DATA_TAG).assertTextContains("Clear browsing data")
        val dock = compose.onNodeWithTag(SETTINGS_DOCK_TAG).getUnclippedBoundsInRoot()
        val field = searchField.assertIsDisplayed().getUnclippedBoundsInRoot()
        // The dock's tag is inside its 4 dp inset, so the glass is 8 dp apart.
        assertEquals(12f, (dock.top - field.bottom).value, 1f)

        // It stays put as the page scrolls, and the last row scrolls clear of it.
        compose.onNodeWithText(SITES.last()).performScrollTo()
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performTouchInput { swipeUp() }
        assertEquals(field, searchField.getUnclippedBoundsInRoot())
        val last = compose.onNodeWithText(SITES.last()).getUnclippedBoundsInRoot()
        assertTrue("$last is under $field", last.bottom <= field.top)

        searchField.performTextInput("site1")
        compose.onNodeWithText("site2.example").assertDoesNotExist()
        compose.onNodeWithTag(SETTINGS_CLEAR_DATA_TAG).assertIsDisplayed()
        compose.onNodeWithText("site1.example").assertIsDisplayed()
    }

    @Test
    fun theSiteSearchStepsAsideForThePickerAndStartsOverWithThePage() {
        showSearchable()
        searchField.performTextInput("site1")
        compose.onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG).performClick()
        searchField.assertDoesNotExist()
        compose.onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG).performClick()
        searchField.assertTextContains("site1").assertIsNotFocused()

        page(SettingsPage.About)
        searchField.assertDoesNotExist()
        page(SettingsPage.BrowsingData)
        searchField.assertIsDisplayed()
        compose.onNodeWithText("site2.example").assertExists()
    }

    @Test
    fun theKeyboardLearnsNoSearchOverPrivateTabs() {
        isPrivate = true
        showSearchable()
        searchField.performClick()
        assertFalse(compose.keyboardMayLearn())
    }

    @Test
    fun holdingThePickerOpenPutsTheKeyboardAway() {
        showSearchable()
        searchField.performTextInput("site1")
        compose.onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG).performTouchInput { longClick() }
        compose.onNodeWithTag(SETTINGS_PICKER_TAG).assertExists()
        compose.onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG).performClick()
        searchField.assertIsNotFocused()
    }

    @Test
    fun theSiteSearchIsThereOnlyWhileThePageOffersIt() {
        var offered by mutableStateOf(false)
        showSearchable { offered }
        searchField.assertDoesNotExist()
        compose.runOnIdle { offered = true }
        searchField.assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun onAWideScreenTheSiteSearchIsAtTheBottomOfThePage() {
        tier = LayoutTier.Expanded
        showSearchable()
        val pane = compose.onNodeWithTag(SETTINGS_TAG).getUnclippedBoundsInRoot()
        val field = searchField.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(12f, (pane.bottom - field.bottom).value, 1f)
        val list = compose.onNodeWithTag(settingsPageTag(SettingsPage.BrowsingData)).getUnclippedBoundsInRoot()
        assertTrue("$field is over the pages at $list", field.left >= list.right)

        searchField.performTextInput("site1")
        compose.runOnIdle { tier = LayoutTier.Compact }
        searchField.assertTextContains("site1")
    }

    @Test
    @Config(qualifiers = "w900dp-h480dp")
    fun inAShortWideWindowTheLastPageScrollsClearOfTheGlassBehindTheSearch() {
        tier = LayoutTier.Expanded
        showSearchable()
        val field = searchField.assertIsDisplayed().getUnclippedBoundsInRoot()
        compose.onNodeWithTag(settingsPageTag(SettingsPage.About)).performScrollTo()
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput {
            swipe(Offset(100.dp.toPx(), 400.dp.toPx()), Offset(100.dp.toPx(), 100.dp.toPx()))
        }
        val last = compose.onNodeWithTag(settingsPageTag(SettingsPage.About)).getUnclippedBoundsInRoot()
        assertTrue("$last is under the glass behind $field", last.bottom <= field.top)
    }

    @Test
    fun clearingEverythingAlsoClearsSiteDataAndFinishedDownloads() {
        show()
        page(SettingsPage.BrowsingData)
        row(SETTINGS_CLEAR_DATA_TAG).performClick()
        compose.onNodeWithText("All browsing data").performClick()
        compose.onNodeWithText("Clear").performClick()

        compose.runOnIdle {
            assertTrue(history.state.value.isEmpty())
            assertTrue(sites.state.value.isEmpty())
            assertEquals(listOf(2L), downloads.state.value.map { it.id })
            assertEquals(1, engineClears)
        }
        assertEquals("Browsing data cleared", ShadowToast.getTextOfLatestToast())
        row(SETTINGS_CLEAR_DATA_TAG).assertIsEnabled()
    }

    @Test
    fun aClearStillRunningIsShownAfterSettingsClosesAndOpensAgain() {
        val gate = CompletableDeferred<Unit>()
        engineClearGate = gate
        show()
        page(SettingsPage.BrowsingData)
        row(SETTINGS_CLEAR_DATA_TAG).performClick()
        compose.onNodeWithText("All browsing data").performClick()
        compose.onNodeWithText("Clear").performClick()
        row(SETTINGS_CLEAR_DATA_TAG).assertIsNotEnabled()

        compose.onNodeWithTag(SETTINGS_BACK_TAG).performClick()
        compose.runOnIdle { open = true }
        page(SettingsPage.BrowsingData)
        row(SETTINGS_CLEAR_DATA_TAG).assertIsNotEnabled().assertTextContains("Clearing", substring = true)

        compose.runOnIdle { gate.complete(Unit) }
        row(SETTINGS_CLEAR_DATA_TAG).assertIsEnabled()
        assertEquals("Browsing data cleared", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun theAddressSideReadsLeftToRightInARightToLeftLanguage() {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                FetchTheme {
                    var shown by remember { mutableStateOf(SettingsPage.Toolbar) }
                    SettingsScreen(
                        page = shown,
                        onPageChange = { shown = it },
                        settings = BrowserSettings(),
                        adBlocker = AdBlockerStatus.NotInstalled,
                        about = ABOUT,
                        actions =
                            SettingsActions(
                                {},
                                {},
                                {},
                                {},
                                {},
                                { _, _ -> },
                                {},
                                {},
                                {},
                                {},
                                {},
                                {},
                                {},
                                {},
                                {},
                                {},
                                {},
                                {},
                            ),
                        onBack = {},
                    )
                }
            }
        }
        val left = row(pillSideTag(UrlPillSide.Left)).fetchSemanticsNode().boundsInRoot
        val right = compose.onNodeWithTag(pillSideTag(UrlPillSide.Right)).fetchSemanticsNode().boundsInRoot
        assertTrue(left.left < right.left)
        // Options that are not sides follow the reading direction.
        page(SettingsPage.Appearance)
        val system = row(themeTag(ThemeMode.System)).fetchSemanticsNode().boundsInRoot
        val dark = compose.onNodeWithTag(themeTag(ThemeMode.Dark)).fetchSemanticsNode().boundsInRoot
        assertTrue(system.left > dark.left)
    }

    @Test
    fun appearanceSwitchesTheAppIcon() {
        show()
        page(SettingsPage.Appearance)
        compose.onNodeWithText("App icon").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Dev app icon").performScrollTo().assertIsDisplayed()
        row(appIconTag(AppIcon.Dev)).assertIsSelected().assertTextEquals("Dev")
        row(appIconTag(AppIcon.Stable)).assertIsNotSelected().assertTextEquals("Stable")
        row(appIconTag(AppIcon.Preview)).assertIsNotSelected().assertTextEquals("Preview")

        row(appIconTag(AppIcon.Preview)).performClick()

        compose.runOnIdle { assertEquals(listOf(AppIcon.Preview), launcher.shown) }
        row(appIconTag(AppIcon.Preview)).assertIsSelected()
        row(appIconTag(AppIcon.Dev)).assertIsNotSelected()
        compose.onNodeWithContentDescription("Preview app icon").assertIsDisplayed()
        compose.onNodeWithContentDescription("Dev app icon").assertDoesNotExist()
    }

    @Test
    fun previewOffersStablesIconBesideItsOwn() {
        channel = ReleaseChannel.Preview
        show()
        page(SettingsPage.Appearance)
        row(appIconTag(AppIcon.Preview)).assertIsSelected()
        row(appIconTag(AppIcon.Stable)).assertIsNotSelected()
        compose.onNodeWithTag(appIconTag(AppIcon.Dev)).assertDoesNotExist()
    }

    @Test
    fun stableHasNoAppIconToPick() {
        channel = ReleaseChannel.Stable
        show()
        page(SettingsPage.Appearance)
        row(themeTag(ThemeMode.System)).assertIsDisplayed()
        compose.onNodeWithText("App icon").assertDoesNotExist()
        for (icon in AppIcon.entries) compose.onNodeWithTag(appIconTag(icon)).assertDoesNotExist()
    }

    @Test
    fun anIconThatCannotBeChangedSaysSoAndStays() {
        launcher.failAtWrite = 1
        show()
        page(SettingsPage.Appearance)
        row(appIconTag(AppIcon.Stable)).performClick()

        row(appIconTag(AppIcon.Dev)).assertIsSelected()
        assertEquals("Couldn’t change the app icon", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun aClearThatFailsSaysSo() {
        engineClearFailure = IllegalStateException("engine is gone")
        show()
        page(SettingsPage.BrowsingData)
        row(SETTINGS_CLEAR_DATA_TAG).performClick()
        compose.onNodeWithText("All browsing data").performClick()
        compose.onNodeWithText("Clear").performClick()

        compose.runOnIdle { assertTrue(history.state.value.isEmpty()) }
        assertEquals("Couldn’t clear some browsing data", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun aboutNamesTheBuildItsChannelEngineAndLicense() {
        show()
        page(SettingsPage.About)
        row(SETTINGS_VERSION_TAG).assertTextContains("0.1.0-dev (1200000042)", substring = true)
        row(SETTINGS_CHANNEL_TAG).assertTextContains("Preview", substring = true)
        row(SETTINGS_ENGINE_TAG).assertTextContains("GeckoView 146.0", substring = true)
        row(SETTINGS_LICENSE_TAG).assertTextContains("MIT License", substring = true)
        compose.onNodeWithTag(SETTINGS_UPDATES_TAG).assertDoesNotExist()

        row(SETTINGS_SOURCE_TAG).performClick()
        compose.runOnIdle { assertEquals(listOf(SOURCE_URL), openedLinks) }
    }

    @Test
    fun developerModeBringsUpItsPageAndKeepsItsSwitches() {
        show()
        page(SettingsPage.About)
        compose.onNodeWithTag(SETTINGS_DEVELOPER_TAG).assertDoesNotExist()
        row(SETTINGS_DEVELOPER_MODE_TAG).assertIsOff().performClick()
        row(SETTINGS_DEVELOPER_TAG).performClick()
        assertOnPage(SettingsPage.Developer)
        row(SETTINGS_DEV_CONSOLE_TAG).assertIsOff().performClick()
        row(SETTINGS_DEV_CONSOLE_TAG).assertIsOn()
        compose.runOnIdle { assertTrue(settings.current.value.isDevConsoleOn) }

        page(SettingsPage.About)
        row(SETTINGS_DEVELOPER_MODE_TAG).assertIsOn().performClick()
        compose.onNodeWithTag(SETTINGS_DEVELOPER_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertFalse(settings.current.value.isDevConsoleOn)
            assertTrue(settings.current.value.devConsoleEnabled)
        }
    }

    @Test
    fun theStableChannelIsNamedToo() {
        compose.setContent {
            FetchTheme {
                var shown by remember { mutableStateOf(SettingsPage.About) }
                SettingsScreen(
                    page = shown,
                    onPageChange = { shown = it },
                    settings = BrowserSettings(),
                    adBlocker = AdBlockerStatus.NotInstalled,
                    about = ABOUT.copy(channel = ReleaseChannel.Stable),
                    actions =
                        SettingsActions(
                            {},
                            {},
                            {},
                            {},
                            {},
                            { _, _ -> },
                            {},
                            {},
                            {},
                            {},
                            {},
                            {},
                            {},
                            {},
                            {},
                            {},
                            {},
                            {},
                        ),
                    onBack = {},
                )
            }
        }
        row(SETTINGS_CHANNEL_TAG).assertTextContains("Stable", substring = true)
        // Before the engine starts, there is no installed copy to check.
        page(SettingsPage.AdBlocker)
        row(SETTINGS_ADBLOCK_CHECK_TAG).assertIsNotEnabled()
    }

    @Test
    fun theUpdaterHasAPageOfItsOwnNotAbout() {
        show(updatesContent = { Text("Up to date") })
        page(SettingsPage.About)
        compose.onNodeWithTag(SETTINGS_UPDATES_TAG).assertDoesNotExist()

        page(SettingsPage.Updates)
        compose.onNodeWithTag(SETTINGS_UPDATES_TAG).assertIsDisplayed()
        compose.onNode(hasText("Up to date") and hasAnyAncestor(hasTestTag(SETTINGS_UPDATES_TAG))).assertIsDisplayed()
    }

    @Test
    fun settingsCanOpenOnTheUpdatesPage() {
        open = false
        show(updatesContent = { Text("Up to date") })

        openPage = SettingsPage.Updates
        open = true
        compose.waitForIdle()
        assertOnPage(SettingsPage.Updates)

        // Opened from the menu again, it starts on the first page.
        open = false
        compose.waitForIdle()
        openPage = SettingsPage.First
        open = true
        compose.waitForIdle()
        assertOnPage(SettingsPage.First)
    }

    @Test
    fun theBackButtonAndSystemBackClose() {
        show()
        compose.onNodeWithTag(SETTINGS_TAG).assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_BACK_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        assertEquals(1, closes)

        compose.runOnIdle { open = true }
        compose.onNodeWithTag(SETTINGS_TAG).assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        assertEquals(2, closes)
    }

    @Test
    fun aClosedSettingsLeavesBackToOthers() {
        open = false
        show()
        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertFalse(compose.activity.onBackPressedDispatcher.hasEnabledCallbacks())
        }
    }

    @Test
    fun eachPageShowsOnlyItsOwnSettings() {
        show()
        assertOnPage(SettingsPage.Toolbar)
        row(collapseTag(CollapseStrategy.Center)).assertIsDisplayed()
        for (other in listOf(
            searchEngineTag(SearchEngines.Google),
            themeTag(ThemeMode.System),
            trackingTag(TrackingProtectionLevel.Standard),
            SETTINGS_ADBLOCK_CHECK_TAG,
            SETTINGS_CLEAR_DATA_TAG,
            SETTINGS_VERSION_TAG,
        )) {
            compose.onNodeWithTag(other).assertDoesNotExist()
        }

        page(SettingsPage.Search)
        assertOnPage(SettingsPage.Search)
        row(searchEngineTag(SearchEngines.Google)).assertIsDisplayed()
        compose.onNodeWithTag(collapseTag(CollapseStrategy.Center)).assertDoesNotExist()
    }

    @Test
    fun theDockPicksPagesFromACardAboveIt() {
        show()
        compose.onNodeWithTag(SETTINGS_DOCK_TAG).assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_PICKER_TAG).assertDoesNotExist()

        compose.onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG).assertTextContains("Toolbar").performClick()
        compose.onNodeWithTag(SETTINGS_PICKER_TAG).assertIsDisplayed()
        for (each in SettingsPage.entries.filter {
            it.parent == null
        }) {
            compose.onNodeWithTag(settingsPageTag(each)).assertIsDisplayed()
        }
        compose.onNodeWithTag(settingsPageTag(SettingsPage.Toolbar)).assertIsSelected()
        // The picker sits above the dock, not over it.
        val picker = compose.onNodeWithTag(SETTINGS_PICKER_TAG).fetchSemanticsNode().boundsInRoot
        val dock = compose.onNodeWithTag(SETTINGS_DOCK_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue(picker.bottom <= dock.top)

        compose.onNodeWithTag(settingsPageTag(SettingsPage.Tracking)).performClick()
        compose.onNodeWithTag(SETTINGS_PICKER_TAG).assertDoesNotExist()
        assertOnPage(SettingsPage.Tracking)
        compose.onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG).assertTextContains("Tracking")
        row(trackingTag(TrackingProtectionLevel.Standard)).assertIsDisplayed()
    }

    @Test
    fun theFirstSectionStartsWithToolbarAndEndsWithTranslation() {
        tier = LayoutTier.Expanded
        show()
        val listed =
            listOf(
                SettingsPage.Toolbar,
                SettingsPage.Links,
                SettingsPage.Appearance,
                SettingsPage.Search,
                SettingsPage.Translation,
            )
        val rest = SettingsPage.entries.filter { it.section != SettingsSection.Browsing && it.parent == null }
        val tops =
            (listed + rest).map {
                compose
                    .onNodeWithTag(settingsPageTag(it))
                    .fetchSemanticsNode()
                    .boundsInRoot.top
            }
        assertEquals("from top to bottom", tops.sorted(), tops)
    }

    @Test
    fun aHurriedSecondTapInThePickerPicksNothingMore() {
        show()
        compose.onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG).performClick()
        val other = compose.onNodeWithTag(settingsPageTag(SettingsPage.About)).fetchSemanticsNode().boundsInRoot

        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(settingsPageTag(SettingsPage.Tracking)).performClick()
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithTag(SETTINGS_PICKER_TAG).assertExists()
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput { click(other.center) }
        compose.mainClock.autoAdvance = true

        compose.onNodeWithTag(SETTINGS_PICKER_TAG).assertDoesNotExist()
        assertOnPage(SettingsPage.Tracking)
    }

    @Test
    fun backPutsThePickerAwayBeforeItClosesSettings() {
        show()
        compose.onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_PICKER_TAG).assertIsDisplayed()

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag(SETTINGS_PICKER_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SETTINGS_TAG).assertIsDisplayed()
        assertEquals(0, closes)

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        assertEquals(1, closes)
    }

    @Test
    // Tall enough that there is something of the page above the picker.
    @Config(qualifiers = "w411dp-h1100dp")
    fun aTapBesideThePickerPutsItAwayAndDoesNothingElse() {
        settings.current.value = BrowserSettings(searchEngineId = SearchEngines.DuckDuckGo.id)
        show()
        page(SettingsPage.Search)
        compose.onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_PICKER_TAG).assertIsDisplayed()

        // Over the search engine at the top, which the tap must not choose.
        val engine = compose.onNodeWithTag(searchEngineTag(SearchEngines.Google)).fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput { click(engine.center) }

        compose.onNodeWithTag(SETTINGS_PICKER_TAG).assertDoesNotExist()
        compose.runOnIdle { assertEquals(SearchEngines.DuckDuckGo, current.searchEngine) }
        assertOnPage(SettingsPage.Search)
    }

    @Test
    fun holdingThePageNameAndSlidingPicksThePageLetGoOn() {
        show()
        val selector = compose.onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG)
        selector.performTouchInput {
            down(center)
            moveBy(Offset.Zero, delayMillis = viewConfiguration.longPressTimeoutMillis + 100)
        }
        compose.onNodeWithTag(SETTINGS_PICKER_TAG).assertIsDisplayed()

        val from = selector.fetchSemanticsNode().boundsInRoot
        val target = compose.onNodeWithTag(settingsPageTag(SettingsPage.AdBlocker)).fetchSemanticsNode().boundsInRoot
        selector.performTouchInput {
            moveTo(target.center - from.topLeft)
            up()
        }

        compose.onNodeWithTag(SETTINGS_PICKER_TAG).assertDoesNotExist()
        assertOnPage(SettingsPage.AdBlocker)
    }

    @Test
    fun aWideWindowListsThePagesInAColumnBesideTheOpenOne() {
        tier = LayoutTier.Expanded
        show()
        compose.onNodeWithTag(SETTINGS_DOCK_TAG).assertDoesNotExist()
        for (each in SettingsPage.entries.filter {
            it.parent == null
        }) {
            compose.onNodeWithTag(settingsPageTag(each)).assertIsDisplayed()
        }
        compose.onNodeWithTag(settingsPageTag(SettingsPage.Toolbar)).assertIsSelected()
        val column = compose.onNodeWithTag(settingsPageTag(SettingsPage.Toolbar)).fetchSemanticsNode().boundsInRoot
        val title = compose.onNodeWithTag(SETTINGS_PAGE_TITLE_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue(column.right <= title.left)

        compose.onNodeWithTag(settingsPageTag(SettingsPage.About)).performClick()
        assertOnPage(SettingsPage.About)
        compose.onNodeWithTag(settingsPageTag(SettingsPage.About)).assertIsSelected()
        compose.onNodeWithTag(settingsPageTag(SettingsPage.Toolbar)).assertIsNotSelected()

        compose.onNodeWithTag(SETTINGS_BACK_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        assertEquals(1, closes)
    }

    @Test
    fun aTierChangeKeepsTheOpenPage() {
        show()
        page(SettingsPage.Appearance)

        compose.runOnIdle { tier = LayoutTier.Expanded }
        assertOnPage(SettingsPage.Appearance)
        compose.onNodeWithTag(settingsPageTag(SettingsPage.Appearance)).assertIsSelected()

        compose.runOnIdle { tier = LayoutTier.Compact }
        assertOnPage(SettingsPage.Appearance)
        compose.onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG).assertTextContains("Appearance")
    }

    @Test
    fun settingsOpensAgainOnItsFirstPage() {
        show()
        page(SettingsPage.About)
        compose.onNodeWithTag(SETTINGS_BACK_TAG).performClick()
        compose.runOnIdle { open = true }
        assertOnPage(SettingsPage.Toolbar)
    }

    @Test
    @Config(qualifiers = "w411dp-h480dp")
    fun theTitleSettlesIntoAPillThatScrollsBackUp() {
        show()
        page(SettingsPage.About)
        compose.onNodeWithTag(SETTINGS_TITLE_PILL_TAG).assertDoesNotExist()

        compose.onNodeWithTag(SETTINGS_SOURCE_TAG).performScrollTo()
        compose
            .onNodeWithTag(SETTINGS_TITLE_PILL_TAG)
            .assertIsDisplayed()
            .assertTextEquals("About")
            .performClick()

        compose.onNodeWithTag(SETTINGS_TITLE_PILL_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SETTINGS_PAGE_TITLE_TAG).assertIsDisplayed()
    }

    private companion object {
        const val THEME_PROBE_TAG = "themeProbe"
        val DOCK_ROOM = 140.dp
        val SITES = (1..40).map { "site$it.example" }
        val ABOUT =
            AboutInfo(
                versionName = "0.1.0-dev",
                versionCode = 1_200_000_042,
                channel = ReleaseChannel.Preview,
                engine = EngineInfo("GeckoView", "146.0"),
            )
    }
}
