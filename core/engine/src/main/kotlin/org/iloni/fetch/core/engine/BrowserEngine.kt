package org.iloni.fetch.core.engine

import android.content.Intent
import android.content.IntentSender
import org.iloni.fetch.core.engine.extensions.ExtensionManager

/**
 * The browser engine as the rest of the app sees it. GeckoView is the only implementation
 * (ADR 0001); keeping its types inside `:core:engine` lets the UI and data layers be built
 * and tested without it (`FakeBrowserEngine` in this module's test fixtures).
 */
interface BrowserEngine {
    /** Static facts about the engine. Reading them never starts the engine. */
    val info: EngineInfo

    /**
     * Opens a session. A private session keeps its cookies, storage and history apart
     * from regular ones and leaves nothing behind once it closes. [desktopMode] asks sites
     * for their desktop layout from the first navigation (spec: Responsive tiers). Its page has the size that
     * pages are [expected][expectPagesAt] to have, and with [isUnderBar] room for the bar.
     */
    fun createSession(
        isPrivate: Boolean = false,
        desktopMode: Boolean = false,
        isUnderBar: Boolean = true,
    ): EngineSession

    /**
     * Where new sessions' pages will be. A page can load before anything shows it, and has this size until then: with
     * another one it would be laid out twice, and hear of a `resize`. Never starts the engine.
     */
    fun expectPagesAt(place: PagePlace)

    /** The engine's add-ons: uBlock Origin, installed once the engine starts (ADR 0004). */
    val extensions: ExtensionManager

    /**
     * Applies [level] to every session at once, including ones already open. Before the
     * engine starts, the level is remembered and the engine starts with it.
     */
    fun setTrackingProtection(level: TrackingProtection)

    /**
     * The device's theme, which pages are told (`prefers-color-scheme`) unless [setDarkPages] has them told dark. The
     * engine hears of a change by itself only while it shows a page. Remembered until the engine starts; never starts it.
     */
    fun setDeviceTheme(isDark: Boolean)

    /**
     * Darkens light pages ([enabled]), live and in every session: pages with a dark theme of
     * their own are asked for it and left as they are, others get dark colors made from theirs.
     * Sites can differ ([setDarkPageSites]). Remembered until the engine starts; never starts it.
     */
    fun setDarkPages(enabled: Boolean)

    /**
     * The sites that differ from [setDarkPages], by origin (`https://example.com`), true to
     * darken: [sites] in regular sessions and [privateSites] in private ones. The engine keeps
     * both in memory alone.
     */
    fun setDarkPageSites(
        sites: Map<String, Boolean>,
        privateSites: Map<String, Boolean>,
    )

    /**
     * While [paused], no page is darkened and no site is told the user prefers dark, whatever
     * [setDarkPages] and [setDarkPageSites] say. Both are kept, and apply again at once after.
     */
    fun setDarkPagesPaused(paused: Boolean)

    /**
     * Has sessions that [offer previews][EngineSession.setOffersLinkPreviews] hand over the links the user
     * taps instead of following them. Only an ordinary tap on an ordinary web link counts: forms, scripts,
     * redirects, downloads, links to other apps and links within a document are never held back.
     * Remembered until the engine starts; never starts it.
     */
    fun setLinkPreviews(previews: LinkPreviews)

    /**
     * Has sessions tell of a fullscreen video ([EngineSession.video]) and take [EngineSession.controlVideo]. Off at
     * first. Remembered until the engine starts; never starts it.
     */
    fun setVideoControls(enabled: Boolean)

    /** What a session's page logs and asks the network for, for the dev console. Off until it is enabled. */
    val devConsole: DevConsoleBridge

    /** What sites may do, as the engine remembers it, for Fetch's site settings. */
    val sitePermissions: SitePermissions

    /** What each site keeps in regular browsing, to show and clear one by one. */
    val siteData: SiteDataStore

    /** Translates pages on this device, and what it has downloaded for that. */
    val translator: PageTranslator

    /** Who answers for each site's camera and microphone; without one, the user is always asked. */
    fun setCapturePolicy(policy: CapturePolicy?)

    /**
     * Where the engine starts system screens it needs an answer from, such as Google Play
     * services' passkey and security key sheets for WebAuthn. The visible activity sets
     * itself here and clears it (null) when it goes away; without one those requests fail
     * at once, so a page is never left waiting.
     */
    fun setActivityLauncher(launcher: EngineActivityLauncher?)

    /**
     * Clears [launcher] if it is still the one set: an activity going away must not clear
     * the launcher of an instance that started before it finished.
     */
    fun releaseActivityLauncher(launcher: EngineActivityLauncher)

    /**
     * Removes what the engine keeps for every site: cookies, site storage, caches, sign-in
     * sessions and site permissions (spec: History, Clear browsing data). Open tabs stay open.
     * Starts the engine if it was not running. Main thread only.
     */
    suspend fun clearBrowsingData()
}

/** Starts an activity for the engine and reports its result. */
fun interface EngineActivityLauncher {
    /**
     * Starts [sender]'s activity and calls [onResult] exactly once, on the main thread, with
     * the result data, or null when it returned none or could not start.
     */
    fun launch(
        sender: IntentSender,
        onResult: (Intent?) -> Unit,
    )
}

data class EngineInfo(
    val name: String,
    val version: String,
)

/** Tracking Protection levels the engine applies to every session (spec: Privacy). */
enum class TrackingProtection {
    /** Blocks known trackers without breaking sites; the default. */
    Standard,

    /** Also blocks tracking content and fingerprinters; may break some sites. */
    Strict,
}

data class EngineSettings(
    val trackingProtection: TrackingProtection = TrackingProtection.Standard,
)

/**
 * How the engine puts pixels on screen. The choice decides whether the app's glass can
 * blur the page (ADR 0002), so the screen reads [supportsBackdropBlur] rather than knowing
 * the engine's view types.
 */
enum class RenderBackend(
    /** Whether the page's frames are part of the view hierarchy, so Compose can sample them. */
    val supportsBackdropBlur: Boolean,
) {
    /** Frames go through a `TextureView`: glass blurs the page live. The default. */
    TextureView(supportsBackdropBlur = true),

    /**
     * Frames go to their own `SurfaceView` surface: the cheapest path to the display's full
     * refresh rate, but nothing can sample it, so glass falls back to its tint.
     */
    SurfaceView(supportsBackdropBlur = false),
    ;

    companion object {
        val Default = TextureView
    }
}
