package org.iloni.fetch.downloads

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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.iloni.fetch.appContainer

/**
 * Keeps Fetch's process running and the processor awake while downloads are being saved, with
 * their progress in a notification. It does none of the saving: [FetchDownloadManager] does, from
 * the engine's stream, which only lives in this process. It stops itself after the last download.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
    private var following: Job? = null
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fetch:downloads")
            .apply { setReferenceCounted(false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val notifications = appContainer.downloadNotifications
        // Android ends an app that does not do this after every start, even with nothing left to save.
        val isForeground = goForeground(notifications)
        following?.cancel()
        following =
            scope.launch {
                val updates =
                    launch {
                        if (!isForeground) return@launch
                        launch { stayAwake() }
                        showProgress(notifications)
                    }
                appContainer.downloadManager.isSaving.first { !it }
                updates.cancel()
                stopForeground(STOP_FOREGROUND_REMOVE)
                // Not if another start is on its way: that one follows the downloads it came for.
                stopSelf(startId)
            }
        // Started again after the process ended, there would be nothing to save.
        return START_NOT_STICKY
    }

    private fun goForeground(notifications: DownloadNotifications): Boolean =
        try {
            startForeground(
                DownloadNotifications.PROGRESS_ID,
                notifications.progressOf(emptyList()),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
            true
        } catch (e: IllegalStateException) {
            // Today's allowance is used up (see onTimeout).
            Log.w(LOG_TAG, "Downloading without a foreground service", e)
            false
        }

    /** Renews the wake lock for as long as this runs: before Android 15 that has no limit. */
    private suspend fun stayAwake() {
        while (true) {
            wakeLock.acquire(WAKE_LOCK_MS)
            delay(WAKE_LOCK_MS / 2)
        }
    }

    private suspend fun showProgress(notifications: DownloadNotifications) {
        val manager = getSystemService(android.app.NotificationManager::class.java)
        notifications.progress.collect { manager.notify(DownloadNotifications.PROGRESS_ID, it) }
    }

    /**
     * Android 15 and later allow six hours a day in the background, and end an app that goes on.
     * The downloads carry on for as long as Android lets the process be.
     */
    override fun onTimeout(
        startId: Int,
        fgsType: Int,
    ) {
        following?.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        if (wakeLock.isHeld) wakeLock.release()
        super.onDestroy()
    }

    private companion object {
        const val LOG_TAG = "FetchDownloads"
        const val WAKE_LOCK_MS = 10 * 60 * 1_000L
    }
}
