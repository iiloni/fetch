package org.iloni.fetch

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.tier.rememberWindowGeometry
import org.iloni.fetch.ui.browser.BrowserScreen

/**
 * The one activity. It handles size, density, orientation and keyboard changes itself
 * (`android:configChanges`, ADR 0003), so folding, rotating or attaching a keyboard never
 * recreates it; the tabs live in `AppContainer`, so a recreation that does happen still
 * keeps them. It is a single instance (`singleTask`): a link from another app arrives in
 * [onNewIntent] and opens as a new tab.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = appContainer
        // A recreated activity is handed the intent that first started it; its link is a tab already.
        if (savedInstanceState == null) openLink(intent)
        setContent {
            FetchTheme {
                BrowserScreen(
                    controller = container.browser,
                    settings = container.settings,
                    engine = container.engine.info,
                    channel = container.channel,
                    window = rememberWindowGeometry(),
                    showDebugTools = container.showDebugTools,
                )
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
