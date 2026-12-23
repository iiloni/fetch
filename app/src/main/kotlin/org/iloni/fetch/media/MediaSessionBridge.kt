package org.iloni.fetch.media

import android.annotation.SuppressLint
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
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import org.iloni.fetch.MainActivity
import org.iloni.fetch.R
import org.iloni.fetch.appContainer
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.core.engine.MediaPlaybackState
import java.net.URI

/**
 * Hands the tab media [tracker] picks to Android (spec: Media): a platform [MediaSession] that
 * headset, Bluetooth and lock screen buttons reach, a media notification whose controls the
 * lock screen and the system's media player show, and audio focus, so a call or another
 * player pauses the page, as does unplugging headphones.
 *
 * A private tab's media shows a generic title, never the page's metadata, on the lock screen.
 * The notification goes when the media does. Runs on the main thread.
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

    fun start() {
        if (started) return
        started = true
        tracker.start()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { tracker.target.collect(::render) }
    }

    /** A notification button ([ACTION_PLAY], [ACTION_PAUSE], [ACTION_STOP]) was pressed. */
    fun handle(action: String?) {
        val target = current
        if (target == null) {
            // A notification left from a process Android ended: nothing plays any more.
            notifications.cancel(NOTIFICATION_ID)
            return
        }
        when (action) {
            ACTION_PLAY -> target.session.playMedia()
            ACTION_PAUSE -> target.session.pauseMedia()
            ACTION_STOP -> target.session.stopMedia()
        }
    }

    private fun render(target: MediaTarget?) {
        current = target
        if (target == null) {
            release()
            return
        }
        val media = target.media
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
        if (media.isPlaying) requestFocus() else abandonFocus()
        post(platform, media, title, subtitle)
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
        media: MediaPlaybackState,
        title: String,
        subtitle: String,
    ) {
        ensureChannel()
        val toggle =
            if (media.isPlaying) {
                action(R.drawable.ic_media_pause, R.string.media_pause, ACTION_PAUSE)
            } else {
                action(R.drawable.ic_media_play, R.string.media_play, ACTION_PLAY)
            }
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
                .setOngoing(media.isPlaying)
                .addAction(toggle)
                .addAction(action(R.drawable.ic_media_stop, R.string.media_stop, ACTION_STOP))
                .setStyle(
                    Notification.MediaStyle().setMediaSession(platform.sessionToken).setShowActionsInCompactView(0),
                ).build()
        notifications.notify(NOTIFICATION_ID, notification)
    }

    private fun action(
        icon: Int,
        label: Int,
        name: String,
    ): Notification.Action {
        val intent = Intent(context, MediaActionReceiver::class.java).setAction(name)
        val pending =
            PendingIntent.getBroadcast(context, name.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action
            .Builder(Icon.createWithResource(context, icon), context.getString(label), pending)
            .build()
    }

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
        notifications.cancel(NOTIFICATION_ID)
    }

    companion object {
        const val ACTION_PLAY = "org.iloni.fetch.media.PLAY"
        const val ACTION_PAUSE = "org.iloni.fetch.media.PAUSE"
        const val ACTION_STOP = "org.iloni.fetch.media.STOP"
        const val CHANNEL_ID = "media_playback"
        const val NOTIFICATION_ID = 1001
        private const val SESSION_TAG = "Fetch"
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
