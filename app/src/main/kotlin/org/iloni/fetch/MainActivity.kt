package org.iloni.fetch

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import org.iloni.fetch.core.design.FetchTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = appContainer
        setContent {
            FetchTheme {
                FetchShell(engine = container.engine.info, channel = container.channel)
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
