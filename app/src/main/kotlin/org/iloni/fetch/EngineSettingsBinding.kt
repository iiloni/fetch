package org.iloni.fetch

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.TrackingProtectionLevel
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.TrackingProtection

/** The engine's level for the stored setting; `:core:data` and `:core:engine` stay independent. */
internal fun TrackingProtectionLevel.toEngine(): TrackingProtection =
    when (this) {
        TrackingProtectionLevel.Standard -> TrackingProtection.Standard
        TrackingProtectionLevel.Strict -> TrackingProtection.Strict
    }

/** Applies the Tracking Protection setting to [engine] now and whenever it changes, live. */
internal fun CoroutineScope.bindTrackingProtection(
    settings: Flow<BrowserSettings>,
    engine: BrowserEngine,
): Job =
    launch {
        settings
            .map { it.trackingProtectionLevel.toEngine() }
            .distinctUntilChanged()
            .collect(engine::setTrackingProtection)
    }

/** Applies the Dark web pages setting to [engine] now and whenever it changes, live. */
internal fun CoroutineScope.bindDarkPages(
    settings: Flow<BrowserSettings>,
    engine: BrowserEngine,
): Job =
    launch {
        settings
            .map { it.darkPages }
            .distinctUntilChanged()
            .collect(engine::setDarkPages)
    }
