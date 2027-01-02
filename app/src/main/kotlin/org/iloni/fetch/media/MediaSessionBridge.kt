package org.iloni.fetch.media

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.iloni.fetch.MainActivity
import org.iloni.fetch.R
import org.iloni.fetch.appContainer
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.core.engine.MediaPlaybackState
import java.net.URI

/** What [MediaPlaybackService] is needed for. */
enum class MediaHold {
    /** Nothing: it ends. */
    None,

    /** Media is paused, and may be resumed from the lock screen or a headset. */
    Resting,

    /** Media plays, or did a moment ago, and the next track may be on its way: the processor stays awake too. */
    Awake,
}

/**
 * Hands the tab media [tracker] picks to Android (spec: Media): a platform [MediaSession] that
 * headset, Bluetooth and lock screen buttons reach, a media notification whose controls the
 * lock screen and the system's media player show, and audio focus, so a call or another
 * player pauses the page, as does unplugging headphones.
 *
 * A private tab's media shows a generic title, never the page's metadata, on the lock screen.
 * The notification goes when the media does, or a moment later if Fetch is out of sight, where the
 * page may be on its way to the next track. [MediaPlaybackService] holds it up meanwhile ([hold]).
 * Runs on the main thread.
 */
class MediaSessionBridge(
    context: Context,
    private val scope: CoroutineScope,
    private val tracker: MediaPlaybackTracker,
) {
    private val context = context.applicationContext
    private val notifications = this.context.getSystemService(NotificationManager::class.java)
    private val audio = this.context.getSystemService(AudioManager::class.java)
    private var session: MediaSession? = null
    private var focus: AudioFocusRequest? = null
    private var current: MediaTarget? = null
    private var started = false

    private val mutableHold = MutableStateFlow(MediaHold.None)

    /** How much of the phone the media needs. The service runs until this is [MediaHold.None]. */
    val hold: StateFlow<MediaHold> = mutableHold.asStateFlow()
    private var letGo: Job? = null
    private var service = ServiceState.Stopped
    private var shown: Notification? = null
    private var shownLabels: Pair<String, String>? = null
    private var visibleActivities = 0

    /** The last session the controls were for, which outlives its media. */
    private var last: EngineSession? = null

    /**
     * Whose media the user stopped or swiped away. Out of sight its page does not start again by itself, as with a
     * next track it had on the way.
     */
    private var ended: EngineSession? = null

    /** The user swiped the notification away: it is back when something plays again. */
    private var dismissed = false

    /** Whether the notification stays as the service ends, for media that is only paused. */
    internal val keepsNotification: Boolean get() = current != null && !dismissed

    fun start() {
        if (started) return
        started = true
        (context as? Application)?.registerActivityLifecycleCallbacks(visibility)
        tracker.start()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { tracker.target.collect(::render) }
    }

    /** A notification button ([ACTION_PLAY], [ACTION_PAUSE], [ACTION_STOP]) was pressed. */
    fun handle(action: String?) {
        if (action == ACTION_DISMISS) return dismiss()
        val target = current
        if (target == null) {
            // Between two tracks there is nothing to play or pause yet. Otherwise the notification was
            // left from a process Android ended: nothing plays any more.
            if (action == ACTION_STOP) ended = last
            if (action == ACTION_STOP || letGo?.isActive != true) release()
            return
        }
        when (action) {
            ACTION_PLAY -> {
                ended = null
                target.session.playMedia()
            }

            ACTION_PAUSE -> {
                target.session.pauseMedia()
            }

            ACTION_STOP -> {
                ended = target.session
                target.session.stopMedia()
                if (!target.media.isPlaying) endHold()
            }
        }
    }

    /** The notification was swiped away, or Fetch itself in the app switcher. What still plays pauses. */
    internal fun dismiss() {
        dismissed = true
        ended = last
        tracker.pauseAll()
        if (current == null) return release()
        endHold()
        notifications.cancel(NOTIFICATION_ID)
    }

    private fun render(target: MediaTarget?) {
        val before = current
        current = target
        if (target == null) {
            if (before != null && mayGoOn()) awaitNextTrack(before) else release()
            return
        }
        val media = target.media
        last = target.session
        val goesOn = before?.session === target.session && before.media.isPlaying
        if (media.isPlaying && !goesOn && !mayStart(target.session)) return target.session.pauseMedia()
        val platform = session ?: createSession().also { session = it }
        val (title, subtitle) = target.labels(context, named = !target.session.isPrivate)
        platform.setMetadata(
            MediaMetadata
                .Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
                .build(),
        )
        platform.setPlaybackState(playbackStateOf(media))
        platform.isActive = true
        if (media.isPlaying) onPlaying() else onPaused(target.session, wasPlaying = before?.media?.isPlaying == true)
        if (dismissed) return
        post(platform, title, subtitle, toggleFor(media), isPlaying = media.isPlaying)
    }

    /** Whether [session], which starts to play, may: see [ended]. In sight the user can see to it there. */
    private fun mayStart(session: EngineSession): Boolean {
        if (session === ended && visibleActivities == 0) {
            dismissed = true
            return false
        }
        ended = null
        dismissed = false
        return true
    }

    private fun onPlaying() {
        // Swiped away, and the page has not paused yet.
        if (dismissed) return
        letGo?.cancel()
        mutableHold.value = MediaHold.Awake
        startService()
        // Out of sight, Android 15 and later give the audio only to an app whose service is up already.
        if (visibleActivities > 0 || service != ServiceState.Starting) requestFocus()
    }

    private fun onPaused(
        session: EngineSession,
        wasPlaying: Boolean,
    ) {
        abandonFocus()
        if (session === ended) {
            endHold()
        } else if (wasPlaying) {
            letGo?.cancel()
            letGo =
                scope.launch {
                    delay(NEXT_TRACK_MS)
                    // Before Android 13 a service's notification can't be swiped away.
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@launch endHold()
                    mutableHold.value = MediaHold.Resting
                    delay(PAUSED_MS - NEXT_TRACK_MS)
                    mutableHold.value = MediaHold.None
                }
        }
    }

    // The next track, out of sight

    /**
     * Whether media that went away may be followed by more: a page that goes to its next track can lose the first
     * one's. Without the service it could not play then, and from there Android may not let it start again. On
     * screen it can, and the user is the one who left the page.
     */
    private fun mayGoOn() =
        visibleActivities == 0 && service != ServiceState.Stopped && last !== ended &&
            mutableHold.value == MediaHold.Awake

    private fun awaitNextTrack(last: MediaTarget) {
        abandonFocus()
        val platform = session ?: return release()
        platform.setPlaybackState(
            PlaybackState
                .Builder()
                .setActions(PlaybackState.ACTION_STOP)
                .setState(PlaybackState.STATE_BUFFERING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0f)
                .build(),
        )
        // What the media was called, not the page: that may be another by now.
        val (title, subtitle) = shownLabels ?: last.labels(context, named = false)
        post(platform, title, subtitle, toggle = null, isPlaying = false)
        letGo?.cancel()
        letGo =
            scope.launch {
                delay(NEXT_TRACK_MS)
                // The next page may have media by now that it has not played.
                if (current == null) release() else endHold()
            }
    }

    private fun endHold() {
        letGo?.cancel()
        mutableHold.value = MediaHold.None
    }

    // The service

    /**
     * Refused when Fetch is out of sight and the user did not ask. Android 15 and later refuse the audio then too,
     * which pauses the page; before, it plays for as long as Android lets it.
     */
    private fun startService() {
        if (service != ServiceState.Stopped) return
        service = ServiceState.Starting
        try {
            context.startForegroundService(Intent(context, MediaPlaybackService::class.java))
        } catch (e: IllegalStateException) {
            service = ServiceState.Stopped
            Log.w(LOG_TAG, "Playing without a foreground service", e)
        }
    }

    internal fun onServiceForeground() {
        service = ServiceState.Foreground
        if (current?.media?.isPlaying == true) requestFocus()
    }

    /** It ended, or Android refused it. */
    internal fun onServiceEnded() {
        val wasRefused = service == ServiceState.Starting
        service = ServiceState.Stopped
        if (wasRefused && current?.media?.isPlaying == true) requestFocus()
    }

    /** What the service shows as it starts, also if the media it was started for has just gone. */
    internal fun serviceNotification(): Notification {
        shown?.let { return it }
        ensureChannel()
        return Notification
            .Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_media)
            .setContentTitle(context.getString(R.string.media_channel_name))
            .build()
    }

    private val visibility =
        object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                visibleActivities++
                // Refused out of sight, it may start now.
                if (current?.media?.isPlaying == true) startService()
            }

            override fun onActivityStopped(activity: Activity) {
                visibleActivities--
            }

            override fun onActivityCreated(
                activity: Activity,
                savedInstanceState: Bundle?,
            ) = Unit

            override fun onActivityResumed(activity: Activity) = Unit

            override fun onActivityPaused(activity: Activity) = Unit

            override fun onActivitySaveInstanceState(
                activity: Activity,
                outState: Bundle,
            ) = Unit

            override fun onActivityDestroyed(activity: Activity) = Unit
        }

    private fun createSession(): MediaSession =
        MediaSession(context, SESSION_TAG).apply {
            setCallback(
                object : MediaSession.Callback() {
                    override fun onPlay() = handle(ACTION_PLAY)

                    override fun onPause() = handle(ACTION_PAUSE)

                    override fun onStop() = handle(ACTION_STOP)
                },
                Handler(Looper.getMainLooper()),
            )
            setSessionActivity(openAppIntent())
        }

    // Notifications tied to a media session (MediaStyle with its token) are exempt from
    // POST_NOTIFICATIONS on Android 13+, so they show whatever the user answered for downloads.
    @SuppressLint("NotificationPermission")
    private fun post(
        platform: MediaSession,
        title: String,
        subtitle: String,
        toggle: Notification.Action?,
        isPlaying: Boolean,
    ) {
        ensureChannel()
        val notification =
            Notification
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_media)
                .setContentTitle(title)
                .setContentText(subtitle)
                .setContentIntent(openAppIntent())
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                .setOngoing(isPlaying)
                .setDeleteIntent(broadcast(ACTION_DISMISS))
                .apply { toggle?.let(::addAction) }
                .addAction(action(R.drawable.ic_media_stop, R.string.media_stop, ACTION_STOP))
                .setStyle(
                    Notification.MediaStyle().setMediaSession(platform.sessionToken).setShowActionsInCompactView(0),
                ).build()
        shown = notification
        shownLabels = title to subtitle
        notifications.notify(NOTIFICATION_ID, notification)
    }

    private fun toggleFor(media: MediaPlaybackState): Notification.Action =
        if (media.isPlaying) {
            action(R.drawable.ic_media_pause, R.string.media_pause, ACTION_PAUSE)
        } else {
            action(R.drawable.ic_media_play, R.string.media_play, ACTION_PLAY)
        }

    private fun action(
        icon: Int,
        label: Int,
        name: String,
    ): Notification.Action =
        Notification.Action
            .Builder(Icon.createWithResource(context, icon), context.getString(label), broadcast(name))
            .build()

    private fun broadcast(name: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            name.hashCode(),
            Intent(context, MediaActionReceiver::class.java).setAction(name),
            PendingIntent.FLAG_IMMUTABLE,
        )

    private fun openAppIntent(): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )

    private fun ensureChannel() {
        if (notifications.getNotificationChannel(CHANNEL_ID) != null) return
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.media_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.media_channel_description)
                setShowBadge(false)
            }
        notifications.createNotificationChannel(channel)
    }

    private fun requestFocus() {
        if (focus != null) return
        val request =
            AudioFocusRequest
                .Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build(),
                ).setOnAudioFocusChangeListener(::onFocusChange, Handler(Looper.getMainLooper()))
                .build()
        if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            // A call holds the audio: the page waits rather than play over it.
            tracker.pauseAll()
            return
        }
        focus = request
        ContextCompat.registerReceiver(
            context,
            becomingNoisy,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    private fun abandonFocus() {
        val request = focus ?: return
        focus = null
        audio.abandonAudioFocusRequest(request)
        context.unregisterReceiver(becomingNoisy)
    }

    // Ducking is the system's (Android 8+); a real loss pauses, and the user resumes.
    private fun onFocusChange(change: Int) {
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            abandonFocus()
            tracker.pauseAll()
        }
    }

    /** Headphones unplugged or Bluetooth gone: no page must carry on out loud. */
    private val becomingNoisy =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) tracker.pauseAll()
            }
        }

    private fun release() {
        abandonFocus()
        session?.let {
            it.isActive = false
            it.release()
        }
        session = null
        // Before the notification, which Android does not take from a service in the foreground.
        endHold()
        shown = null
        shownLabels = null
        notifications.cancel(NOTIFICATION_ID)
    }

    private enum class ServiceState { Stopped, Starting, Foreground }

    companion object {
        const val ACTION_PLAY = "org.iloni.fetch.media.PLAY"
        const val ACTION_PAUSE = "org.iloni.fetch.media.PAUSE"
        const val ACTION_STOP = "org.iloni.fetch.media.STOP"
        const val ACTION_DISMISS = "org.iloni.fetch.media.DISMISS"
        const val CHANNEL_ID = "media_playback"
        const val NOTIFICATION_ID = 1001

        /** How long a page out of sight has to go to its next track. */
        const val NEXT_TRACK_MS = 30_000L

        /** How long paused media keeps the service: what Android advises for playback that may go on. */
        const val PAUSED_MS = 10 * 60 * 1_000L
        private const val SESSION_TAG = "Fetch"
        private const val LOG_TAG = "FetchMedia"
    }
}

/** The platform playback state for [media]: what the system's controls may offer. */
internal fun playbackStateOf(media: MediaPlaybackState): PlaybackState {
    var actions = PlaybackState.ACTION_STOP or PlaybackState.ACTION_PLAY_PAUSE
    if (media.canPlay) actions = actions or PlaybackState.ACTION_PLAY
    if (media.canPause) actions = actions or PlaybackState.ACTION_PAUSE
    val state = if (media.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
    return PlaybackState
        .Builder()
        .setActions(actions)
        .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (media.isPlaying) 1f else 0f)
        .build()
}

/**
 * What the media is called, and by whom or where: the same on the lock screen and on the bar. Not
 * [named], it only says that a private tab is playing.
 */
internal fun MediaTarget.labels(
    context: Context,
    named: Boolean,
    page: EngineSessionState = session.state.value,
): Pair<String, String> {
    if (!named) return context.getString(R.string.media_private_title) to ""
    val host = hostOf(page.url)
    // Of private media Gecko itself only says that "Firefox is playing media": the page's title says more.
    val told = media.takeUnless { session.isPrivate }
    val title =
        told
            ?.title
            .orEmpty()
            .ifBlank { page.title }
            .ifBlank { host }
    return title to
        told
            ?.artist
            .orEmpty()
            .ifBlank { host }
            .takeUnless { it == title }
            .orEmpty()
}

private fun hostOf(url: String): String {
    if (LinkKind.of(url) != LinkKind.Web) return ""
    return runCatching { URI(url).host }.getOrNull()?.removePrefix("www.").orEmpty()
}

/**
 * The media notification's buttons. Not exported: only Fetch's own notification, through its
 * explicit intents, can reach it.
 */
class MediaActionReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        context.appContainer.media.handle(intent.action)
    }
}
