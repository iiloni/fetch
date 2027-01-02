package org.iloni.fetch.ui.extensions

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import org.iloni.fetch.R
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSurface
import org.iloni.fetch.core.engine.extensions.AdBlockerPopup
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus
import org.iloni.fetch.core.engine.extensions.ExtensionManager
import org.iloni.fetch.ui.library.LibraryHeader
import org.iloni.fetch.ui.library.LibrarySheetSurface

/** What the menu knows of uBlock Origin for the page on screen. */
data class AdBlockerForSite(
    val isInstalled: Boolean = false,
    /** Whether the user has turned it off for the page's site. */
    val isOff: Boolean = false,
)

@Composable
internal fun rememberAdBlockerForSite(
    extensions: ExtensionManager,
    session: EngineSession?,
): AdBlockerForSite {
    val status by extensions.adBlocker.collectAsStateWithLifecycle()
    val isOff by remember(extensions, session) { session?.let(extensions::isAdBlockerOff) ?: flowOf(false) }
        .collectAsStateWithLifecycle(initialValue = false)
    return AdBlockerForSite(isInstalled = status is AdBlockerStatus.Installed, isOff = isOff)
}

/** The page the active tab shows, for uBlock Origin's popup. */
class AdBlockedPage(
    val session: EngineSession,
    val extensions: ExtensionManager,
)

/**
 * uBlock Origin's own popup for [page], with its switch for the site, until it closes itself ([onDone]). The engine reloads the
 * page once that is changed. The popup stays with the page it was opened for: another one has its own.
 */
@Composable
internal fun AdBlockerSheet(
    page: AdBlockedPage,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val done by rememberUpdatedState(onDone)
    var popup by remember(page.session) { mutableStateOf<AdBlockerPopup?>(null) }
    DisposableEffect(page.session) {
        val opened = page.extensions.openAdBlocker(page.session)
        popup = opened
        if (opened == null) done()
        onDispose { opened?.close() }
    }
    LaunchedEffect(popup) {
        popup?.session?.state?.first { it.isCloseRequested } ?: return@LaunchedEffect
        done()
    }
    LibrarySheetSurface(modifier) {
        LibraryHeader(title = stringResource(R.string.ad_blocker_title)) {}
        Box(Modifier.fillMaxWidth().height(POPUP_HEIGHT)) {
            popup?.session?.let { session ->
                val isPainted by session.surfacePainted.collectAsStateWithLifecycle()
                // The engine's surface is blank before its first frame.
                EngineSurface(session, Modifier.matchParentSize().alpha(if (isPainted) 1f else 0f))
            }
        }
    }
}

/** As tall as the popup is with all but its firewall. A page cannot say how tall it would be. */
private val POPUP_HEIGHT = 420.dp
