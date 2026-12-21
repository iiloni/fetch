package org.iloni.fetch

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.media.applyPictureInPicture
import org.iloni.fetch.media.pictureInPictureSpec
import org.iloni.fetch.tier.LayoutTierPolicy
import org.iloni.fetch.tier.rememberWindowGeometry
import org.iloni.fetch.ui.FetchAppTheme
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.downloads.DownloadPromptHost
import org.iloni.fetch.ui.prompts.ActivityResultEngineLauncher
import org.iloni.fetch.ui.prompts.EnginePromptHost
import org.iloni.fetch.ui.settings.SettingsHost
import org.iloni.fetch.ui.settings.SettingsPage
import org.iloni.fetch.ui.updates.UpdatePromptHost
import org.iloni.fetch.ui.updates.UpdatesHost

/**
 * The one activity. It handles size, density, orientation, color mode and keyboard changes
 * itself (`android:configChanges`, ADR 0003), so folding, rotating, resizing in multi-window
 * or attaching a keyboard never recreates it: the page keeps its surface and scroll position,
 * and the screen keeps what it shows. The tabs live in `AppContainer`, so a recreation that
 * does happen still keeps them. It is a single instance (`singleTask`): a link from another
 * app arrives in [onNewIntent] and opens as a new tab.
 *
 * It is also where the engine starts system screens it needs a result from (WebAuthn's
 * passkey and security key sheets), and it shows Settings over the browser ([SettingsHost],
 * opened from the menu), then the active tab's prompts and permission requests
 * ([EnginePromptHost]) and the download confirmation ([DownloadPromptHost]) over both, so a
 * page that asks while Settings is open is still answered. Everything is drawn in the Theme
 * setting ([FetchAppTheme]).
 *
 * The self-updater checks at launch (at most daily, stable and preview only), lives on Settings'
 * Updates page and, the first time it finds a release, offers it in a dialog over the browser
 * ([UpdatePromptHost]) whose View update opens that page.
 *
 * Fullscreen playback goes to picture-in-picture when the user leaves (spec: Media): the
 * activity keeps its parameters in step with the tab on screen, shows only the page while
 * the window is small, and pauses the media when the user closes that window.
 */
class MainActivity : ComponentActivity() {
    // Registered before the activity starts, as activity results require.
    private val engineActivities = ActivityResultEngineLauncher(this)

    private var inPictureInPicture by mutableStateOf(false)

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
        container.themeMode
        container.engine.setActivityLauncher(engineActivities)
        // A recreated activity is handed the intent that first started it; its link is a tab already.
        if (savedInstanceState == null) openLink(intent)
        container.media.start()
        followPictureInPicture()
        // At most daily, on stable and preview only; what it finds is offered by the prompt below.
        container.updater.checkOnLaunch()
        setContent {
            val themeMode by container.themeMode.collectAsStateWithLifecycle()
            // Until the setting is read (usually before the first frame), the device's mode.
            FetchAppTheme(mode = themeMode ?: ThemeMode.System) {
                Box(Modifier.fillMaxSize()) {
                    val window = rememberWindowGeometry()
                    val debug by container.browser.debug.collectAsStateWithLifecycle()
                    BrowserScreen(
                        controller = container.browser,
                        settings = container.settings,
                        engine = container.engine.info,
                        channel = container.channel,
                        window = window,
                        showDebugTools = container.showDebugTools,
                        pictureInPicture = inPictureInPicture,
                        shortcuts = container.shortcuts,
                        library = container.library,
                        downloads = container.downloadManager,
                        onOpenSettings = {
                            settingsOpenPage = SettingsPage.First
                            settingsOpen = true
                        },
                        covered = settingsOpen && !inPictureInPicture,
                    )
                    SettingsHost(
                        // Only the page shows in picture-in-picture; Settings is still open after.
                        open = settingsOpen && !inPictureInPicture,
                        onClose = { settingsOpen = false },
                        settings = container.settings,
                        extensions = container.extensions,
                        cleaner = container.library.cleaner,
                        about = container.about,
                        // The browser's tier, so Settings' dock takes the place of the bar it shows.
                        tier = LayoutTierPolicy.tier(window, debug.tierOverride),
                        onOpenLink = ::openFromSettings,
                        updatesContent = {
                            UpdatesHost(container.updater, installed = container.about, onOpenLink = ::openFromSettings)
                        },
                        openPage = settingsOpenPage,
                    )
                    val session by container.browser.session.collectAsStateWithLifecycle()
                    EnginePromptHost(session = session)
                    DownloadPromptHost(downloads = container.downloadManager)
                    UpdatePromptHost(
                        updater = container.updater,
                        // Held back while Settings is open, so it never covers the Updates page.
                        enabled = !settingsOpen && !inPictureInPicture,
                        onViewUpdate = {
                            settingsOpenPage = SettingsPage.Updates
                            settingsOpen = true
                        },
                    )
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SETTINGS_OPEN, settingsOpen)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openLink(intent)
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
            appContainer.browser.session.value
                ?.pauseMedia()
        }
    }

    /** A link in Settings (the source, a release's notes) opens in a tab, which Settings closes for. */
    private fun openFromSettings(url: String) {
        settingsOpen = false
        appContainer.browser.openTab(url, isPrivate = false)
    }

    private fun openLink(intent: Intent?) {
        val url = incomingWebUrl(intent) ?: return
        if (appContainer.browser.openFromApp(url) != null) settingsOpen = false
    }
}

private const val STATE_SETTINGS_OPEN = "settingsOpen"

/**
 * The web address another app asked Fetch to open (`ACTION_VIEW`), or null. The activity is
 * exported, so any app can send it anything: only `http` and `https` are taken, never a local
 * file or script. A launch from recents replays an old intent, whose link was handled then.
 */
internal fun incomingWebUrl(intent: Intent?): String? {
    if (intent?.action != Intent.ACTION_VIEW) return null
    if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
    return intent.dataString?.takeIf { LinkKind.of(it) == LinkKind.Web }
}
