package org.iloni.fetch

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.data.settings.TrackingProtectionLevel
import org.iloni.fetch.core.data.settings.VideoControlsMode
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.LinkPreviews
import org.iloni.fetch.core.engine.TrackingProtection
import org.iloni.fetch.ui.isDark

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

/** The engine's links to hand over for the stored setting. */
internal fun LinkPreviewMode.toEngine(): LinkPreviews =
    when (this) {
        LinkPreviewMode.Off -> LinkPreviews.Off
        LinkPreviewMode.OtherSites -> LinkPreviews.OtherSites
        LinkPreviewMode.AllLinks -> LinkPreviews.All
    }

/** Applies the Preview links setting to [engine] now and whenever it changes, in open pages too. */
internal fun CoroutineScope.bindLinkPreviews(
    settings: Flow<BrowserSettings>,
    engine: BrowserEngine,
): Job =
    launch {
        settings.map { it.linkPreviews.toEngine() }.distinctUntilChanged().collect(engine::setLinkPreviews)
    }

/** Has pages in [engine] tell of their fullscreen video while Fetch has controls for it. */
internal fun CoroutineScope.bindVideoControls(
    settings: Flow<BrowserSettings>,
    engine: BrowserEngine,
): Job =
    launch {
        settings
            .map { it.videoControls != VideoControlsMode.Off }
            .distinctUntilChanged()
            .collect(engine::setVideoControls)
    }

/** Has the dev console ready in [engine] while developer mode and its own switch are both on, and gone otherwise. */
internal fun CoroutineScope.bindDevConsole(
    settings: Flow<BrowserSettings>,
    engine: BrowserEngine,
): Job =
    launch {
        settings.map { it.isDevConsoleOn }.distinctUntilChanged().collect(engine.devConsole::setEnabled)
    }

/**
 * Whether Fetch draws dark: the Theme setting ([themeMode]) with the device's mode ([systemDark]).
 * Not while the setting is still unread, so no page is darkened in an app that turns out light.
 */
internal fun appDark(
    themeMode: Flow<ThemeMode?>,
    systemDark: Flow<Boolean>,
): Flow<Boolean> = combine(themeMode, systemDark) { mode, dark -> mode?.isDark(dark) ?: false }.distinctUntilChanged()

/**
 * Applies the Dark web pages setting to [engine] now and whenever it changes, live. It only runs
 * while the app is dark ([isAppDark]): in light, every site's own choice is paused with it.
 */
internal fun CoroutineScope.bindDarkPages(
    settings: Flow<BrowserSettings>,
    isAppDark: StateFlow<Boolean>,
    engine: BrowserEngine,
): Job =
    launch {
        // First, so nothing is darkened before the engine knows whether it may be.
        launch(start = CoroutineStart.UNDISPATCHED) { isAppDark.collect { engine.setDarkPagesPaused(!it) } }
        settings
            .map { it.darkPages }
            .distinctUntilChanged()
            .collect(engine::setDarkPages)
    }
