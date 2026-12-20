package org.iloni.fetch.ui.browser

import android.content.ActivityNotFoundException
import android.content.Context
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ExternalLink

/** Starts the app a link belongs to. */
fun interface ExternalAppLauncher {
    /** False when no app took the link. */
    fun launch(link: ExternalLink): Boolean
}

/**
 * Starts links from [context]. The engine built each intent to reach only non-browser apps
 * that accept links from browsers, so a refusal is the system's answer, not a crash.
 */
fun contextAppLauncher(context: Context): ExternalAppLauncher =
    ExternalAppLauncher { link ->
        try {
            context.startActivity(link.intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            // An activity that requires a permission Fetch does not hold.
            false
        }
    }

/**
 * Asks before a private tab hands a link to another app, which would see it outside private
 * browsing. Staying loads a web link in the tab instead.
 */
@Composable
fun AppLinkDialog(
    onOpen: () -> Unit,
    onStay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    AlertDialog(
        onDismissRequest = onStay,
        modifier = modifier.testTag(APP_LINK_DIALOG_TAG),
        shape = FetchTheme.shapes.dialog,
        containerColor = colors.surfaceElevated,
        title = { Text(stringResource(R.string.app_link_title), style = FetchTheme.typography.title) },
        text = { Text(stringResource(R.string.app_link_body), color = colors.contentMuted) },
        confirmButton = {
            TextButton(onClick = onOpen) { Text(stringResource(R.string.app_link_open), color = colors.accent) }
        },
        dismissButton = {
            TextButton(onClick = onStay) { Text(stringResource(R.string.app_link_stay), color = colors.content) }
        },
    )
}

const val APP_LINK_DIALOG_TAG = "app_link_dialog"
