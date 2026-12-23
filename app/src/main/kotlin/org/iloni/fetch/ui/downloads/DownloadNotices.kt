package org.iloni.fetch.ui.downloads

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.R
import org.iloni.fetch.downloads.DownloadNotice

/**
 * What the bar says of downloads starting and ending, one at a time ([RunDownloadNotices]). It takes a
 * notice only while the bar can show it; anything else is a toast's to say, so each is said once.
 */
@Stable
class DownloadNotices {
    /** The notice on the bar, and its number, which tells it from another just like it. */
    internal var shown: IndexedValue<DownloadNotice>? by mutableStateOf(null)
        private set

    private val waiting = mutableStateListOf<DownloadNotice>()
    private var isAble = false

    /** Whether [shown] has been there long enough to read. */
    private var isRead = false
    private var count = 0

    /** Takes [notice] for the bar, unless the bar cannot show it now. */
    fun offer(notice: DownloadNotice): Boolean {
        if (!isAble) return false
        // One that ended has no need to be told that it started.
        if (notice !is DownloadNotice.Started) {
            waiting.removeAll {
                it is DownloadNotice.Started &&
                    it.fileName == notice.fileName && it.privateSession == notice.privateSession
            }
        }
        waiting += notice
        return true
    }

    /** Takes the notice off the bar, once the user acted on it or does not want it. */
    internal fun dismiss() {
        shown = null
    }

    /** Private browsing ended, and its downloads with it. */
    internal fun forgetPrivate() {
        waiting.removeAll { it.privateSession != null }
        if (shown?.value?.privateSession != null) shown = null
    }

    /** Whether the bar can show notices from now on. Returns those it took and did not get to show. */
    internal fun setAble(able: Boolean): List<DownloadNotice> {
        isAble = able
        if (able) return emptyList()
        val missed = listOfNotNull(shown?.value?.takeUnless { isRead }) + waiting
        shown = null
        waiting.clear()
        return missed
    }

    /** Shows one after another, each for as long as it takes to read and act on, or less while more wait. */
    internal suspend fun run(timeouts: AccessibilityManager?) {
        while (true) {
            snapshotFlow { waiting.isNotEmpty() }.first { it }
            val notice = waiting.removeAt(0)
            isRead = false
            shown = IndexedValue(++count, notice)
            val least = if (notice is DownloadNotice.Started) STARTED_LEAST_MS else ENDED_LEAST_MS
            withTimeoutOrNull(least) { snapshotFlow { shown == null }.first { it } }
            isRead = true
            val most = if (notice is DownloadNotice.Started) STARTED_MS else ENDED_MS
            val wanted = timeouts?.calculateRecommendedTimeoutMillis(most, containsText = true, containsControls = true)
            withTimeoutOrNull((wanted ?: most) - least) {
                snapshotFlow { shown == null || waiting.isNotEmpty() }.first { it }
            }
            if (waiting.isEmpty()) shown = null
        }
    }
}

/**
 * Has [notices] on the bar while it is [able] to show them, and says in a toast those that it could not
 * show after all. They are not named where [showsPrivate] is false and they are a private tab's.
 */
@Composable
internal fun RunDownloadNotices(
    notices: DownloadNotices,
    able: Boolean,
    showsPrivate: Boolean,
    hasPrivateTabs: Boolean,
) {
    val context = LocalContext.current
    val timeouts = LocalAccessibilityManager.current
    LaunchedEffect(notices, hasPrivateTabs) { if (!hasPrivateTabs) notices.forgetPrivate() }
    LaunchedEffect(notices, able) {
        notices.setAble(able).forEach { context.toast(it, named = showsPrivate) }
        if (able) notices.run(timeouts)
    }
}

internal fun Context.toast(
    notice: DownloadNotice,
    named: Boolean,
) = Toast.makeText(this, notice.text(this, named), Toast.LENGTH_SHORT).show()

/** "Downloaded report.pdf". A private tab's file goes without its name unless it is to be [named]. */
internal fun DownloadNotice.text(
    context: Context,
    named: Boolean,
): String {
    if (!isNamed(named)) {
        return context.getString(
            when (this) {
                is DownloadNotice.Started -> R.string.download_started_private
                is DownloadNotice.Completed -> R.string.download_completed_private
                is DownloadNotice.Failed -> R.string.download_failed_private
            },
        )
    }
    return context.getString(
        when (this) {
            is DownloadNotice.Started -> R.string.download_started
            is DownloadNotice.Completed -> R.string.download_completed
            is DownloadNotice.Failed -> R.string.download_failed
        },
        fileName,
    )
}

/** Whether the file may be named where private tabs' files [are][showsPrivate] or are not. */
internal fun DownloadNotice.isNamed(showsPrivate: Boolean): Boolean = privateSession == null || showsPrivate

/** How long a notice stays, and how long it stays at least while others wait. */
internal const val STARTED_MS = 4_000L
internal const val ENDED_MS = 6_000L
internal const val STARTED_LEAST_MS = 1_200L
internal const val ENDED_LEAST_MS = 3_000L
