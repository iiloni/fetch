package org.iloni.fetch.ui.browser

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.browser.FaviconStore
import org.iloni.fetch.homescreen.HomeScreenShortcuts

/** Asks for an icon for the page at [url] on the home screen, or null while the launcher takes none. */
@Composable
internal fun rememberAddToHomeScreen(
    title: String,
    url: String,
    favicons: FaviconStore,
): (() -> Unit)? {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isSupported by remember { mutableStateOf(HomeScreenShortcuts.isSupported(context)) }
    // Another launcher may have been chosen meanwhile.
    LifecycleResumeEffect(context) {
        isSupported = HomeScreenShortcuts.isSupported(context)
        onPauseOrDispose {}
    }
    if (!isSupported) return null
    return {
        scope.launch {
            if (!HomeScreenShortcuts.request(context, title, url, favicons)) {
                Toast.makeText(context, R.string.home_screen_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
