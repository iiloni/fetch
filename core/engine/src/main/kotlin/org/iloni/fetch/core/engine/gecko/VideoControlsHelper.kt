package org.iloni.fetch.core.engine.gecko

import android.os.SystemClock
import org.iloni.fetch.core.engine.PageVideo
import org.iloni.fetch.core.engine.VideoCommand
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

/**
 * Tells of the video that has the whole screen, and passes on what the user asks of it, through Fetch's built-in helper
 * (`assets/extensions/videocontrols`). GeckoView's media session has no way to change a video's speed, knows where it is
 * only if the page says so, and hears nothing of a video without sound (ADR 0001).
 *
 * The frame with the video connects over a port as it goes fullscreen, which closes as that ends. The helper is installed
 * only while Fetch's controls are [wanted][set]. Methods run on the main thread.
 */
internal class VideoControlsHelper(
    private val extension: OptionalExtension,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    constructor(runtime: GeckoRuntime) : this(BuiltInExtension(runtime, ID, LOCATION, NATIVE_APP, LOG_TAG))

    private var wanted = false

    /** Null until known: Gecko keeps extensions, so one can be left by a run that ended before removing it. */
    private var isInstalled: Boolean? = null
    private var isChanging = false
    private val sessions = mutableMapOf<GeckoSession, SessionVideo>()

    /** Whether videos are to be told of, in pages open by now too. */
    fun set(enabled: Boolean) {
        if (enabled == wanted && isInstalled != null) return
        wanted = enabled
        settle()
    }

    /** Tells [onVideo] of the fullscreen video in [session] from now on, and null once there is none. */
    fun attach(
        session: GeckoSession,
        onVideo: (PageVideo?) -> Unit,
    ) {
        val added = SessionVideo(onVideo)
        sessions[session] = added
        if (isInstalled == true) extension.listen(session, added)
    }

    /** Does nothing if [session] has no such video. */
    fun send(
        session: GeckoSession,
        command: VideoCommand,
    ) {
        sessions[session]?.send(command)
    }

    fun detach(session: GeckoSession) {
        if (sessions.remove(session) != null && isInstalled == true) extension.listen(session, null)
    }

    /** Installs the helper or removes it, one after the other however quickly the setting changes. */
    private fun settle() {
        val needed = wanted
        if (isChanging || needed == isInstalled) return
        isChanging = true
        if (needed) {
            extension.install { installed ->
                isChanging = false
                isInstalled = installed
                // One that failed is tried again with the next change; videos keep the site's controls meanwhile.
                if (!installed) return@install
                sessions.forEach { (session, delegate) -> extension.listen(session, delegate) }
                settle()
            }
        } else if (isInstalled == null) {
            extension.find { found ->
                isChanging = false
                // Wanted by now, it is installed as ever, which also brings it up to date.
                isInstalled = found && !wanted
                settle()
            }
        } else {
            extension.uninstall {
                isChanging = false
                isInstalled = false
                sessions.values.forEach { it.forget() }
                settle()
            }
        }
    }

    /** The frames of one session that have gone fullscreen. The last of them to say so has the video. */
    private inner class SessionVideo(
        private val onVideo: (PageVideo?) -> Unit,
    ) : WebExtension.MessageDelegate,
        WebExtension.PortDelegate {
        private val ports = mutableSetOf<WebExtension.Port>()
        private var current: WebExtension.Port? = null

        override fun onConnect(port: WebExtension.Port) {
            port.setDelegate(this)
            ports += port
        }

        override fun onDisconnect(port: WebExtension.Port) {
            ports -= port
            if (port === current) drop()
        }

        override fun onPortMessage(
            message: Any,
            port: WebExtension.Port,
        ) {
            if (port !in ports) return
            val video = reportedVideo(message, clock())
            if (video != null) {
                current = port
                onVideo(video)
            } else if (port === current) {
                drop()
            }
        }

        fun send(command: VideoCommand) {
            current?.postMessage(command.toMessage())
        }

        fun forget() {
            ports.clear()
            if (current != null) drop()
        }

        private fun drop() {
            current = null
            onVideo(null)
        }
    }

    internal companion object {
        const val ID = "videocontrols@fetch.iloni.org"
        const val LOCATION = "resource://android/assets/extensions/videocontrols/"
        const val NATIVE_APP = "org.iloni.fetch.videocontrols"
        private const val LOG_TAG = "FetchVideoControls"
    }
}

/** What video.js is told, whose times are in seconds. */
internal fun VideoCommand.toMessage(): JSONObject {
    val (type, value) =
        when (this) {
            VideoCommand.Play -> "play" to null
            VideoCommand.Pause -> "pause" to null
            is VideoCommand.Seek -> "seek" to to / MS
            is VideoCommand.Skip -> "skip" to by / MS
            is VideoCommand.SetSpeed -> "speed" to speed.toDouble()
            is VideoCommand.Cover -> "cover" to covered
        }
    return JSONObject().put("type", type).put("value", value)
}

/** What video.js said at [now], or null when it has no video or makes no sense: a page's process may say anything. */
internal fun reportedVideo(
    message: Any?,
    now: Long,
): PageVideo? {
    val video = (message as? JSONObject)?.optJSONObject("video") ?: return null

    fun time(name: String): Long? =
        video.optDouble(name).takeIf { it.isFinite() && it in 0.0..MAX_TIME_S }?.let { (it * MS).toLong() }
    val position = time("position") ?: return null
    val seekable = (time("seekStart") ?: 0)..(time("seekEnd") ?: 0)
    val isLive = video.optBoolean("isLive")
    return PageVideo(
        position = position,
        duration = time("duration")?.takeIf { it > 0 && !isLive },
        isLive = isLive,
        seekable = if (seekable.isEmpty()) LongRange.EMPTY else seekable,
        speed = video.optDouble("speed").toFloat().takeIf { it.isFinite() && it in 0f..MAX_SPEED } ?: 1f,
        isPlaying = video.optBoolean("isPlaying"),
        isWaiting = video.optBoolean("isWaiting"),
        width = video.optInt("width").coerceIn(0, MAX_SIZE),
        height = video.optInt("height").coerceIn(0, MAX_SIZE),
        toldAt = now,
    )
}

private const val MS = 1_000.0

/** Live streams can count from any time, such as 1970. */
private const val MAX_TIME_S = 1e11
private const val MAX_SPEED = 16f
private const val MAX_SIZE = 1 shl 16
