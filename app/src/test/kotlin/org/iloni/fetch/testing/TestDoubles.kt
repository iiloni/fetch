package org.iloni.fetch.testing

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.iloni.fetch.AppContainer
import org.iloni.fetch.FetchApplication
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.TabThumbnailStore
import org.iloni.fetch.core.data.history.HistoryRepository
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.SearchEngine
import org.iloni.fetch.core.data.settings.SettingsRepository
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.data.settings.TrackingProtectionLevel
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.data.tabs.SavedTab
import org.iloni.fetch.core.data.tabs.SavedTabRepository
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.ui.library.FakeHistoryRepository
import java.io.File
import java.nio.file.Files

/** Settings in memory, readable at once by the test. */
class FakeSettingsRepository(
    initial: BrowserSettings = BrowserSettings(),
) : SettingsRepository {
    val current = MutableStateFlow(initial)
    override val settings: Flow<BrowserSettings> = current

    override suspend fun setCollapseStrategy(strategy: CollapseStrategy) {
        current.update { it.copy(collapseStrategy = strategy) }
    }

    override suspend fun setUrlPillSide(side: UrlPillSide) {
        current.update { it.copy(urlPillSide = side) }
    }

    override suspend fun setSearchEngine(engine: SearchEngine) {
        current.update { it.copy(searchEngineId = engine.id) }
    }

    override suspend fun setThemeMode(mode: ThemeMode) {
        current.update { it.copy(themeMode = mode) }
    }

    override suspend fun setTrackingProtectionLevel(level: TrackingProtectionLevel) {
        current.update { it.copy(trackingProtectionLevel = level) }
    }

    override suspend fun setPreferLiveBlur(enabled: Boolean) {
        current.update { it.copy(preferLiveBlur = enabled) }
    }
}

/** The app on [FakeBrowserEngine], for tests that launch `MainActivity`. */
class TestFetchApplication : FetchApplication() {
    val engine = FakeBrowserEngine()

    override fun createContainer(): AppContainer = AppContainer(this) { engine }
}

/**
 * Saved tabs in memory. [writes] keeps each write's tabs, so a test can check that no private
 * tab was ever among them.
 */
class FakeSavedTabRepository(
    initial: List<SavedTab> = emptyList(),
) : SavedTabRepository {
    val state = MutableStateFlow(initial)
    val writes = mutableListOf<List<SavedTab>>()
    var restores = 0
        private set

    /** Thrown by [restore] instead of reading, like a database that cannot be opened. */
    var restoreFailure: Exception? = null

    override fun tabs(): Flow<List<SavedTab>> = state

    override suspend fun restore(): List<SavedTab> {
        restores++
        restoreFailure?.let { throw it }
        return state.value
    }

    override suspend fun replaceAll(tabs: List<SavedTab>) {
        require(tabs.count { it.isActive } <= 1)
        writes += tabs
        state.value = tabs.mapIndexed { index, tab -> tab.copy(position = index) }
    }

    override suspend fun save(tab: SavedTab) {
        writes += listOf(tab)
        val others =
            state.value.filterNot { it.id == tab.id }.map {
                if (tab.isActive) {
                    it.copy(
                        isActive = false,
                    )
                } else {
                    it
                }
            }
        state.value = (others + tab).sortedBy { it.position }
    }

    override suspend fun remove(id: String) {
        state.value = state.value.filterNot { it.id == id }
    }

    override suspend fun clear() {
        state.value = emptyList()
    }
}

/** A [BrowserController] on fakes, with its thumbnails in a fresh temporary directory. */
fun testBrowserController(
    engine: BrowserEngine,
    scope: CoroutineScope,
    savedTabs: SavedTabRepository = FakeSavedTabRepository(),
    history: HistoryRepository = FakeHistoryRepository(),
    thumbnails: TabThumbnailStore = TabThumbnailStore(temporaryDirectory()),
    onError: (String, Throwable) -> Unit = { message, error -> throw AssertionError(message, error) },
): BrowserController =
    BrowserController(
        engine = engine,
        savedTabs = savedTabs,
        history = history,
        thumbnails = thumbnails,
        scope = scope,
        onError = onError,
    )

fun temporaryDirectory(): File = Files.createTempDirectory("fetch-test").toFile().apply { deleteOnExit() }
