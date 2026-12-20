package org.iloni.fetch

import android.content.Intent
import android.content.res.Configuration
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
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.media.applyPictureInPicture
import org.iloni.fetch.media.pictureInPictureSpec
import org.iloni.fetch.tier.rememberWindowGeometry
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.downloads.DownloadPromptHost
import org.iloni.fetch.ui.prompts.ActivityResultEngineLauncher
import org.iloni.fetch.ui.prompts.EnginePromptHost

/**
 * The one activity. It handles size, density, orientation, color mode and keyboard changes
 * itself (`android:configChanges`, ADR 0003), so folding, rotating, resizing in multi-window
 * or attaching a keyboard never recreates it: the page keeps its surface and scroll position,
 * and the screen keeps what it shows. The tabs live in `AppContainer`, so a recreation that
 * does happen still keeps them. It is a single instance (`singleTask`): a link from another
 * app arrives in [onNewIntent] and opens as a new tab.
 *
 * It is also where the engine starts system screens it needs a result from (WebAuthn's
 * passkey and security key sheets), and it shows the active tab's prompts and permission
 * requests over the browser ([EnginePromptHost]), and the download confirmation
 * ([DownloadPromptHost]).
 *
 * Fullscreen playback goes to picture-in-picture when the user leaves (spec: Media): the
 * activity keeps its parameters in step with the tab on screen, shows only the page while
 * the window is small, and pauses the media when the user closes that window.
 */
class MainActivity : ComponentActivity() {
    // Registered before the activity starts, as activity results require.
    private val engineActivities = ActivityResultEngineLauncher(this)

    private var inPictureInPicture by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = appContainer
        container.engine.setActivityLauncher(engineActivities)
        // A recreated activity is handed the intent that first started it; its link is a tab already.
        if (savedInstanceState == null) openLink(intent)
        container.media.start()
        followPictureInPicture()
        setContent {
            FetchTheme {
                Box(Modifier.fillMaxSize()) {
                    BrowserScreen(
                        controller = container.browser,
                        settings = container.settings,
                        engine = container.engine.info,
                        channel = container.channel,
                        window = rememberWindowGeometry(),
                        showDebugTools = container.showDebugTools,
                        pictureInPicture = inPictureInPicture,
                        shortcuts = container.shortcuts,
                        library = container.library,
                        downloads = container.downloadManager,
                    )
                    val session by container.browser.session.collectAsStateWithLifecycle()
                    EnginePromptHost(session = session)
                    DownloadPromptHost(downloads = container.downloadManager)
                }
            }
        }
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

    // The activity handles uiMode changes itself (to keep pages alive), so the system bars'
    // icon colors must be picked again for the new light or dark mode.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge()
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

    private fun openLink(intent: Intent?) {
        incomingWebUrl(intent)?.let(appContainer.browser::openFromApp)
    }
}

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
