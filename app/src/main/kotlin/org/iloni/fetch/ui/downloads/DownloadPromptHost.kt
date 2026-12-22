package org.iloni.fetch.ui.downloads

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.downloads.DownloadNotice
import org.iloni.fetch.downloads.FetchDownloadManager
import org.iloni.fetch.ui.prompts.ActionEmphasis
import org.iloni.fetch.ui.prompts.PromptAction
import org.iloni.fetch.ui.prompts.PromptDialog

/**
 * Asks before a page's download starts, and says in a toast that it did, and how it ended. Pages
 * can start downloads without a tap, so nothing reaches the Downloads folder unasked; the
 * Downloads sheet and a notification then show the progress. The first download asks for the
 * permission that notification needs, when it is clear what for.
 */
@Composable
fun DownloadPromptHost(
    downloads: FetchDownloadManager,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val askForNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(downloads, context, lifecycle) {
        // Away from the screen the notifications say it.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            downloads.notices.collect { notice ->
                Toast.makeText(context, noticeText(context, notice), Toast.LENGTH_SHORT).show()
                // Android stops showing the question by itself once the user has said no twice.
                if (notice is DownloadNotice.Started && context.lacksNotificationPermission()) {
                    askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }
    val pending by downloads.pending.collectAsStateWithLifecycle()
    pending?.let { request ->
        DownloadConfirmDialog(
            request = request,
            onDownload = { downloads.confirm(request) },
            onCancel = { downloads.decline(request) },
            modifier = modifier,
        )
    }
}

/** "Download file?" with the file's name, its site and size, and Download or Cancel. */
@Composable
fun DownloadConfirmDialog(
    request: DownloadRequest,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptics = FetchTheme.haptics
    val host = request.sourceHost
    val size = request.contentLength.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) }
    val from =
        when {
            host != null && size != null -> stringResource(R.string.download_confirm_from_size, host, size)
            host != null -> stringResource(R.string.download_confirm_from, host)
            size != null -> stringResource(R.string.download_confirm_from_page_size, size)
            else -> stringResource(R.string.download_confirm_from_page)
        }
    PromptDialog(
        title = stringResource(R.string.download_confirm_title),
        onDismissRequest = onCancel,
        modifier = modifier.testTag(DOWNLOAD_CONFIRM_TAG),
        actions = {
            PromptAction(text = stringResource(R.string.download_confirm_cancel), onClick = onCancel)
            PromptAction(
                text = stringResource(R.string.download_confirm_download),
                emphasis = ActionEmphasis.Primary,
                onClick = {
                    haptics.confirm()
                    onDownload()
                },
            )
        },
    ) {
        val colors = FetchTheme.colors
        val type = FetchTheme.typography
        Spacer(Modifier.height(FetchTheme.spacing.sm))
        Text(
            text = request.fileName,
            style = type.body,
            color = colors.content,
            maxLines = 2,
            overflow = TextOverflow.MiddleEllipsis,
        )
        Spacer(Modifier.height(FetchTheme.spacing.xxs))
        Text(text = from, style = type.bodySmall, color = colors.contentMuted)
        if (request.isPrivate) {
            Spacer(Modifier.height(FetchTheme.spacing.sm))
            Text(
                text = stringResource(R.string.download_confirm_private),
                style = type.bodySmall,
                color = colors.contentMuted,
            )
        }
    }
}

/** Whether the user has yet to allow notifications; before Android 13 there was nothing to allow. */
private fun Context.lacksNotificationPermission(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

/** A toast is its own window, read once: the context's current resources are the right ones. */
private fun noticeText(
    context: Context,
    notice: DownloadNotice,
): String =
    when (notice) {
        is DownloadNotice.Started -> context.getString(R.string.download_started, notice.fileName)
        is DownloadNotice.Completed -> context.getString(R.string.download_completed, notice.fileName)
        is DownloadNotice.Failed -> context.getString(R.string.download_failed, notice.fileName)
    }

const val DOWNLOAD_CONFIRM_TAG = "download_confirm"
