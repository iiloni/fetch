package org.iloni.fetch.ui.downloads

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.downloads.DownloadItem
import org.iloni.fetch.downloads.FetchDownloadManager

/** Opens a finished download in the app the user picks for its type, or says why it cannot. */
@Composable
internal fun rememberDownloadOpener(downloads: FetchDownloadManager): (DownloadItem) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(downloads, context, scope) {
        { item ->
            scope.launch {
                val intent = downloads.openIntent(item)
                if (intent == null) {
                    Toast.makeText(context, R.string.downloads_file_missing, Toast.LENGTH_SHORT).show()
                } else {
                    context.startViewer(intent)
                }
            }
        }
    }
}

private fun Context.startViewer(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.downloads_open_failed, Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(this, R.string.downloads_open_failed, Toast.LENGTH_SHORT).show()
    }
}
