package org.iloni.fetch.ui.downloads

import android.content.Context
import android.text.format.Formatter
import android.widget.Toast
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.downloads.DownloadNotice
import org.iloni.fetch.downloads.FetchDownloadManager
import org.iloni.fetch.ui.prompts.ActionEmphasis
import org.iloni.fetch.ui.prompts.PromptAction
import org.iloni.fetch.ui.prompts.PromptDialog
import java.net.URI

/**
 * Asks before a page's download starts, and confirms in a toast once the system has it. Pages
 * can start downloads without a tap, so nothing reaches the Downloads folder unasked; the
 * system's notification then shows the progress.
 */
@Composable
fun DownloadPromptHost(
    downloads: FetchDownloadManager,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    LaunchedEffect(downloads, context) {
        downloads.notices.collect { notice ->
            Toast.makeText(context, noticeText(context, notice), Toast.LENGTH_SHORT).show()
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
    val host = hostOf(request.url)
    val from =
        if (request.contentLength > 0) {
            stringResource(
                R.string.download_confirm_from_size,
                host,
                Formatter.formatShortFileSize(context, request.contentLength),
            )
        } else {
            stringResource(R.string.download_confirm_from, host)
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

/** A toast is its own window, read once: the context's current resources are the right ones. */
private fun noticeText(
    context: Context,
    notice: DownloadNotice,
): String =
    when (notice) {
        is DownloadNotice.Started -> context.getString(R.string.download_started, notice.fileName)
        is DownloadNotice.Failed -> context.getString(R.string.download_failed, notice.fileName)
        is DownloadNotice.Unsupported -> context.getString(R.string.download_unsupported)
    }

/** The host the file comes from, as the address bar would name it; the address itself otherwise. */
private fun hostOf(url: String): String =
    runCatching { URI(url).host }
        .getOrNull()
        ?.removePrefix("www.")
        ?.takeIf { it.isNotEmpty() }
        ?: url.substringBefore(':')

const val DOWNLOAD_CONFIRM_TAG = "download_confirm"
