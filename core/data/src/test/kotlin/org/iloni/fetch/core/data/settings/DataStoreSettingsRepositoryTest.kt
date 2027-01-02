package org.iloni.fetch.core.data.settings

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.DataModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DataStoreSettingsRepositoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun TestScope.store(file: File = folder.newFolder().resolve("settings.preferences_pb")) =
        DataModule.settingsStore(scope = backgroundScope) { file }

    @Test
    fun defaultsUntilChanged() =
        runTest {
            val settings = DataStoreSettingsRepository(store()).settings.first()

            assertEquals(CollapseStrategy.Center, settings.collapseStrategy)
            assertEquals(UrlPillSide.Right, settings.urlPillSide)
            assertEquals(BarPosition.Bottom, settings.barPosition)
            assertEquals(SearchEngines.Default, settings.searchEngine)
            assertEquals(ThemeMode.System, settings.themeMode)
            assertEquals(TrackingProtectionLevel.Standard, settings.trackingProtectionLevel)
            assertTrue(settings.preferLiveBlur)
            assertFalse(settings.expandOnlyOnTap)
            assertFalse(settings.darkPages)
            assertFalse(settings.pureBlack)
            assertFalse(settings.siteTint)
            assertEquals(LinkPreviewMode.Off, settings.linkPreviews)
            assertFalse(settings.developerMode)
            assertFalse(settings.devConsoleEnabled)
            assertTrue(settings.pinnedTabsAsIcons)
            // The bar as it was before it could be changed.
            assertEquals(ExpandedBarStyle.OneRow, settings.expandedBarStyle)
            assertEquals(CompactBarStyle.OneRow, settings.compactBarStyle)
            val controls = listOf(BarAction.Tabs, BarAction.Menu)
            assertEquals(BarButtons(after = controls), settings.barButtons(BarForm.Pill))
            assertEquals(BarButtons(after = listOf(BarAction.Menu)), settings.barButtons(BarForm.OneRow))
        }

    @Test
    fun eachBarKeepsButtonsOfItsOwn() =
        runTest {
            val repository = DataStoreSettingsRepository(store())
            val pill = BarButtons(before = listOf(BarAction.Share), after = listOf(BarAction.Reload, BarAction.Menu))
            val bare = BarButtons(after = listOf(BarAction.Menu))

            repository.setExpandedBarStyle(ExpandedBarStyle.TwoRows)
            repository.setBarButtons(BarForm.Pill, pill)
            // A bare bar is a choice too, where the default has buttons.
            repository.setBarButtons(BarForm.TwoRows, bare)

            val settings = repository.settings.first()
            assertEquals(ExpandedBarStyle.TwoRows, settings.expandedBarStyle)
            assertEquals(pill, settings.barButtons(BarForm.Pill))
            assertEquals(BarForm.OneRow.defaultButtons, settings.barButtons(BarForm.OneRow))
            assertEquals(bare, settings.barButtons(BarForm.TwoRows))

            repository.setBarButtons(BarForm.TwoRows, BarForm.TwoRows.defaultButtons)
            repository.setBarButtons(BarForm.Pill, BarForm.Pill.defaultButtons)
            assertEquals(emptyMap<BarForm, BarButtons>(), repository.settings.first().customBarButtons)
        }

    @Test
    fun barsFromBeforePhonesHadTwoRowsStayAsTheyWere() =
        runTest {
            val store = store()
            store.edit {
                it[stringPreferencesKey("bar_buttons_pill")] = "share,address,reload,menu"
                it[stringPreferencesKey("bar_buttons_two_rows")] = "back,address,menu"
                it[stringPreferencesKey("expanded_bar_style")] = "TwoRows"
                it[stringPreferencesKey("gesture_swipe_up")] = "toggle_rows"
            }
            val repository = DataStoreSettingsRepository(store)
            val before = repository.settings.first()
            val pill = BarButtons(before = listOf(BarAction.Share), after = listOf(BarAction.Reload, BarAction.Menu))
            assertEquals(CompactBarStyle.OneRow, before.compactBarStyle)
            assertEquals(ExpandedBarStyle.TwoRows, before.expandedBarStyle)
            assertEquals(pill, before.barButtons(BarForm.Pill))
            assertEquals(BarForm.PhoneCard.defaultButtons, before.barButtons(BarForm.PhoneCard))
            assertEquals(SwipeUp.ToggleRows, before.gestures.swipeUp)

            // Each layout keeps its own from there.
            val card = BarButtons(before = listOf(BarAction.Share), below = listOf(BarAction.Tabs, BarAction.Menu))
            repository.setCompactBarStyle(CompactBarStyle.TwoRows)
            repository.setBarButtons(BarForm.PhoneCard, card)
            val after = repository.settings.first()
            assertEquals(CompactBarStyle.TwoRows, after.compactBarStyle)
            assertEquals(ExpandedBarStyle.TwoRows, after.expandedBarStyle)
            assertEquals(card, after.barButtons(BarForm.PhoneCard))
            assertEquals(before.customBarButtons, after.customBarButtons - BarForm.PhoneCard)
        }

    @Test
    fun actionsThisVersionDoesNotKnowAreLeftOut() =
        runTest {
            val store = store()
            store.edit {
                it[stringPreferencesKey("bar_buttons_pill")] = "teleport,back,address,share,,back,hologram"
                it[stringPreferencesKey("bar_buttons_one_row")] = "reload,share"
                it[stringPreferencesKey("expanded_bar_style")] = "ThreeRows"
            }

            val settings = DataStoreSettingsRepository(store).settings.first()

            assertEquals(
                BarButtons(
                    before = listOf(BarAction.Back),
                    after = listOf(BarAction.Share, BarAction.Tabs, BarAction.Menu),
                ),
                settings.barButtons(BarForm.Pill),
            )
            assertEquals(
                BarButtons(after = listOf(BarAction.Reload, BarAction.Share, BarAction.Menu)),
                settings.barButtons(BarForm.OneRow),
            )
            assertEquals(ExpandedBarStyle.OneRow, settings.expandedBarStyle)
        }

    @Test
    fun gesturesStartAsTheyWereAndKeepWhatIsChosen() =
        runTest {
            val repository = DataStoreSettingsRepository(store())
            assertEquals(
                BarGestures(
                    sideSwipe = SideSwipe.Tabs,
                    swipeUp = SwipeUp.DragToTabs,
                    swipeUpHold = SwipeUp.Off,
                    unfoldedSwipeUp = null,
                    unfoldedSwipeUpHold = null,
                    swipeDown = SwipeDown.Off,
                    holdTabCount = TabCountHold.NewTab,
                    holdAddress = BarShortcut.Off,
                    doubleTapAddress = BarShortcut.Off,
                    holdMenu = MenuHold.Off,
                    holdMiniPill = MiniPillHold.Off,
                    pullDown = PullDown.Refresh,
                ),
                repository.settings.first().gestures,
            )

            val chosen =
                BarGestures(
                    sideSwipe = SideSwipe.History,
                    swipeUp = SwipeUp.Off,
                    swipeUpHold = SwipeUp.NewTab,
                    unfoldedSwipeUp = SwipeUp.TabSwitcher,
                    unfoldedSwipeUpHold = SwipeUp.ToggleRows,
                    swipeDown = SwipeDown.CollapseBar,
                    holdTabCount = TabCountHold.SwitchMode,
                    holdAddress = BarShortcut.CopyAddress,
                    doubleTapAddress = BarShortcut.DesktopSite,
                    holdMenu = MenuHold.NewTab,
                    holdMiniPill = MiniPillHold.EditAddress,
                    pullDown = PullDown.Off,
                )
            repository.changeGestures { chosen }
            assertEquals(BrowserSettings(gestures = chosen), repository.settings.first())
            repository.changeGestures { it.copy(swipeUp = SwipeUp.EditAddress) }
            assertEquals(chosen.copy(swipeUp = SwipeUp.EditAddress), repository.settings.first().gestures)
            repository.changeGestures { BarGestures() }
            assertEquals(BrowserSettings(), repository.settings.first())
        }

    @Test
    fun aGestureThisVersionDoesNotKnowIsAsByDefaultAndStaysStored() =
        runTest {
            val store = store()
            val swipeUp = stringPreferencesKey("gesture_swipe_up")
            store.edit {
                it[swipeUp] = "teleport"
                it[stringPreferencesKey("gesture_side_swipe")] = "history"
                it[stringPreferencesKey("gesture_hold_address")] = "Reload"
                // Known, but only to the mini-pill.
                it[stringPreferencesKey("gesture_hold_menu")] = "edit_address"
                it[stringPreferencesKey("gesture_unfolded_swipe_up")] = "teleport"
            }
            val repository = DataStoreSettingsRepository(store)
            assertEquals(BarGestures(sideSwipe = SideSwipe.History), repository.settings.first().gestures)

            repository.changeGestures { it.copy(sideSwipe = SideSwipe.Off) }
            assertEquals(BarGestures(sideSwipe = SideSwipe.Off), repository.settings.first().gestures)
            assertEquals("teleport", store.data.first()[swipeUp])
        }

    @Test
    fun unfoldedASwipeUpDoesTheSameUntilItIsGivenItsOwn() =
        runTest {
            val repository = DataStoreSettingsRepository(store())
            repository.changeGestures { it.copy(swipeUp = SwipeUp.NewTab, swipeUpHold = SwipeUp.EditAddress) }
            var gestures = repository.settings.first().gestures
            assertEquals(SwipeUp.NewTab, gestures.swipeUp(unfolded = true))
            assertEquals(SwipeUp.EditAddress, gestures.swipeUpHold(unfolded = true))

            repository.changeGestures {
                it.copy(unfoldedSwipeUp = SwipeUp.Off, unfoldedSwipeUpHold = SwipeUp.ToggleRows)
            }
            gestures = repository.settings.first().gestures
            assertEquals(SwipeUp.Off, gestures.swipeUp(unfolded = true))
            assertEquals(SwipeUp.ToggleRows, gestures.swipeUpHold(unfolded = true))
            assertEquals(SwipeUp.NewTab, gestures.swipeUp(unfolded = false))
            assertEquals(SwipeUp.EditAddress, gestures.swipeUpHold(unfolded = false))

            // Back to following the other, whatever that becomes.
            repository.changeGestures { it.copy(unfoldedSwipeUp = null) }
            repository.changeGestures { it.copy(swipeUp = SwipeUp.TabSwitcher) }
            gestures = repository.settings.first().gestures
            assertEquals(null, gestures.unfoldedSwipeUp)
            assertEquals(SwipeUp.TabSwitcher, gestures.swipeUp(unfolded = true))
        }

    @Test
    fun draggingToTheTabsLeavesNothingToHoldOnThatBarButKeepsTheChoice() =
        runTest {
            val repository = DataStoreSettingsRepository(store())
            repository.changeGestures { it.copy(swipeUp = SwipeUp.DragToTabs, swipeUpHold = SwipeUp.NewTab) }
            var gestures = repository.settings.first().gestures
            assertEquals(SwipeUp.DragToTabs, gestures.swipeUp(unfolded = true))
            for (unfolded in listOf(false, true)) assertEquals(SwipeUp.Off, gestures.swipeUpHold(unfolded))
            assertEquals(SwipeUp.NewTab, gestures.swipeUpHold)

            repository.changeGestures { it.copy(unfoldedSwipeUp = SwipeUp.EditAddress) }
            gestures = repository.settings.first().gestures
            assertEquals(SwipeUp.Off, gestures.swipeUpHold(unfolded = false))
            assertEquals(SwipeUp.NewTab, gestures.swipeUpHold(unfolded = true))

            repository.changeGestures {
                it.copy(swipeUp = SwipeUp.TabSwitcher, unfoldedSwipeUp = SwipeUp.DragToTabs)
            }
            gestures = repository.settings.first().gestures
            assertEquals(SwipeUp.NewTab, gestures.swipeUpHold(unfolded = false))
            assertEquals(SwipeUp.Off, gestures.swipeUpHold(unfolded = true))
        }

    /** The gestures of a version whose swipe up was the tab switcher by default, which it never stored. */
    private suspend fun TestScope.gesturesStoredAs(vararg stored: Pair<String, String>): BarGestures {
        val store = store(folder.newFolder().resolve("settings.preferences_pb"))
        store.edit { for ((key, id) in stored) it[stringPreferencesKey(key)] = id }
        return DataStoreSettingsRepository(store).settings.first().gestures
    }

    @Test
    fun aHoldChosenBeforeDraggingWasTheDefaultStillWorks() =
        runTest {
            val folded = gesturesStoredAs("gesture_swipe_up_hold" to "new_tab")
            assertEquals(BarGestures(swipeUp = SwipeUp.TabSwitcher, swipeUpHold = SwipeUp.NewTab), folded)
            for (unfolded in listOf(false, true)) assertEquals(SwipeUp.NewTab, folded.swipeUpHold(unfolded))

            val unfolded = gesturesStoredAs("gesture_unfolded_swipe_up_hold" to "toggle_rows")
            assertEquals(
                BarGestures(swipeUp = SwipeUp.TabSwitcher, unfoldedSwipeUpHold = SwipeUp.ToggleRows),
                unfolded,
            )
            assertEquals(SwipeUp.ToggleRows, unfolded.swipeUpHold(unfolded = true))
        }

    @Test
    fun withoutAHoldThatNeedsItTheSwipeUpDragsToTheTabs() =
        runTest {
            assertEquals(SwipeUp.DragToTabs, gesturesStoredAs().swipeUp)
            assertEquals(SwipeUp.DragToTabs, gesturesStoredAs("gesture_swipe_up_hold" to "off").swipeUp)
            assertEquals(SwipeUp.DragToTabs, gesturesStoredAs("gesture_unfolded_swipe_up_hold" to "off").swipeUp)
            // That bar has a swipe up of its own, which leaves it its hold.
            val own =
                gesturesStoredAs(
                    "gesture_unfolded_swipe_up" to "tab_switcher",
                    "gesture_unfolded_swipe_up_hold" to "new_tab",
                )
            assertEquals(SwipeUp.DragToTabs, own.swipeUp)
            assertEquals(SwipeUp.NewTab, own.swipeUpHold(unfolded = true))
            // Whatever was chosen beside a hold stays.
            for (choice in SwipeUp.entries) {
                val chosen = gesturesStoredAs("gesture_swipe_up" to choice.id, "gesture_swipe_up_hold" to "new_tab")
                assertEquals(choice, chosen.swipeUp)
            }
        }

    @Test
    fun choosingAHoldNeverChangesTheSwipeUp() =
        runTest {
            val repository = DataStoreSettingsRepository(store())

            suspend fun assertStays(
                swipeUp: SwipeUp,
                change: (BarGestures) -> BarGestures,
            ) {
                repository.changeGestures(change)
                assertEquals(
                    swipeUp,
                    repository.settings
                        .first()
                        .gestures.swipeUp,
                )
            }
            // A foldable's owner gives the unfolded bar a swipe and a hold, and then the folded one's swipe again.
            assertStays(SwipeUp.DragToTabs) { it.copy(unfoldedSwipeUp = SwipeUp.NewTab) }
            assertStays(SwipeUp.DragToTabs) { it.copy(unfoldedSwipeUpHold = SwipeUp.ToggleRows) }
            assertStays(SwipeUp.DragToTabs) { it.copy(unfoldedSwipeUp = null) }
            assertStays(SwipeUp.DragToTabs) { it.copy(swipeUpHold = SwipeUp.NewTab) }
        }

    @Test
    fun aSwipeUpKeptForAHoldStaysWithoutIt() =
        runTest {
            val changes =
                listOf<(BarGestures) -> BarGestures>(
                    { it.copy(unfoldedSwipeUpHold = SwipeUp.Off) },
                    { it.copy(unfoldedSwipeUpHold = null) },
                    { it.copy(unfoldedSwipeUp = SwipeUp.EditAddress) },
                )
            for (change in changes) {
                val store = store(folder.newFolder().resolve("settings.preferences_pb"))
                store.edit { it[stringPreferencesKey("gesture_unfolded_swipe_up_hold")] = "new_tab" }
                val repository = DataStoreSettingsRepository(store)
                repository.changeGestures(change)
                assertEquals(
                    SwipeUp.TabSwitcher,
                    repository.settings
                        .first()
                        .gestures.swipeUp,
                )
            }
        }

    @Test
    fun whoeverPulledPagesToTheTabsRefreshesThem() =
        runTest {
            assertEquals(BarGestures(), gesturesStoredAs("gesture_pull_down" to "tab_switcher"))

            val store = store()
            store.edit {
                // Off before that was a choice, which the choice has replaced.
                it[booleanPreferencesKey("pull_to_refresh")] = false
                it[stringPreferencesKey("gesture_pull_down")] = "tab_switcher"
            }
            val repository = DataStoreSettingsRepository(store)
            assertEquals(
                PullDown.Refresh,
                repository.settings
                    .first()
                    .gestures.pullDown,
            )
            repository.changeGestures { it.copy(pullDown = PullDown.Off) }
            assertEquals(
                PullDown.Off,
                repository.settings
                    .first()
                    .gestures.pullDown,
            )
        }

    @Test
    fun theIdsGesturesAreStoredByNeverChange() {
        assertEquals(listOf("tabs", "history", "off"), SideSwipe.entries.map { it.id })
        assertEquals(
            listOf("drag_to_tabs", "tab_switcher", "new_tab", "edit_address", "toggle_rows", "off"),
            SwipeUp.entries.map { it.id },
        )
        assertEquals(
            listOf("new_tab", "new_private_tab", "close_tab", "switch_mode", "off"),
            TabCountHold.entries.map { it.id },
        )
        assertEquals(
            listOf("off", "new_tab", "copy_address", "reload") +
                listOf("bookmarks", "history", "share", "desktop_site", "home"),
            BarShortcut.entries.map { it.id },
        )
        assertEquals(
            listOf("off", "edit_address", "new_tab", "copy_address", "reload") +
                listOf("bookmarks", "history", "share", "desktop_site", "home"),
            MiniPillHold.entries.map { it.id },
        )
        assertEquals(BarShortcut.entries.toList(), MiniPillHold.entries.mapNotNull { it.shortcut })
        assertEquals(
            listOf("off", "new_tab", "toggle_rows", "copy_address", "reload") +
                listOf("bookmarks", "history", "share", "desktop_site", "home"),
            MenuHold.entries.map { it.id },
        )
        assertEquals(BarShortcut.entries.toList(), MenuHold.entries.mapNotNull { it.shortcut })
        assertEquals(listOf("off", "refresh"), PullDown.entries.map { it.id })
        assertEquals(
            listOf(
                "off",
                "hard_reload",
                "copy_address",
                "bookmark_page",
                "bookmarks",
                "search_bookmarks",
                "history",
                "search_history",
                "new_tab",
                "new_private_tab",
                "switch_mode",
                "tab_switcher",
                "downloads_folder",
                "site_settings",
                "all_sites",
                "dark_pages",
                "customize_toolbar",
            ),
            ButtonHold.entries.map { it.id },
        )
    }

    @Test
    fun everyButtonStartsWithItsFirstHoldAndCanHaveItOff() {
        assertEquals(
            mapOf(
                BarAction.Back to ButtonHold.History,
                BarAction.Forward to ButtonHold.History,
                BarAction.Reload to ButtonHold.HardReload,
                BarAction.Share to ButtonHold.CopyAddress,
                BarAction.Bookmark to ButtonHold.Bookmarks,
                BarAction.Home to ButtonHold.NewTab,
                BarAction.NewTab to ButtonHold.NewPrivateTab,
                BarAction.NewPrivateTab to ButtonHold.SwitchMode,
                BarAction.Bookmarks to ButtonHold.BookmarkPage,
                BarAction.History to ButtonHold.SearchHistory,
                BarAction.Downloads to ButtonHold.DownloadsFolder,
                BarAction.DesktopSite to ButtonHold.SiteSettings,
                BarAction.DarkPage to ButtonHold.SiteSettings,
                BarAction.SiteSettings to ButtonHold.AllSites,
                BarAction.Settings to ButtonHold.CustomizeToolbar,
            ),
            BarAction.entries.filter { it.holds.isNotEmpty() }.associateWith(BarGestures()::buttonHold),
        )
        for (button in BarAction.entries.filter { it.holds.isNotEmpty() }) {
            assertEquals("$button", ButtonHold.Off, button.holds.last())
            assertEquals("$button", button.holds.distinct(), button.holds)
        }
        // The tab count and the menu have choices of their own, and these have none.
        assertEquals(ButtonHold.Off, BarGestures().buttonHold(BarAction.FindInPage))
        assertEquals(ButtonHold.Off, BarGestures().buttonHold(BarAction.PinPage))
        assertEquals(ButtonHold.Off, BarGestures().buttonHold(BarAction.ReopenTab))
    }

    @Test
    fun aButtonsHoldIsKeptApartFromTheOthers() =
        runTest {
            val store = store()
            val repository = DataStoreSettingsRepository(store)
            store.edit {
                it[stringPreferencesKey("gesture_hold_button_share")] = "teleport"
                // Known, but not to this button.
                it[stringPreferencesKey("gesture_hold_button_history")] = "hard_reload"
                it[stringPreferencesKey("gesture_hold_tab_count")] = "close_tab"
            }
            assertEquals(
                BarGestures(holdTabCount = TabCountHold.CloseTab),
                repository.settings.first().gestures,
            )

            repository.changeGestures { it.withButtonHold(BarAction.Reload, ButtonHold.Off) }
            repository.changeGestures { it.withButtonHold(BarAction.Bookmark, ButtonHold.SearchBookmarks) }
            val gestures = repository.settings.first().gestures
            assertEquals(ButtonHold.Off, gestures.buttonHold(BarAction.Reload))
            assertEquals(ButtonHold.SearchBookmarks, gestures.buttonHold(BarAction.Bookmark))
            assertEquals(ButtonHold.CopyAddress, gestures.buttonHold(BarAction.Share))
            assertEquals(TabCountHold.CloseTab, gestures.holdTabCount)
            assertEquals("teleport", store.data.first()[stringPreferencesKey("gesture_hold_button_share")])
        }

    @Test
    fun theSwitchPullingDownOnceHadStillCountsUntilAChoiceIsMade() =
        runTest {
            val store = store()
            val switch = booleanPreferencesKey("pull_to_refresh")
            val repository = DataStoreSettingsRepository(store)

            suspend fun pullDown() =
                repository.settings
                    .first()
                    .gestures.pullDown
            store.edit { it[switch] = false }
            assertEquals(PullDown.Off, pullDown())
            store.edit { it[switch] = true }
            assertEquals(PullDown.Refresh, pullDown())

            // Another gesture's choice leaves it off, and one of its own turns it on again.
            store.edit { it[switch] = false }
            repository.changeGestures { it.copy(holdMenu = MenuHold.Reload) }
            assertEquals(PullDown.Off, pullDown())
            for (choice in PullDown.entries) {
                repository.changeGestures { it.copy(pullDown = choice) }
                assertEquals(choice, pullDown())
            }
            assertEquals(false, store.data.first()[switch])
        }

    @Test
    fun changesArePersisted() =
        runTest {
            val repository = DataStoreSettingsRepository(store())

            repository.setCollapseStrategy(CollapseStrategy.Hide)
            repository.setUrlPillSide(UrlPillSide.Left)

            val settings = repository.settings.first()
            assertEquals(CollapseStrategy.Hide, settings.collapseStrategy)
            assertEquals(UrlPillSide.Left, settings.urlPillSide)
        }

    @Test
    fun v1PreferencesRoundTrip() =
        runTest {
            val file = folder.newFolder().resolve("settings.preferences_pb")
            val repository = DataStoreSettingsRepository(store(file))

            repository.setSearchEngine(SearchEngines.Kagi)
            repository.setThemeMode(ThemeMode.Dark)
            repository.setTrackingProtectionLevel(TrackingProtectionLevel.Strict)
            repository.setPreferLiveBlur(false)
            repository.setCollapseStrategy(CollapseStrategy.Side)
            repository.setExpandOnlyOnTap(true)
            repository.setDarkPages(true)
            repository.setPureBlack(true)
            repository.setSiteTint(true)

            val expected =
                BrowserSettings(
                    collapseStrategy = CollapseStrategy.Side,
                    searchEngineId = "kagi",
                    themeMode = ThemeMode.Dark,
                    trackingProtectionLevel = TrackingProtectionLevel.Strict,
                    preferLiveBlur = false,
                    expandOnlyOnTap = true,
                    darkPages = true,
                    pureBlack = true,
                    siteTint = true,
                )
            assertEquals(expected, repository.settings.first())
            assertEquals(SearchEngines.Kagi, repository.settings.first().searchEngine)
        }

    @Test
    fun pagesAreTranslatedOnTheDeviceUntilTheUserChoosesGoogle() =
        runTest {
            val store = store()
            val repository = DataStoreSettingsRepository(store)
            assertEquals(TranslationService.Device, repository.settings.first().translationService)
            repository.setTranslationService(TranslationService.Google)
            val stored = DataStoreSettingsRepository(store).settings.first()
            assertEquals(BrowserSettings(translationService = TranslationService.Google), stored)
        }

    @Test
    fun theDevConsoleIsOnOnlyInDeveloperModeWhichKeepsItsSwitch() =
        runTest {
            val store = store()
            val repository = DataStoreSettingsRepository(store)
            repository.setDevConsoleEnabled(true)
            assertFalse(repository.settings.first().isDevConsoleOn)
            repository.setDeveloperMode(true)
            assertTrue(repository.settings.first().isDevConsoleOn)
            repository.setDeveloperMode(false)
            assertEquals(BrowserSettings(devConsoleEnabled = true), DataStoreSettingsRepository(store).settings.first())
            assertFalse(repository.settings.first().isDevConsoleOn)
        }

    @Test
    fun linkPreviewsAreStoredAndAnUnknownChoiceIsOff() =
        runTest {
            val store = store()
            val repository = DataStoreSettingsRepository(store)
            for (mode in LinkPreviewMode.entries.reversed()) {
                repository.setLinkPreviews(mode)
                assertEquals(BrowserSettings(linkPreviews = mode), repository.settings.first())
            }
            store.edit { it[stringPreferencesKey("link_previews")] = "from_a_later_version" }
            assertEquals(LinkPreviewMode.Off, repository.settings.first().linkPreviews)
        }

    @Test
    fun videoControlsAreStoredAndBehindAButtonUnlessTheUserSaysOtherwise() =
        runTest {
            val store = store()
            val repository = DataStoreSettingsRepository(store)
            assertEquals(VideoControlsMode.Button, repository.settings.first().videoControls)
            for (mode in VideoControlsMode.entries) {
                repository.setVideoControls(mode)
                assertEquals(BrowserSettings(videoControls = mode), repository.settings.first())
            }
            store.edit { it[stringPreferencesKey("video_controls")] = "from_a_later_version" }
            assertEquals(VideoControlsMode.Button, repository.settings.first().videoControls)
        }

    @Test
    fun whereAnExpandedPreviewGoesIsStoredAndANewTabUnlessTheUserSaysOtherwise() =
        runTest {
            val store = store()
            val repository = DataStoreSettingsRepository(store)
            assertEquals(PreviewExpansion.NewTab, repository.settings.first().previewExpansion)
            for (expansion in PreviewExpansion.entries.reversed()) {
                repository.setPreviewExpansion(expansion)
                assertEquals(BrowserSettings(previewExpansion = expansion), repository.settings.first())
            }
            store.edit { it[stringPreferencesKey("preview_expansion")] = "from_a_later_version" }
            assertEquals(PreviewExpansion.NewTab, repository.settings.first().previewExpansion)
        }

    @Test
    fun whatAFloatedPageFloatsOverIsStoredAndChosenUnlessTheUserSaysOtherwise() =
        runTest {
            val store = store()
            val repository = DataStoreSettingsRepository(store)
            assertEquals(FloatedPageChoice.ChooseTab, repository.settings.first().floatedPage)
            for (choice in FloatedPageChoice.entries.reversed()) {
                repository.setFloatedPage(choice)
                assertEquals(BrowserSettings(floatedPage = choice), repository.settings.first())
            }
            store.edit { it[stringPreferencesKey("floated_page")] = "from_a_later_version" }
            assertEquals(FloatedPageChoice.ChooseTab, repository.settings.first().floatedPage)
        }

    @Test
    fun pureBlackAndSiteTintAreStoredApart() =
        runTest {
            val repository = DataStoreSettingsRepository(store())

            repository.setPureBlack(true)
            assertEquals(BrowserSettings(pureBlack = true), repository.settings.first())

            repository.setSiteTint(true)
            repository.setPureBlack(false)
            assertEquals(BrowserSettings(siteTint = true), repository.settings.first())
        }

    @Test
    fun expandOnlyOnTapIsKeptApartFromTheStrategy() =
        runTest {
            val file = folder.newFolder().resolve("settings.preferences_pb")
            val repository = DataStoreSettingsRepository(store(file))
            repository.setCollapseStrategy(CollapseStrategy.Side)

            repository.setExpandOnlyOnTap(true)
            assertEquals(CollapseStrategy.Side, repository.settings.first().collapseStrategy)
            assertTrue(repository.settings.first().expandOnlyOnTap)

            repository.setExpandOnlyOnTap(false)
            assertFalse(repository.settings.first().expandOnlyOnTap)
            assertEquals(CollapseStrategy.Side, repository.settings.first().collapseStrategy)
        }

    @Test
    fun pinnedTabsKeepTheirTitlesIfTheUserSaysSo() =
        runTest {
            val repository = DataStoreSettingsRepository(store())
            repository.setPinnedTabsAsIcons(false)
            assertFalse(repository.settings.first().pinnedTabsAsIcons)
        }

    @Test
    fun theFloatingWindowsSideIsUnknownUntilItHasStoodAtOne() =
        runTest {
            val store = store()
            val repository = DataStoreSettingsRepository(store)
            assertEquals(null, repository.settings.first().floatingSide)

            for (side in FloatingSide.entries) {
                repository.setFloatingSide(side)
                assertEquals(BrowserSettings(floatingSide = side), DataStoreSettingsRepository(store).settings.first())
            }

            store.edit { it[stringPreferencesKey("floating_side")] = "Middle" }
            assertEquals(null, repository.settings.first().floatingSide)
        }

    @Test
    fun whatIsNeverOfferedForTranslationIsKeptAndUndone() =
        runTest {
            val store = store()
            val repository = DataStoreSettingsRepository(store)
            assertEquals(TranslationOfferSettings(enabled = true), repository.settings.first().translationOffers)

            repository.changeTranslationOffers { it.copy(neverLanguages = it.neverLanguages + "de") }
            repository.changeTranslationOffers { it.copy(neverSites = it.neverSites + "https://example.com") }
            repository.changeTranslationOffers { it.copy(enabled = false) }
            assertEquals(
                TranslationOfferSettings(false, setOf("de"), setOf("https://example.com")),
                DataStoreSettingsRepository(store).settings.first().translationOffers,
            )

            repository.changeTranslationOffers { it.copy(enabled = true, neverLanguages = it.neverLanguages - "de") }
            assertEquals(
                TranslationOfferSettings(neverSites = setOf("https://example.com")),
                repository.settings.first().translationOffers,
            )
        }

    @Test
    fun anUnknownSearchEngineFallsBackToTheDefault() =
        runTest {
            val store = store()
            store.edit { it[stringPreferencesKey("search_engine_id")] = "altavista" }

            assertEquals(SearchEngines.Default.id, DataStoreSettingsRepository(store).settings.first().searchEngineId)
        }

    @Test
    fun onlyCatalogEnginesCanBeChosen() =
        runTest {
            val repository = DataStoreSettingsRepository(store())
            val custom = SearchEngine("custom", "Custom", "https://search.example/?q=%s")

            val error = runCatching { repository.setSearchEngine(custom) }.exceptionOrNull()

            assertTrue(error is IllegalArgumentException)
            assertEquals(SearchEngines.Default, repository.settings.first().searchEngine)
        }

    @Test
    fun unknownStoredValuesFallBackToDefaults() =
        runTest {
            val store = store()
            store.edit { it[stringPreferencesKey("collapse_strategy")] = "Sideways" }

            assertEquals(CollapseStrategy.Center, DataStoreSettingsRepository(store).settings.first().collapseStrategy)
        }

    @Test
    fun aCorruptFileReadsAsDefaults() =
        runTest {
            val file = folder.newFolder().resolve("settings.preferences_pb")
            file.writeBytes(byteArrayOf(0x7f, 0x13, 0x00, 0x42, 0x55))

            val settings = DataStoreSettingsRepository(store(file)).settings.first()

            assertEquals(BrowserSettings(), settings)
        }
}
