package org.iloni.fetch.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.iloni.fetch.media.MediaPlaybackService
import org.iloni.fetch.media.MediaSessionBridge
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * A page's audio with Fetch out of sight. Android never freezes an app under test, so what is checked is what keeps
 * it from freezing one: the foreground service, for as long as it is needed.
 */
@RunWith(AndroidJUnit4::class)
class BackgroundAudioTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    @Test
    fun audioGoesOnToTheNextTrackOutOfSightUntilItIsStopped() {
        site.serve("/beat/first") { FixtureSite.Response(status = "204 No Content") }
        site.serve("/beat/second") { FixtureSite.Response(status = "204 No Content") }
        site.serve("/first.wav") { FixtureSite.Response(type = "audio/wav", body = tone(seconds = 12)) }
        site.serve("/second.wav") { FixtureSite.Response(type = "audio/wav", body = tone(seconds = 120)) }
        val script =
            "let track = 'first', last = 0; onclick = () => sound.play();" +
                "sound.ontimeupdate = () => { if (sound.currentTime !== last) " +
                "{ last = sound.currentTime; fetch('/beat/' + track) } };" +
                "sound.onended = () => setTimeout(() => " +
                "{ track = 'second'; sound.src = '/second.wav'; sound.play() }, 2000)"
        fetch.open(
            site.page("/", "Player", "<p>Player</p><audio id=sound src=/first.wav></audio><script>$script</script>"),
        )
        fetch.tapPage(0.5f, 0.35f)
        fetch.await("the first track plays") { beats("first") > 0 }
        fetch.await("the service is up") { isInForeground() }

        fetch.leave()
        fetch.await("the second track plays") { beats("second") > 0 }
        val before = beats("second")
        fetch.await("it goes on") { beats("second") > before + 5 }
        fetch.await("the service is still up") { isInForeground() }

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            fetch.container.media.handle(MediaSessionBridge.ACTION_STOP)
        }
        fetch.await("the service has ended") { !isInForeground() }
    }

    private fun beats(track: String) = site.requestsFor("/beat/$track").size

    private fun isInForeground() =
        fetch
            .shell("dumpsys activity services ${MediaPlaybackService::class.java.name}")
            .contains("isForeground=true")

    /** A quiet tone as a WAV file: 16-bit mono at 8 kHz. */
    private fun tone(seconds: Int): ByteArray {
        val samples = SAMPLE_RATE * seconds
        val file = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        file.put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVEfmt ".toByteArray())
        file.putInt(16).putShort(1).putShort(1)
        file.putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2)
        file.putShort(2).putShort(16)
        file.put("data".toByteArray()).putInt(samples * 2)
        repeat(samples) { file.putShort((sin(2 * PI * 440 * it / SAMPLE_RATE) * 3_000).toInt().toShort()) }
        return file.array()
    }

    private companion object {
        const val SAMPLE_RATE = 8_000
    }
}
