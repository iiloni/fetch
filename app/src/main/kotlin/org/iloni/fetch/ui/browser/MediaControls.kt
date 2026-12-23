package org.iloni.fetch.ui.browser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.media.MediaPlaybackTracker
import org.iloni.fetch.media.MediaTarget
import org.iloni.fetch.media.labels
import org.iloni.fetch.ui.bar.MediaActions
import org.iloni.fetch.ui.bar.MediaChrome

/** The bar's controls of the media playing: whether they have a button, and whether they are open. */
@Stable
internal class MediaControls {
    /** What plays, or was paused a moment ago; null while the bar shows nothing of it. */
    var media: MediaChrome? by mutableStateOf(null)
    var actions: MediaActions by mutableStateOf(MediaActions())

    var isOpen by mutableStateOf(false)
        private set

    /** Counts what the user does with them, each of which keeps them open a while longer. */
    var uses by mutableIntStateOf(0)
        private set

    fun open() {
        isOpen = true
        uses++
    }

    fun close() {
        isOpen = false
    }

    fun used() {
        uses++
    }
}

/**
 * Follows what [tracker] has the system's media controls show, so the bar and the notification never
 * disagree. Paused, it leaves the bar after [PAUSED_MS]: the page and the notification still have it.
 * Open, the controls close by themselves [OPEN_MS] after they were last used, or later for those who
 * asked Android for more time.
 *
 * Private media is not named while regular tabs are showing.
 */
@Composable
internal fun rememberMediaControls(
    tracker: MediaPlaybackTracker?,
    controller: BrowserController,
    showsPrivate: Boolean,
): MediaControls {
    val controls = remember { MediaControls() }
    val target by (tracker?.target ?: NoMedia).collectAsStateWithLifecycle()
    val activeSession by controller.session.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val current = target
    val session = current?.session
    val isPlaying = current?.media?.isPlaying == true

    // A page may only change its title once its next song is playing. With its session, so that one
    // tab's title never passes for another's.
    val pages =
        remember(session) {
            session?.state?.distinctUntilChangedBy { it.title to it.url }?.map { session to it } ?: emptyFlow()
        }
    val page by pages.collectAsStateWithLifecycle(null)

    // Media that is only paused when it is first seen has its own controls in the page.
    var recent by remember(session) { mutableStateOf(isPlaying) }
    LaunchedEffect(session, isPlaying) {
        if (isPlaying) {
            recent = true
        } else {
            delay(PAUSED_MS)
            recent = false
        }
    }
    controls.media =
        current?.takeIf { isPlaying || recent }?.let {
            val named = !it.session.isPrivate || showsPrivate
            val latest = page?.takeIf { (of) -> of === it.session }?.second
            val (title, subtitle) =
                if (latest != null) it.labels(context, named, latest) else it.labels(context, named)
            MediaChrome(
                title = title,
                subtitle = subtitle,
                isPlaying = isPlaying,
                canToggle = if (isPlaying) it.media.canPause else it.media.canPlay,
                isActiveTab = it.session === activeSession,
            )
        }
    controls.actions =
        remember(controls, session, controller) {
            MediaActions(
                onToggle = {
                    controls.used()
                    session?.run { if (state.value.media.isPlaying) pauseMedia() else playMedia() }
                },
                onStop = {
                    controls.close()
                    session?.stopMedia()
                },
                onShowTab = {
                    controls.close()
                    session?.let(controller::tabOf)?.let(controller::selectTab)
                },
                onOpen = controls::open,
                onClose = controls::close,
            )
        }
    val timeouts = LocalAccessibilityManager.current
    LaunchedEffect(controls.isOpen, controls.uses) {
        if (!controls.isOpen) return@LaunchedEffect
        delay(timeouts?.calculateRecommendedTimeoutMillis(OPEN_MS, containsControls = true) ?: OPEN_MS)
        controls.close()
    }
    val gone = controls.media == null
    LaunchedEffect(gone) { if (gone) controls.close() }
    return controls
}

private val NoMedia: StateFlow<MediaTarget?> = MutableStateFlow(null)

/** How long paused media keeps its button on the bar, to be taken up again. */
internal const val PAUSED_MS = 60_000L

/** How long the controls stay open untouched. */
internal const val OPEN_MS = 5_000L
