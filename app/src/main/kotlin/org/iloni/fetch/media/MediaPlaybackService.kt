package org.iloni.fetch.media

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.iloni.fetch.appContainer

/**
 * Tells Android that Fetch is playing media, so that it neither freezes nor ends the process behind other
 * apps or with the screen off, nor refuses it the audio. It plays nothing: the page does, and
 * [MediaSessionBridge] decides how long this runs ([MediaSessionBridge.hold]) and what its notification shows.
 */
class MediaPlaybackService : Service() {
    private val scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
    private var following: Job? = null
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fetch:media")
            .apply { setReferenceCounted(false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val media = appContainer.media
        following?.cancel()
        // Android ends an app that does not do this after every start, even if the media is gone by now.
        if (!goForeground(media)) {
            media.onServiceEnded()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        media.onServiceForeground()
        following =
            scope.launch {
                val waking = launch { media.hold.collectLatest { if (it == MediaHold.Awake) stayAwake() } }
                media.hold.first { it == MediaHold.None }
                waking.cancel()
                stopForeground(if (media.keepsNotification) STOP_FOREGROUND_DETACH else STOP_FOREGROUND_REMOVE)
                media.onServiceEnded()
                // Not if another start is on its way: that one is for media that plays again.
                stopSelf(startId)
            }
        // Started again after the process ended, there would be nothing playing.
        return START_NOT_STICKY
    }

    private fun goForeground(media: MediaSessionBridge): Boolean =
        try {
            startForeground(
                MediaSessionBridge.NOTIFICATION_ID,
                media.serviceNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
            true
        } catch (e: IllegalStateException) {
            Log.w(LOG_TAG, "Playing without a foreground service", e)
            false
        }

    /**
     * Holds the processor for as long as this runs, renewing the lock so that it can't outlive a mistake by much.
     * Android's own lock for sound that plays is not there between two tracks, while the page fetches the next.
     */
    private suspend fun stayAwake() {
        try {
            while (true) {
                wakeLock.acquire(WAKE_LOCK_MS)
                delay(WAKE_LOCK_MS / 2)
            }
        } finally {
            if (wakeLock.isHeld) wakeLock.release()
        }
    }

    /** Swiped out of the app switcher, Fetch falls silent, as it did when Android ended it for that. */
    override fun onTaskRemoved(rootIntent: Intent?) = appContainer.media.dismiss()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val LOG_TAG = "FetchMedia"
        const val WAKE_LOCK_MS = 10 * 60 * 1_000L
    }
}
