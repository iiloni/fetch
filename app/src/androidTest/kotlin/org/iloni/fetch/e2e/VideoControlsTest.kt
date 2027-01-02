package org.iloni.fetch.e2e

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.iloni.fetch.R
import org.iloni.fetch.core.engine.PageVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Fetch's controls over a fullscreen video, with the real engine's video, style sheets and fullscreen. The video is green
 * and without sound, which the engine's media session hears nothing of. The site's own control is a red band over it.
 */
@RunWith(AndroidJUnit4::class)
class VideoControlsTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val video: PageVideo? get() = fetch.session?.video?.value

    private fun serveVideo() {
        val clip =
            instrumentation.context.assets
                .open("green.webm")
                .use { it.readBytes() }
        site.serve("/green.webm") { request ->
            val range = request.headers["range"]?.substringAfter("bytes=")?.split('-')
            val from = range?.first()?.toIntOrNull() ?: 0
            val to = range?.getOrNull(1)?.toIntOrNull()?.coerceAtMost(clip.lastIndex) ?: clip.lastIndex
            FixtureSite.Response(
                status = if (range == null) "200 OK" else "206 Partial Content",
                type = "video/webm",
                headers =
                    mapOf("Accept-Ranges" to "bytes") +
                        if (range == null) emptyMap() else mapOf("Content-Range" to "bytes $from-$to/${clip.size}"),
                body = clip.copyOfRange(from, to + 1),
            )
        }
    }

    /** A player that goes fullscreen with a tap anywhere on it. */
    private fun player(path: String): String {
        serveVideo()
        return site.page(
            path,
            "Player",
            """
            <div id="player"><video src="/green.webm" muted autoplay loop></video><div id="band"></div></div>
            <script>player.onclick = () => { if (!document.fullscreenElement) player.requestFullscreen() }</script>
            """.trimIndent(),
            style =
                "#player { position: fixed; inset: 0; background: #00a000 } " +
                    "video { width: 100%; height: 100%; object-fit: cover } " +
                    "#band { position: absolute; left: 0; right: 0; top: 15%; height: 10%; background: #f00; visibility: visible }",
        )
    }

    private fun enterFullscreen(url: String) {
        fetch.open(url)
        fetch.tapPage(0.5f, 0.5f)
        fetch.await("the video has the whole screen") { fetch.page.isFullScreen && video?.isPlaying == true }
    }

    /** Whether the site's band shows, dimmed by Fetch's controls or not. */
    private fun showsBand(): Boolean {
        val screen = fetch.screenshot().copy(Bitmap.Config.ARGB_8888, false)
        val at = screen.getPixel(screen.width / 4, screen.height / 5)
        return Color.red(at) > RED_AT_LEAST
    }

    private fun takeControls() {
        tapControl(R.string.video_controls_open)
    }

    /** Taps the control described as [id]. They go by themselves, and a tap on the video brings them back, or puts them away. */
    private fun tapControl(
        id: Int,
        vararg arguments: Any,
    ) {
        val control = fetch.described(id, *arguments)
        fetch.await("\"${fetch.string(id, *arguments)}\" is there") {
            if (!fetch.shows(control)) {
                fetch.tapPage(0.5f, 0.05f)
                runCatching { fetch.await("it comes up", COMES_UP_MS) { fetch.shows(control) } }
            }
            fetch.shows(control)
        }
        fetch.tap(control)
    }

    @Test
    fun anEmbeddedPlayersVideoDoesWhatFetchsControlsSay() {
        player("/player")
        enterFullscreen(
            site.page(
                "/",
                "Embeds",
                "<iframe src='/player' allowfullscreen style='position: fixed; inset: 0; width: 100%; height: 100%; border: 0'></iframe>",
            ),
        )
        assertEquals(120_000.0, checkNotNull(video?.duration).toDouble(), 1_000.0)
        fetch.await("the site's control shows") { showsBand() }

        takeControls()
        tapControl(R.string.media_pause)
        fetch.await("the video is paused") { video?.isPlaying == false }
        // Paused, they stay.
        fetch.await("the site's control is out of sight") { !showsBand() }
        val before = checkNotNull(video).position
        tapControl(R.string.video_forward, 10)
        fetch.await("the video is 10 seconds on") { checkNotNull(video).position - before in 9_000L..11_000L }
        tapControl(R.string.video_speed, "1×")
        tapControl(R.string.video_speed, "2×")
        fetch.await("the video is twice as fast") { video?.speed == 2f }
        tapControl(R.string.video_controls_site)
        fetch.await("the site's control is back") { showsBand() }

        takeControls()
        tapControl(R.string.video_leave)
        fetch.await("the page is back") { !fetch.page.isFullScreen && video == null }
    }

    @Test
    fun inPictureInPictureOnlyTheVideoShows() {
        enterFullscreen(player("/"))
        takeControls()
        tapControl(R.string.video_picture_in_picture)
        fetch.await("Fetch is in its small window") { activity()?.isInPictureInPictureMode == true }
        fetch.await("none of the controls are in it") {
            !fetch.shows(fetch.described(R.string.media_pause)) && !fetch.shows(fetch.described(R.string.video_leave))
        }
        assertTrue("it plays on", video?.isPlaying == true)
        fetch.comeBack()
        fetch.await("Fetch has the screen again") { activity()?.isInPictureInPictureMode == false }
        tapControl(R.string.media_pause)
        fetch.await("the video is paused") { video?.isPlaying == false }
    }

    @Test
    fun theControlsStayInUseAsThePhoneUnfolds() {
        enterFullscreen(player("/"))
        takeControls()
        tapControl(R.string.media_pause)
        fetch.await("the video is paused") { video?.isPlaying == false }
        try {
            fetch.resizeDisplay(UNFOLDED_WIDTH, UNFOLDED_HEIGHT, DENSITY)
            fetch.awaitShown(fetch.described(R.string.media_play))
            fetch.await("the site's control stays out of sight") { !showsBand() }
            tapControl(R.string.media_play)
            fetch.await("the video plays") { video?.isPlaying == true }
            assertTrue(fetch.page.isFullScreen)
        } finally {
            fetch.shell("wm size reset")
            fetch.shell("wm density reset")
        }
    }

    private fun activity(): Activity? {
        var found: Activity? = null
        instrumentation.runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            found = listOf(Stage.RESUMED, Stage.PAUSED).flatMap { monitor.getActivitiesInStage(it) }.firstOrNull()
        }
        return found
    }

    private companion object {
        /** Pure red is about 100 under the dimmed screen, and the green video close to none. */
        const val RED_AT_LEAST = 70
        const val COMES_UP_MS = 2_000L
        const val UNFOLDED_WIDTH = 2076
        const val UNFOLDED_HEIGHT = 2152
        const val DENSITY = 390
    }
}
