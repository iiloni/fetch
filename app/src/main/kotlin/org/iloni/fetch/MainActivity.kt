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
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.tier.rememberWindowGeometry
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.prompts.ActivityResultEngineLauncher
import org.iloni.fetch.ui.prompts.EnginePromptHost

/**
 * The one activity. It handles size, density, orientation and keyboard changes itself
 * (`android:configChanges`, ADR 0003), so folding, rotating or attaching a keyboard never
 * recreates it; the tabs live in `AppContainer`, so a recreation that does happen still
 * keeps them. It is a single instance (`singleTask`): a link from another app arrives in
 * [onNewIntent] and opens as a new tab.
 *
 * It is also where the engine starts system screens it needs a result from (WebAuthn's
 * passkey and security key sheets), and it shows the active tab's prompts and permission
 * requests over the browser ([EnginePromptHost]).
 */
class MainActivity : ComponentActivity() {
    // Registered before the activity starts, as activity results require.
    private val engineActivities = ActivityResultEngineLauncher(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = appContainer
        container.engine.setActivityLauncher(engineActivities)
        // A recreated activity is handed the intent that first started it; its link is a tab already.
        if (savedInstanceState == null) openLink(intent)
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
                    )
                    val session by container.browser.session.collectAsStateWithLifecycle()
                    EnginePromptHost(session = session)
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
