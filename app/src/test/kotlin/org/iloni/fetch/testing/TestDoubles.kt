package org.iloni.fetch.testing

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.iloni.fetch.AppContainer
import org.iloni.fetch.FetchApplication
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.SearchEngine
import org.iloni.fetch.core.data.settings.SettingsRepository
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.data.settings.TrackingProtectionLevel
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine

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
