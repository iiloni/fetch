package org.iloni.fetch.ui.browser

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.iloni.fetch.R
import org.iloni.fetch.ui.shareSheet

/** Something another app does with selected text, such as translating it. */
internal data class TextApp(
    val label: String,
    val component: ComponentName,
)

/** The apps that take text, looked up off the main thread each time some is [selected]. */
@Composable
internal fun rememberTextApps(selected: Boolean): List<TextApp> {
    val context = LocalContext.current
    val apps by produceState(emptyList<TextApp>(), context, selected) {
        if (selected) value = withContext(Dispatchers.IO) { textApps(context) }
    }
    return apps
}

/** As Android's own text toolbar finds them: what Fetch may start, in the system's order. */
internal fun textApps(context: Context): List<TextApp> {
    val packages = context.packageManager
    return packages
        .queryIntentActivities(processText(), PackageManager.MATCH_DEFAULT_ONLY)
        .filter { it.activityInfo.exported && context.holds(it.activityInfo.permission) }
        .map { found ->
            TextApp(
                label = found.loadLabel(packages).toString(),
                component = ComponentName(found.activityInfo.packageName, found.activityInfo.name),
            )
        }
}

private fun Context.holds(permission: String?): Boolean =
    permission == null || checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

private fun processText() =
    Intent(Intent.ACTION_PROCESS_TEXT).addCategory(Intent.CATEGORY_DEFAULT).setType("text/plain")

/** Hands [text] to [app]. A page's text cannot be replaced, which the app is told. */
internal fun openTextApp(
    context: Context,
    app: TextApp,
    text: String,
) {
    val intent =
        processText()
            .setComponent(app.component)
            .putExtra(Intent.EXTRA_PROCESS_TEXT, text.take(MAX_TEXT))
            .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.selection_app_failed, Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, R.string.selection_app_failed, Toast.LENGTH_SHORT).show()
    }
}

/** Offers [text] to other apps through Android's share sheet. */
internal fun shareText(
    context: Context,
    text: String,
) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text.take(MAX_TEXT))
    try {
        context.startActivity(shareSheet(context, send, R.string.selection_share_chooser))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.menu_share_none, Toast.LENGTH_SHORT).show()
    }
}

/** What fits in an intent, whose limit is about a megabyte for everything in it. */
private const val MAX_TEXT = 100_000
