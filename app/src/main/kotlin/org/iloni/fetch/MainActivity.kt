package org.iloni.fetch

import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StyleRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.data.settings.VideoControlsMode
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.core.engine.VideoCommand
import org.iloni.fetch.downloads.DownloadNotifications
import org.iloni.fetch.homescreen.HomeScreenShortcuts
import org.iloni.fetch.media.applyPictureInPicture
import org.iloni.fetch.media.enterPictureInPicture
import org.iloni.fetch.media.hasPictureInPicture
import org.iloni.fetch.media.pictureInPictureSpec
import org.iloni.fetch.tier.LayoutTierPolicy
import org.iloni.fetch.tier.rememberFoldsBetweenTiers
import org.iloni.fetch.tier.rememberWindowGeometry
import org.iloni.fetch.ui.FetchAppTheme
import org.iloni.fetch.ui.RecentsCover
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.browser.pagePlaceAtStart
import org.iloni.fetch.ui.downloads.DownloadNotices
import org.iloni.fetch.ui.downloads.DownloadPromptHost
import org.iloni.fetch.ui.prompts.ActivityResultEngineLauncher
import org.iloni.fetch.ui.prompts.EnginePromptHost
import org.iloni.fetch.ui.prompts.rememberAskingSession
import org.iloni.fetch.ui.settings.SettingsHost
import org.iloni.fetch.ui.settings.SettingsPage
import org.iloni.fetch.ui.sites.SiteDataListHost
import org.iloni.fetch.ui.sites.SitesPageHost
import org.iloni.fetch.ui.splash.AndroidSplashLayer
import org.iloni.fetch.ui.splash.SplashExit
import org.iloni.fetch.ui.splash.SplashHandoff
import org.iloni.fetch.ui.translate.TranslationOfferPage
import org.iloni.fetch.ui.translate.TranslationPageHost
import org.iloni.fetch.ui.translate.TranslationServiceHost
import org.iloni.fetch.ui.updates.UpdatePromptHost
import org.iloni.fetch.ui.updates.UpdatesHost
import org.iloni.fetch.ui.video.VideoControlsHost

/**
 * The one activity. It handles size, density, orientation, color mode and keyboard changes
 * itself (`android:configChanges`, ADR 0003), so folding, rotating, resizing in multi-window
 * or attaching a keyboard never recreates it: the page keeps its surface and scroll position,
 * and the screen keeps what it shows. The tabs live in `AppContainer`, so a recreation that
 * does happen still keeps them. It is a single instance (`singleTask`): a link that another
 * app opens or shares arrives in [onNewIntent] and opens as a new tab, and so does a page's icon on the home screen, for the tab
 * that has the page already ([HomeScreenShortcuts]).
 *
 * It is also where the engine starts system screens it needs a result from (WebAuthn's
 * passkey and security key sheets), and it shows Settings over the browser ([SettingsHost],
 * opened from the menu), then the active tab's prompts and permission requests
 * ([EnginePromptHost]) and the download confirmation ([DownloadPromptHost]) over both, so a
 * page that asks while Settings is open is still answered. Everything is drawn in the Theme
 * setting ([FetchAppTheme]), from a cold start's splash on: the system draws that before Fetch
 * runs, so the activity hands it the setting's theme and the chosen app icon for next time,
 * holds it until the setting and the saved tabs are read, and plays its exit ([SplashHandoff]).
 *
 * The self-updater checks at launch (at most daily, stable and preview only), lives on Settings'
 * Updates page and, the first time it finds a release, offers it in a dialog over the browser
 * ([UpdatePromptHost]) whose View update opens that page.
 *
 * Fullscreen playback goes to picture-in-picture when the user leaves (spec: Media): the
 * activity keeps its parameters in step with the tab on screen, shows only the page while
 * the window is small, and pauses the media when the user closes that window.
 *
 * Android's app switcher shows nothing of private browsing ([RecentsCover]).
 */
class MainActivity : ComponentActivity() {
    // Registered before the activity starts, as activity results require.
    private val engineActivities = ActivityResultEngineLauncher(this)

    private var inPictureInPicture by mutableStateOf(false)

    // Whether a composition has drawn in the Theme setting rather than the device's mode yet.
    private var themeComposed = false

    private val splash = SplashHandoff()

    private val recentsCover = RecentsCover(this)

    // The activity's, not the composition's: a link from another app closes Settings so its tab
    // shows, and a recreation keeps it open (saved below).
    private var settingsOpen by mutableStateOf(false)

    // The page Settings opens on: the first, or Updates from the update prompt.
    private var settingsOpenPage by mutableStateOf(SettingsPage.First)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsOpen = savedInstanceState?.getBoolean(STATE_SETTINGS_OPEN) ?: false
        enableEdgeToEdge()
        val container = appContainer
        // Starts reading the Theme setting now, so it is usually known by the first frame.
        container.theme
        container.onConfigurationChanged(resources.configuration)
        holdSplashUntilReady()
        splashScreen.setOnExitAnimationListener { view -> splash.begin(AndroidSplashLayer(view, window)) }
        followSettingsInSplash()
        container.engine.setActivityLauncher(engineActivities)
        // Before the link's page opens, which the engine can have ready sooner than the screen.
        container.engine.expectPagesAt(pagePlaceAtStart())
        // A recreated activity is handed the intent that first started it; its link is a tab already.
        if (savedInstanceState == null) {
            openLink(intent)
            openDownloads(intent)
        }
        container.media.start()
        container.downloadNotifications.start()
        followPictureInPicture()
        // At most daily, on stable and preview only; what it finds is offered by the prompt below.
        container.updater.checkOnLaunch()
        setContent {
            val theme by container.theme.collectAsStateWithLifecycle()
            // After the composition applies the setting and before that frame draws: the splash
            // may go once the frame it uncovers is in the setting's theme.
            SideEffect { if (theme != null) themeComposed = true }
            // Until the setting is read (usually before the first frame), the device's mode.
            FetchAppTheme(mode = theme?.mode ?: ThemeMode.System, pureBlack = theme?.pureBlack == true) {
                Box(Modifier.fillMaxSize()) {
                    val window = rememberWindowGeometry()
                    val downloadNotices = remember { DownloadNotices() }
                    BrowserScreen(
                        controller = container.browser,
                        settings = container.settings,
                        window = window,
                        pictureInPicture = inPictureInPicture,
                        appIcons = container.appIcons,
                        shortcuts = container.shortcuts,
                        library = container.library,
                        downloads = container.downloadManager,
                        downloadNotices = downloadNotices,
                        media = container.mediaTracker,
                        images = container.images,
                        onOpenSettings = { page ->
                            settingsOpenPage = page
                            settingsOpen = true
                        },
                        covered = settingsOpen && !inPictureInPicture,
                        splash = splash,
                        recentsCover = recentsCover,
                    )
                    val tabs by container.browser.tabs.collectAsStateWithLifecycle()
                    SettingsHost(
                        // Only the page shows in picture-in-picture; Settings is still open after.
                        open = settingsOpen && !inPictureInPicture,
                        onClose = { settingsOpen = false },
                        settings = container.settings,
                        extensions = container.extensions,
                        cleaner = container.library.cleaner,
                        about = container.about,
                        appIcons = container.appIcons,
                        // The browser's tier, so Settings' dock takes the place of the bar it shows.
                        tier = LayoutTierPolicy.tier(window),
                        foldsBetweenTiers = rememberFoldsBetweenTiers(window),
                        onOpenLink = ::openFromSettings,
                        updatesContent = {
                            UpdatesHost(container.updater, installed = container.about, onOpenLink = ::openFromSettings)
                        },
                        translationContent = {
                            TranslationServiceHost(container.settings)
                            TranslationPageHost(container.browser.translator)
                            TranslationOfferPage(container.settings)
                        },
                        sitesContent = { SitesPageHost(container.browser.siteSettings) },
                        siteDataContent = { state -> SiteDataListHost(container.browser.siteData, state) },
                        openPage = settingsOpenPage,
                        isPrivate = tabs.isPrivate,
                    )
                    val session by container.browser.session.collectAsStateWithLifecycle()
                    val settings by container.settings.settings.collectAsStateWithLifecycle(initialValue = null)
                    VideoControlsHost(
                        session = session,
                        mode = settings?.videoControls ?: VideoControlsMode.Off,
                        isAside = inPictureInPicture || settingsOpen,
                        onPictureInPicture = ::enterPictureInPicture.takeIf { hasPictureInPicture },
                    )
                    val stage by container.browser.stageSession.collectAsStateWithLifecycle()
                    val paired by container.browser.pairedSession.collectAsStateWithLifecycle()
                    val floating by container.browser.floatingSession.collectAsStateWithLifecycle()
                    val peek by container.browser.peek.collectAsStateWithLifecycle()
                    EnginePromptHost(session = rememberAskingSession(peek?.session, session, stage, paired, floating))
                    DownloadPromptHost(
                        downloads = container.downloadManager,
                        notices = downloadNotices,
                        showsPrivate = tabs.isPrivate,
                    )
                    UpdatePromptHost(
                        updater = container.updater,
                        // Held back while Settings is open, so it never covers the Updates page.
                        enabled = !settingsOpen && !inPictureInPicture,
                        onViewUpdate = {
                            settingsOpenPage = SettingsPage.Updates
                            settingsOpen = true
                        },
                    )
                    SplashExit(splash, toWordmark = !settingsOpen)
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SETTINGS_OPEN, settingsOpen)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        appContainer.onConfigurationChanged(newConfig)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openLink(intent)
        openDownloads(intent)
    }

    override fun onTopResumedActivityChanged(isTop: Boolean) {
        super.onTopResumedActivityChanged(isTop)
        recentsCover.onTopResumedChanged(isTop)
    }

    override fun onResume() {
        super.onResume()
        // An activity in the small window is paused. Brought back while the window still shrinks, Android 16 often
        // never says that it has left it, and the controls would stay away.
        inPictureInPicture = false
    }

    override fun onPause() {
        super.onPause()
        appContainer.browser.onLeaving()
    }

    // Android may end the process from here on: the tabs are saved now.
    override fun onStop() {
        super.onStop()
        appContainer.browser.onBackground()
    }

    override fun onDestroy() {
        appContainer.engine.releaseActivityLauncher(engineActivities)
        // Results for this activity can no longer arrive: the pages waiting on them get a refusal.
        engineActivities.cancelAll()
        super.onDestroy()
    }

    /**
     * Keeps the splash up until the composition has the Theme setting and the first screen is
     * settled ([SplashHandoff.screenReady]): the saved tabs are back and the open page's cover has its
     * picture. What it uncovers is then drawn once, rather than in the device's mode or as a new
     * tab first. Never longer than [SPLASH_HOLD_MAX_MS]: a slow read shows what there is.
     */
    private fun holdSplashUntilReady() {
        val content = findViewById<View>(android.R.id.content)
        val start = SystemClock.uptimeMillis()
        content.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    val ready =
                        splashMayEnd(
                            themeKnown = themeComposed,
                            screenReady = splash.screenReady,
                            heldMillis = SystemClock.uptimeMillis() - start,
                        )
                    if (ready) content.viewTreeObserver.removeOnPreDrawListener(this)
                    return ready
                }
            },
        )
    }

    /**
     * The system draws the splash before Fetch runs, from a theme it keeps: the manifest's, in
     * the device's mode, unless the app hands it another. Handing it the Theme setting's means
     * the next cold start opens in that theme, with no flash of the device's. Likewise the app
     * icon: the splash's is then the one it turns into on the new tab page, however Fetch is
     * opened.
     */
    private fun followSettingsInSplash() {
        val icons = appContainer.appIcons
        lifecycleScope.launch {
            appContainer.theme
                .filterNotNull()
                .combine(icons.current) { theme, icon ->
                    splashThemeFor(theme.mode, icons.splashOverride(icon), theme.pureBlack)
                }.distinctUntilChanged()
                .collect(splashScreen::setSplashScreenTheme)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun followPictureInPicture() {
        val browser = appContainer.browser
        lifecycleScope.launch {
            browser.session
                .flatMapLatest { session -> session?.state ?: flowOf(null) }
                .map(::pictureInPictureSpec)
                .distinctUntilChanged()
                .collect(::applyPictureInPicture)
        }
        addOnPictureInPictureModeChangedListener(::onPictureInPictureChanged)
    }

    private fun onPictureInPictureChanged(info: PictureInPictureModeChangedInfo) {
        inPictureInPicture = info.isInPictureInPictureMode
        // Closing the small window stops the activity before it leaves picture-in-picture;
        // expanding it brings the activity back. Only a closed window pauses the media.
        if (!info.isInPictureInPictureMode && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            appContainer.browser.session.value?.run {
                pauseMedia()
                // One without sound has no media session to pause it through.
                controlVideo(VideoCommand.Pause)
            }
        }
    }

    /** A link in Settings (the source, a release's notes) opens in a tab, which Settings closes for. */
    private fun openFromSettings(url: String) {
        settingsOpen = false
        appContainer.browser.openTab(url, isPrivate = false)
    }

    /** A download's notification was tapped. */
    private fun openDownloads(intent: Intent?) {
        if (intent?.action != DownloadNotifications.ACTION_SHOW_DOWNLOADS) return
        // As with links, a launch from recents replays the old intent.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        settingsOpen = false
        appContainer.downloadManager.requestList()
    }

    private fun openLink(intent: Intent?) {
        val url = incomingWebUrl(intent)
        if (intent == null || url == null) {
            if (isShare(intent)) Toast.makeText(this, R.string.shared_no_link, Toast.LENGTH_SHORT).show()
            return
        }
        val browser = appContainer.browser
        // A page's icon on the home screen. Another app can't pass for one.
        if (HomeScreenShortcuts.isFrom(intent)) browser.showPage(url) else browser.openFromApp(url)
        settingsOpen = false
    }
}

private const val STATE_SETTINGS_OPEN = "settingsOpen"

/** The longest the splash waits for the Theme setting and the saved tabs. */
internal const val SPLASH_HOLD_MAX_MS = 400L

internal fun splashMayEnd(
    themeKnown: Boolean,
    screenReady: Boolean,
    heldMillis: Long,
): Boolean = (themeKnown && screenReady) || heldMillis >= SPLASH_HOLD_MAX_MS

/**
 * The splash theme for [mode]: its own for Light and Dark, the manifest's (none) for System. With
 * [pureBlack] it is on true black wherever that is dark. It shows [icon], or without one the icon
 * Android picks for the launch.
 */
@StyleRes
internal fun splashThemeFor(
    mode: ThemeMode,
    icon: AppIcon? = null,
    pureBlack: Boolean = false,
): Int =
    when (icon) {
        null -> {
            when (mode) {
                ThemeMode.System -> if (pureBlack) R.style.Theme_Fetch_Splash_SystemBlack else Resources.ID_NULL
                ThemeMode.Light -> R.style.Theme_Fetch_Splash_Light
                ThemeMode.Dark -> if (pureBlack) R.style.Theme_Fetch_Splash_Black else R.style.Theme_Fetch_Splash_Dark
            }
        }

        AppIcon.Stable -> {
            when (mode) {
                ThemeMode.System -> {
                    if (pureBlack) {
                        R.style.Theme_Fetch_Splash_SystemBlack_StableIcon
                    } else {
                        R.style.Theme_Fetch_Splash_StableIcon
                    }
                }

                ThemeMode.Light -> {
                    R.style.Theme_Fetch_Splash_Light_StableIcon
                }

                ThemeMode.Dark -> {
                    if (pureBlack) {
                        R.style.Theme_Fetch_Splash_Black_StableIcon
                    } else {
                        R.style.Theme_Fetch_Splash_Dark_StableIcon
                    }
                }
            }
        }

        AppIcon.Preview -> {
            when (mode) {
                ThemeMode.System -> {
                    if (pureBlack) {
                        R.style.Theme_Fetch_Splash_SystemBlack_PreviewIcon
                    } else {
                        R.style.Theme_Fetch_Splash_PreviewIcon
                    }
                }

                ThemeMode.Light -> {
                    R.style.Theme_Fetch_Splash_Light_PreviewIcon
                }

                ThemeMode.Dark -> {
                    if (pureBlack) {
                        R.style.Theme_Fetch_Splash_Black_PreviewIcon
                    } else {
                        R.style.Theme_Fetch_Splash_Dark_PreviewIcon
                    }
                }
            }
        }

        // Only dev offers it, where it is the application's own icon.
        AppIcon.Dev -> {
            splashThemeFor(mode, pureBlack = pureBlack)
        }
    }

/** Whether another app has just shared something, a launch from recents left out as in [incomingWebUrl]. */
private fun isShare(intent: Intent?): Boolean =
    intent?.action == Intent.ACTION_SEND && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0

/**
 * The web address another app asked Fetch to open (`ACTION_VIEW`), or the first in the text it shared
 * (`ACTION_SEND`, [firstWebLink]), or null. The activity is
 * exported, so any app can send it anything: only `http` and `https` are taken, never a local
 * file or script. A launch from recents replays an old intent, whose link was handled then.
 */
internal fun incomingWebUrl(intent: Intent?): String? {
    if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
    val url =
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> sharedText(intent)?.let(::firstWebLink)
            else -> null
        }
    return url?.takeIf { LinkKind.of(it) == LinkKind.Web }
}

private fun sharedText(intent: Intent): CharSequence? =
    try {
        intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
    } catch (_: RuntimeException) {
        // Android 12 reads all extras at once, and another app can put in one of a class that Fetch lacks. For a
        // Serializable it then throws just this, not a BadParcelableException.
        null
    }
