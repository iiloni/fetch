package org.iloni.fetch.ui.prompts

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.iloni.fetch.R
import org.iloni.fetch.core.engine.EnginePermissionRequest
import org.iloni.fetch.core.engine.EnginePromptRequest
import org.iloni.fetch.core.engine.EngineRequest
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.ui.KeyboardPrivacy

/**
 * Answers what [session]'s page is waiting on: its dialogs (`alert()`, `confirm()`,
 * `prompt()`, a `<select>`, HTTP sign-in, leaving a page), its file inputs through the
 * system document picker, and its permission requests, through a site permission dialog or
 * Android's own runtime permission dialog.
 *
 * Mount it over the browser for the session on screen. One request shows at a time, prompts
 * before permissions; a background tab's requests wait until it is shown again. The host
 * draws nothing itself: dialogs and pickers are their own windows.
 */
@Composable
fun EnginePromptHost(
    session: EngineSession?,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        // A new session gets its own launchers, so a late result never answers another tab.
        if (session != null) {
            key(session) {
                // By the page that asks: a preview's or the other pane's, not always the active tab's.
                KeyboardPrivacy(session.isPrivate) { SessionPrompts(session) }
            }
        }
    }
}

@Composable
private fun SessionPrompts(session: EngineSession) {
    val prompt by session.prompt.collectAsStateWithLifecycle()
    val permission by session.permissionRequest.collectAsStateWithLifecycle()
    val state by session.state.collectAsStateWithLifecycle()

    // A result answers only the request that opened the picker or dialog: if the page withdrew
    // it meanwhile and asked again, files meant for one input never reach another. A result
    // that outlives this composable is dropped, and the request, still pending, opens again.
    val choosing = remember { Pending<EnginePromptRequest.FileChooser>() }
    val asking = remember { Pending<EnginePermissionRequest.AndroidPermissions>() }
    val openOne =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            choosing.take()?.select(listOfNotNull(uri))
        }
    val openMany =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            choosing.take()?.select(uris)
        }
    val askAndroid =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            asking.take()?.onResult(results)
        }

    when (val current = prompt) {
        null -> {}

        is EnginePromptRequest.FileChooser -> {
            LaunchedEffect(current) {
                val types = current.mimeTypes.toTypedArray()
                choosing.request = current
                launchOrDismiss(current) { if (current.multiple) openMany.launch(types) else openOne.launch(types) }
            }
        }

        else -> {
            key(current) { PromptContent(current, siteHeading(state)) }
        }
    }

    if (prompt == null) {
        when (val current = permission) {
            null -> {}

            is EnginePermissionRequest.AndroidPermissions -> {
                LaunchedEffect(current) {
                    asking.request = current
                    launchOrDismiss(current) { askAndroid.launch(current.permissionsToRequest.toTypedArray()) }
                }
            }

            is EnginePermissionRequest.ContentPermission -> {
                key(current) { SitePermissionDialog(current) }
            }
        }
    }
}

/** Starts [launch]; if no app can take it (no document picker), the page gets a refusal. */
private inline fun launchOrDismiss(
    request: EngineRequest,
    launch: () -> Unit,
) {
    try {
        launch()
    } catch (_: ActivityNotFoundException) {
        request.dismiss()
    }
}

/** "example.com says", from the address of the page that asks; never text the page chose. */
@Composable
private fun siteHeading(state: EngineSessionState): String {
    val host = state.url.takeIf { state.hasPage }?.let { it.toUri().host }
    return if (host.isNullOrEmpty()) {
        stringResource(
            R.string.prompt_page_says,
        )
    } else {
        stringResource(R.string.prompt_site_says, host)
    }
}

/** The request an open picker or system dialog will answer. */
private class Pending<T : EngineRequest> {
    var request: T? = null

    fun take(): T? = request.also { request = null }
}
