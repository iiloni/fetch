package org.iloni.fetch

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.tier.rememberWindowGeometry
import org.iloni.fetch.ui.browser.BrowserScreen

/**
 * The one activity. It handles size, density, orientation and keyboard changes itself
 * (`android:configChanges`, ADR 0003), so folding, rotating or attaching a keyboard never
 * recreates it; the page lives in `AppContainer`, so a recreation that does happen still
 * keeps it.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = appContainer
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

    // The activity handles uiMode changes itself (to keep pages alive), so the system bars'
    // icon colors must be picked again for the new light or dark mode.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge()
    }
}
