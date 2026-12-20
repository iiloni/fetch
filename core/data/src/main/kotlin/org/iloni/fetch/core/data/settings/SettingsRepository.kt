package org.iloni.fetch.core.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/** How the floating bar gets out of the way while a page scrolls (spec: Scroll collapse). */
enum class CollapseStrategy {
    /** Shrinks to a mini-pill centered at the bottom. */
    Center,

    /** Shrinks to a mini-pill at the bottom corner on the thumb's side. */
    Side,

    /** Slides off screen until the page scrolls back. */
    Hide,
}

/** Where the URL pill sits in the expanded tier's single row (spec: Responsive tiers). */
enum class UrlPillSide { Right, Left }

/**
 * Which edge the bar is anchored to. v1 ships [Bottom] only and Settings does not offer
 * it; the value exists so layouts take it as a parameter from the start.
 */
enum class BarPosition { Bottom, Top }

data class BrowserSettings(
    val collapseStrategy: CollapseStrategy = CollapseStrategy.Center,
    val urlPillSide: UrlPillSide = UrlPillSide.Right,
) {
    val barPosition: BarPosition get() = BarPosition.Bottom
}

interface SettingsRepository {
    val settings: Flow<BrowserSettings>

    suspend fun setCollapseStrategy(strategy: CollapseStrategy)

    suspend fun setUrlPillSide(side: UrlPillSide)
}

/**
 * Settings stored with Preferences DataStore. Unknown stored values, and a file that cannot
 * be read, fall back to defaults rather than failing the screens that read them.
 */
internal class DataStoreSettingsRepository(
    private val store: DataStore<Preferences>,
) : SettingsRepository {
    override val settings: Flow<BrowserSettings> =
        store.data
            .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
            .map { prefs ->
                val defaults = BrowserSettings()
                BrowserSettings(
                    collapseStrategy = prefs[COLLAPSE].toEnum(defaults.collapseStrategy),
                    urlPillSide = prefs[PILL_SIDE].toEnum(defaults.urlPillSide),
                )
            }

    override suspend fun setCollapseStrategy(strategy: CollapseStrategy) {
        store.edit { it[COLLAPSE] = strategy.name }
    }

    override suspend fun setUrlPillSide(side: UrlPillSide) {
        store.edit { it[PILL_SIDE] = side.name }
    }

    private companion object {
        val COLLAPSE = stringPreferencesKey("collapse_strategy")
        val PILL_SIDE = stringPreferencesKey("url_pill_side")

        inline fun <reified T : Enum<T>> String?.toEnum(default: T): T =
            enumValues<T>().firstOrNull { it.name == this } ?: default
    }
}
