package org.iloni.fetch.ui.prompts

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
        if (session != null) key(session) { SessionPrompts(session) }
    }
}

@Composable
private fun SessionPrompts(session: EngineSession) {
    val prompt by session.prompt.collectAsStateWithLifecycle()
    val permission by session.permissionRequest.collectAsStateWithLifecycle()
    val state by session.state.collectAsStateWithLifecycle()

    // Results come back after the request was opened, maybe after this composable was
    // recreated: they answer whatever the session is waiting on then, if it still fits.
    val openOne =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            (session.prompt.value as? EnginePromptRequest.FileChooser)?.select(listOfNotNull(uri))
        }
    val openMany =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            (session.prompt.value as? EnginePromptRequest.FileChooser)?.select(uris)
        }
    val askAndroid =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            (session.permissionRequest.value as? EnginePermissionRequest.AndroidPermissions)?.onResult(results)
        }

    when (val current = prompt) {
        null -> {}

        is EnginePromptRequest.FileChooser -> {
            LaunchedEffect(current) {
                val types = current.mimeTypes.toTypedArray()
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

/** "example.com says", from the address the user sees; never text the page chose. */
@Composable
private fun siteHeading(state: EngineSessionState): String {
    val host = state.url.takeUnless { state.isBlank }?.let { it.toUri().host }
    return if (host.isNullOrEmpty()) {
        stringResource(
            R.string.prompt_page_says,
        )
    } else {
        stringResource(R.string.prompt_site_says, host)
    }
}
