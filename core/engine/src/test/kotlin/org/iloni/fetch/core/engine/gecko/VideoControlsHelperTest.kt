package org.iloni.fetch.core.engine.gecko

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.engine.PageVideo
import org.iloni.fetch.core.engine.VideoCommand
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

@RunWith(AndroidJUnit4::class)
class VideoControlsHelperTest {
    /** Answers at once, but for installs while [holdsInstall]. */
    private class FakeExtension(
        private val isLeft: Boolean = false,
    ) : OptionalExtension {
        val asked = mutableListOf<String>()
        val delegates = mutableMapOf<GeckoSession, WebExtension.MessageDelegate>()
        var holdsInstall = false
        var finishInstall: () -> Unit = {}

        override fun find(onDone: (Boolean) -> Unit) {
            asked += "find"
            onDone(isLeft)
        }

        override fun install(onDone: (Boolean) -> Unit) {
            asked += "install"
            if (holdsInstall) finishInstall = { onDone(true) } else onDone(true)
        }

        override fun uninstall(onDone: () -> Unit) {
            asked += "uninstall"
            onDone()
        }

        override fun listen(
            session: GeckoSession,
            delegate: WebExtension.MessageDelegate?,
        ) {
            if (delegate == null) delegates -= session else delegates[session] = delegate
        }
    }

    private class FakePort : WebExtension.Port() {
        val told = mutableListOf<String>()
        lateinit var page: WebExtension.PortDelegate

        override fun postMessage(message: JSONObject) {
            told += "${message["type"]} ${message.opt("value")}"
        }

        override fun setDelegate(delegate: WebExtension.PortDelegate?) {
            if (delegate != null) page = delegate
        }

        fun say(message: Any) = page.onPortMessage(message, this)
    }

    private val session = GeckoSession()
    private val videos = mutableListOf<PageVideo?>()

    private fun helper(extension: FakeExtension) =
        VideoControlsHelper(extension, clock = { NOW }).also { helper -> helper.attach(session) { videos += it } }

    private fun FakeExtension.frame() = FakePort().also { delegates.getValue(session).onConnect(it) }

    private fun video(vararg changes: Pair<String, Any>): JSONObject {
        val video =
            JSONObject()
                .put("position", 12.5)
                .put("duration", 60.0)
                .put("isLive", false)
                .put("seekStart", 0)
                .put("seekEnd", 60.0)
                .put("speed", 1.5)
                .put("isPlaying", true)
                .put("isWaiting", false)
                .put("width", 1920)
                .put("height", 1080)
        changes.forEach { (name, value) -> video.put(name, value) }
        return JSONObject().put("video", video)
    }

    @Test
    fun theExtensionIsThereOnlyWhileControlsAreWanted() {
        val extension = FakeExtension(isLeft = true)
        val helper = helper(extension)
        helper.set(false)
        assertEquals("one left by an earlier run goes", listOf("find", "uninstall"), extension.asked)
        helper.set(true)
        helper.set(true)
        helper.set(false)
        assertEquals(listOf("find", "uninstall", "install", "uninstall"), extension.asked)
    }

    @Test
    fun aChangeOfMindDuringTheInstallCounts() {
        val extension = FakeExtension().apply { holdsInstall = true }
        val helper = helper(extension)
        helper.set(true)
        helper.set(false)
        extension.finishInstall()
        assertEquals(listOf("install", "uninstall"), extension.asked)
    }

    @Test
    fun aFramesVideoIsToldOfUntilItLeavesFullscreen() {
        val extension = FakeExtension()
        helper(extension).set(true)
        val frame = extension.frame()
        frame.say(video())
        assertEquals(
            PageVideo(
                position = 12_500,
                duration = 60_000,
                seekable = 0L..60_000L,
                speed = 1.5f,
                isPlaying = true,
                width = 1920,
                height = 1080,
                toldAt = NOW,
            ),
            videos.single(),
        )
        frame.page.onDisconnect(frame)
        assertNull(videos.last())
    }

    @Test
    fun commandsGoToTheFrameWithTheVideo() {
        val extension = FakeExtension()
        val helper = helper(extension)
        helper.set(true)
        val empty = extension.frame()
        helper.send(session, VideoCommand.Play)
        val frame = extension.frame()
        frame.say(video())
        empty.say(JSONObject().put("video", JSONObject.NULL))
        empty.page.onDisconnect(empty)
        assertEquals("a frame without one takes nobody's away", 1, videos.size)
        listOf(
            VideoCommand.Play,
            VideoCommand.Pause,
            VideoCommand.Seek(30_500),
            VideoCommand.Skip(-10_000),
            VideoCommand.SetSpeed(1.25f),
            VideoCommand.Cover(true),
        ).forEach { helper.send(session, it) }
        assertTrue(empty.told.isEmpty())
        assertEquals(
            listOf("play null", "pause null", "seek 30.5", "skip -10.0", "speed 1.25", "cover true"),
            frame.told,
        )
    }

    @Test
    fun turnedOffOrClosedNothingIsLeft() {
        val extension = FakeExtension()
        val helper = helper(extension)
        helper.set(true)
        extension.frame().say(video())
        helper.set(false)
        assertNull(videos.last())
        helper.set(true)
        helper.detach(session)
        assertTrue(extension.delegates.isEmpty())
    }

    @Test
    fun aPagesWordIsCheckedBeforeItIsTaken() {
        for (nonsense in listOf(null, "a string", JSONObject(), video("position" to -1), video("position" to "x"))) {
            assertNull("$nonsense", reportedVideo(nonsense, NOW))
        }
        val odd =
            reportedVideo(
                video(
                    "duration" to 1e300,
                    "seekStart" to 50,
                    "seekEnd" to 40,
                    "speed" to -3,
                    "width" to -5,
                    "height" to 1e9,
                ),
                NOW,
            )!!
        assertNull(odd.duration)
        assertFalse(odd.canSeek)
        assertEquals(1f, odd.speed)
        assertEquals(0, odd.width)
        assertEquals(1 shl 16, odd.height)
        val live = reportedVideo(video("isLive" to true), NOW)!!
        assertNull("a stream has no length, whatever it says", live.duration)
        assertTrue("though it may go back", live.canSeek)
    }

    @Test
    fun thePositionGoesOnWhileItPlaysAndNoFurtherThanTheEnd() {
        val video = PageVideo(position = 10_000, duration = 14_000, speed = 2f, isPlaying = true, toldAt = NOW)
        assertEquals(12_000, video.positionAt(NOW + 1_000))
        assertEquals(14_000, video.positionAt(NOW + 60_000))
        assertEquals(10_000, video.positionAt(NOW - 5))
        assertEquals(10_000, video.copy(isWaiting = true).positionAt(NOW + 1_000))
        assertEquals(10_000, video.copy(isPlaying = false).positionAt(NOW + 1_000))
    }

    @Test
    fun thePackagedExtensionIsTheOneAskedFor() {
        val assets = ApplicationProvider.getApplicationContext<android.content.Context>().assets
        val folder = VideoControlsHelper.LOCATION.removePrefix("resource://android/assets/")
        val manifest = JSONObject(assets.open(folder + "manifest.json").bufferedReader().readText())
        assertEquals(
            VideoControlsHelper.ID,
            manifest.getJSONObject("browser_specific_settings").getJSONObject("gecko").getString("id"),
        )
        val script = assets.open(folder + "video.js").bufferedReader().readText()
        assertTrue(script.contains("\"${VideoControlsHelper.NATIVE_APP}\""))
    }

    private companion object {
        const val NOW = 1_000_000L
    }
}
