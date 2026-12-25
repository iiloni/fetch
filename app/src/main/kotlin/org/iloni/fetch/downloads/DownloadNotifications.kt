package org.iloni.fetch.downloads

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.text.format.Formatter
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.iloni.fetch.MainActivity
import org.iloni.fetch.R
import org.iloni.fetch.appContainer
import org.iloni.fetch.core.data.downloads.DownloadStatus

/**
 * Downloads outside the browser (spec: Downloads): one notification with the progress of all that
 * are being saved, which [DownloadService] holds up, and one for each that finished or failed. A
 * private download is never named, since Android keeps a history of notifications.
 *
 * Without the notification permission nothing shows, and downloads run all the same.
 */
class DownloadNotifications(
    private val context: Context,
    private val scope: CoroutineScope,
    private val downloads: FetchDownloadManager,
) {
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private var following: Job? = null

    /** The progress notification, as it changes: at most twice a second, or Android drops updates. */
    val progress: Flow<Notification> =
        downloads.items
            .map { items -> items.filter { it.status == DownloadStatus.Running && it.systemDownloadId == null } }
            .paced(UPDATE_INTERVAL_MS)
            .map(::progressOf)

    /** Follows the downloads from here on. Calling it again changes nothing. */
    fun start() {
        if (following != null) return
        // Of a run that ended before private browsing did.
        forgetPrivate()
        following =
            scope.launch {
                // One start for each, so that one arriving as the service stops is not left without it.
                launch { downloads.begun.collect { if (downloads.isSaving.value) startService() } }
                // Its file is gone, and a tap would open nothing.
                launch {
                    downloads.deleted.collect { notifications.cancel(doneTag(it), ENDED_ID) }
                }
                launch {
                    downloads.renamed.collect { item -> postDone(item) { isShown(doneTag(item)) } }
                }
                downloads.notices.collect { notice ->
                    when (notice) {
                        is DownloadNotice.Started -> Unit

                        // Private browsing may end while its file is looked up, and [forgetPrivate] with it.
                        is DownloadNotice.Completed -> postDone(notice.item) { !downloads.isOver(notice) }

                        is DownloadNotice.Failed -> postFailed(notice)
                    }
                }
            }
    }

    /** Private browsing ended: what its downloads left in the shade goes. */
    fun forgetPrivate() {
        notifications.activeNotifications
            .filter { it.tag?.startsWith(PRIVATE_TAG) == true }
            .forEach { notifications.cancel(it.tag, it.id) }
    }

    /** Refused when Fetch is not on screen: the download then runs for as long as Android lets it. */
    private fun startService() {
        try {
            context.startForegroundService(Intent(context, DownloadService::class.java))
        } catch (e: IllegalStateException) {
            Log.w(LOG_TAG, "Downloading without a foreground service", e)
        }
    }

    /** The progress of [items], which is empty for the moment before the first has a file. */
    internal fun progressOf(items: List<DownloadItem>): Notification {
        val only = items.singleOrNull()
        val arrived = items.sumOf { it.bytesSoFar.coerceAtLeast(0) }
        val total = if (items.isNotEmpty() && items.all { it.totalBytes > 0 }) items.sumOf { it.totalBytes } else null
        val title =
            when {
                only != null -> {
                    nameOf(only.fileName, only.isPrivate)
                }

                items.isEmpty() -> {
                    context.getString(R.string.downloads_notification_starting)
                }

                else -> {
                    context.resources.getQuantityString(
                        R.plurals.downloads_notification_many,
                        items.size,
                        items.size,
                    )
                }
            }
        val text =
            when {
                total != null -> context.getString(R.string.downloads_progress, sizeOf(arrived), sizeOf(total))
                arrived > 0 -> sizeOf(arrived)
                else -> null
            }
        return builder(android.R.drawable.stat_sys_download, title)
            .setContentText(text)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setProgress(PROGRESS_MAX, total?.let { (arrived * PROGRESS_MAX / it).toInt() } ?: 0, total == null)
            .setOngoing(true)
            // On its own, or Android folds it in with the finished ones, bar and Cancel out of sight.
            .setGroup(PROGRESS_GROUP)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openList())
            .apply { if (items.isNotEmpty()) addAction(cancelAction(items)) }
            .build()
    }

    /** Says that [item] is done, if that [isWanted] still once its file is found. */
    private suspend fun postDone(
        item: DownloadItem,
        isWanted: () -> Boolean,
    ) {
        val open = downloads.openIntent(item) ?: return
        if (!isWanted()) return
        val pending =
            PendingIntent.getActivity(
                context,
                item.id.hashCode(),
                open,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        post(
            tag = doneTag(item),
            builder(android.R.drawable.stat_sys_download_done, nameOf(item.fileName, item.isPrivate))
                .setContentText(context.getString(R.string.downloads_notification_done, sizeOf(item.totalBytes)))
                .setContentIntent(pending),
        )
    }

    private fun postFailed(notice: DownloadNotice.Failed) {
        if (downloads.isOver(notice)) return
        val isPrivate = notice.privateSession != null
        post(
            tag = tagOf("failed:${notice.fileName}", isPrivate),
            builder(android.R.drawable.stat_notify_error, nameOf(notice.fileName, isPrivate))
                .setContentText(context.getString(R.string.downloads_notification_failed))
                .setContentIntent(openList()),
        )
    }

    private fun post(
        tag: String,
        builder: Notification.Builder,
    ) = notifications.notify(tag, ENDED_ID, builder.setAutoCancel(true).setGroup(ENDED_GROUP).build())

    private fun builder(
        icon: Int,
        title: String,
    ): Notification.Builder {
        ensureChannel()
        return Notification
            .Builder(context, CHANNEL_ID)
            .setSmallIcon(icon)
            .setContentTitle(title)
            .setOnlyAlertOnce(true)
    }

    private fun cancelAction(items: List<DownloadItem>): Notification.Action {
        val intent =
            Intent(context, DownloadActionReceiver::class.java)
                .putExtra(DownloadActionReceiver.EXTRA_IDS, items.map { it.id }.toLongArray())
        val pending =
            PendingIntent.getBroadcast(
                context,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val label =
            if (items.size ==
                1
            ) {
                R.string.download_confirm_cancel
            } else {
                R.string.downloads_notification_cancel_all
            }
        return Notification.Action
            .Builder(Icon.createWithResource(context, R.drawable.ic_library_close), context.getString(label), pending)
            .build()
    }

    private fun openList(): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_SHOW_DOWNLOADS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )

    private fun nameOf(
        fileName: String,
        isPrivate: Boolean,
    ) = if (isPrivate) context.getString(R.string.downloads_notification_private) else fileName

    private fun doneTag(item: DownloadItem) = tagOf("done:${item.id}", item.isPrivate)

    private fun isShown(tag: String): Boolean = notifications.activeNotifications.any { it.tag == tag }

    /** A tag would name the file too, so a private one says only which it is. */
    private fun tagOf(
        tag: String,
        isPrivate: Boolean,
    ) = if (isPrivate) "$PRIVATE_TAG${tag.hashCode()}" else tag

    private fun sizeOf(bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

    private fun ensureChannel() {
        if (notifications.getNotificationChannel(CHANNEL_ID) != null) return
        val name = context.getString(R.string.downloads_title)
        // Quiet: the user just asked for the file, and the shade is where they look for it.
        val channel = NotificationChannel(CHANNEL_ID, name, NotificationManager.IMPORTANCE_LOW)
        channel.description = context.getString(R.string.downloads_channel_description)
        channel.setShowBadge(false)
        notifications.createNotificationChannel(channel)
    }

    companion object {
        /** Opens Fetch on its Downloads list. */
        const val ACTION_SHOW_DOWNLOADS = "org.iloni.fetch.downloads.SHOW"
        const val CHANNEL_ID = "downloads"
        const val PROGRESS_ID = 1002
        private const val ENDED_ID = 1003
        private const val PROGRESS_GROUP = "progress"
        private const val ENDED_GROUP = "ended"
        private const val PRIVATE_TAG = "private:"
        private const val PROGRESS_MAX = 1_000
        private const val UPDATE_INTERVAL_MS = 500L
        private const val LOG_TAG = "FetchDownloads"
    }
}

/** The progress notification's Cancel. Not exported: only Fetch's own explicit intent reaches it. */
class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val ids = intent.getLongArrayExtra(EXTRA_IDS) ?: return
        context.appContainer.downloadManager.cancelSaving(ids.toSet())
    }

    companion object {
        const val EXTRA_IDS = "ids"
    }
}
