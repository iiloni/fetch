package org.iloni.fetch.core.data.settings

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.DataModule
import org.junit.Assert.assertEquals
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
