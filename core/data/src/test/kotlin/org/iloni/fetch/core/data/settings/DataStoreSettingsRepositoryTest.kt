package org.iloni.fetch.core.data.settings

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
            // The bar as it was before it could be changed.
            assertEquals(ExpandedBarStyle.OneRow, settings.expandedBarStyle)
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
