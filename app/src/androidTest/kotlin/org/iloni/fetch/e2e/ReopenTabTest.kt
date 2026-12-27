package org.iloni.fetch.e2e

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Color
import android.media.audiofx.Visualizer
import androidx.annotation.StringRes
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import org.iloni.fetch.R
import org.iloni.fetch.core.engine.EngineSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** A tab the user closed, brought back: only the real engine shows whether its page is as it was. */
@RunWith(AndroidJUnit4::class)
class ReopenTabTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    /** Android's "Time to take action", which the offer has to keep to; also for an emulator that takes its time. */
    @Before
    fun askForTime() = setTimeToAct(60_000)

    @After
    fun askForNone() = setTimeToAct(0)

    private fun setTimeToAct(millis: Int) {
        device.executeShellCommand("settings put secure accessibility_interactive_ui_timeout_ms $millis")
    }

    @Test
    fun aScrolledPageWithHistoryComesBackAsItWas() {
        fetch.open(site.page("/other", "Other", "Other page", style = "body { background: #2850C8 }"))
        fetch.open(site.page("/first", "First", "First page"))
        val second = site.page("/second", "Second", TALL, style = "body { height: 12000px; background: #1E8C50 }")
        fetch.goTo(site, second)
        fetch.tapPage(0.5f, 0.35f)
        fetch.await("the page counted a tap") { fetch.page.title == "1" }
        val at = scrollDown()
        val session = fetch.session

        closeTab()
        fetch.await("the other tab is showing") { fetch.page.title == "Other" }
        fetch.awaitPageShows(BLUE)

        fetch.tap(fetch.described(R.string.bar_reopen_tab_named, "1"))
        fetch.awaitPage(second)
        fetch.awaitPageShows(GREEN)
        assertSame("the very same page", session, fetch.session)
        assertTrue("where it was: $at, $scrollY", abs(scrollY - at) <= 2)
        fetch.tapPage(0.5f, 0.35f)
        fetch.await("the page counted on") { fetch.page.title == "2" }
        assertEquals("it never loaded again", 1, site.requestsFor("/second").size)

        fetch.goBack()
        fetch.await("its history is there") { fetch.page.title == "First" }
    }

    @Test
    fun heldThePillBringsItBackInAWindow() {
        val at = openAndCloseScrolled()
        val session = closedSession
        chooseHeld(R.string.floating_window)
        fetch.await("it floats over the other page") { shows(0.2f, GREEN) && shows(0.75f, BLUE) }
        assertSame("the very same page", session, browser.floatingSession.value)
        assertLiveAt(at, checkNotNull(session))
    }

    @Test
    fun andInSplitView() {
        val at = openAndCloseScrolled()
        val session = closedSession
        chooseHeld(R.string.split_menu)
        fetch.await("it is below the other page") { shows(0.2f, BLUE) && shows(0.65f, GREEN) }
        assertSame("the very same page", session, fetch.session)
        assertLiveAt(at, checkNotNull(session), y = 0.65f)
    }

    private val browser get() = fetch.container.browser
    private var closedSession: EngineSession? = null

    /** A green page with history, tapped once and scrolled, closed over a blue one. Returns where it was. */
    private fun openAndCloseScrolled(): Int {
        fetch.open(site.page("/other", "Other", "Other page", style = "body { background: #2850C8 }"))
        fetch.open(site.page("/first", "First", "First page"))
        fetch.goTo(site, site.page("/second", "Second", TALL, style = "body { height: 12000px; background: #1E8C50 }"))
        fetch.tapPage(0.5f, 0.35f)
        fetch.await("the page counted a tap") { fetch.page.title == "1" }
        val at = scrollDown()
        closedSession = fetch.session
        closeTab()
        fetch.await("the other tab is showing") { fetch.page.title == "Other" }
        fetch.awaitPageShows(BLUE)
        return at
    }

    /** Holds the pill and chooses [label]. The page on screen stays in sight all the while. */
    private fun chooseHeld(
        @StringRes label: Int,
    ) {
        val choice = fetch.labelled(label)
        fetch.atRest(fetch.described(R.string.bar_reopen_tab_named, "1")).let {
            fetch.holdPage(it.exactCenterX() / fetch.width, it.exactCenterY() / fetch.height, choice)
        }
        fetch.alwaysShows("the other page is in sight", {
            fetch.tap(choice)
            fetch.await("the tab is back") { browser.tabs.value.tabs.size == 2 }
            fetch.staysTrue("and in its place", 1_000) { browser.tabs.value.run { floating != null || split != null } }
        }) { screen -> screen.shows(0.2f, BLUE) || screen.shows(0.75f, BLUE) }
    }

    private fun assertLiveAt(
        at: Int,
        session: EngineSession,
        y: Float = 0.2f,
    ) {
        fetch.await("it is where it was: $at, ${session.scroll.value.scrollY}") {
            abs(session.scroll.value.scrollY - at) <= 2
        }
        fetch.tapPage(0.5f, y)
        fetch.await("the page counted on") { fetch.page.title == "2" }
        assertEquals("it never loaded again", 1, site.requestsFor("/second").size)
        fetch.goBack()
        fetch.await("its history is there") { session.state.value.title == "First" }
    }

    private fun shows(
        y: Float,
        color: Int,
    ) = fetch.screenshot().copy(Bitmap.Config.ARGB_8888, false).shows(y, color)

    /** Whether the middle of the screen, [y] of the way down, is in [color]. */
    private fun Bitmap.shows(
        y: Float,
        color: Int,
    ): Boolean {
        val there = getPixel(width / 2, (height * y).toInt())
        return listOf<(Int) -> Int>(Color::red, Color::green, Color::blue).all { abs(it(there) - it(color)) <= 8 }
    }

    @Test
    fun theMenuBringsItBackAfterFetchWasLeft() {
        fetch.open(site.page("/other", "Other", "Other page", style = "body { background: #2850C8 }"))
        fetch.open(site.page("/first", "First", "First page"))
        val second =
            site.page("/second", "Second", "<p>Second</p>", style = "body { height: 12000px; background: #1E8C50 }")
        fetch.goTo(site, second)
        val at = scrollDown()
        val session = fetch.session

        closeTab()
        fetch.await("the other tab is showing") { fetch.page.title == "Other" }
        fetch.leave()
        // Out of sight, it is not stopped yet, and coming back sooner finds the tab still offered.
        fetch.await("the tab is no longer offered") { fetch.container.browser.reopenOffer.value == null }
        fetch.comeBack()
        fetch.awaitPageShows(BLUE)

        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.describedFrom(R.string.menu_reopen_tab))
        fetch.awaitPage(second)
        fetch.awaitPageShows(GREEN)
        assertNotSame("rebuilt from its state", session, fetch.session)
        fetch.await("it is where it was: $at") { abs(scrollY - at) <= 2 }
        fetch.goBack()
        fetch.await("its history is there") { fetch.page.title == "First" }
    }

    @Test
    fun aPageWithMediaIsSilentAtOnceAndComesBackWhereItWas() {
        serveSound(seconds = 20)
        fetch.open(site.page("/other", "Other", "Other page"))
        val url = site.page("/", "Player", player("onclick = () => sound.play();"), style = PLAYER_STYLE)
        fetch.open(url)
        val at = scrollDown()
        fetch.tapPage(0.5f, 0.35f)
        fetch.await("the page plays") { fetch.page.media.isPlaying && beats > 0 }
        val session = fetch.session

        closeTab()
        fetch.await("the other tab is showing") { fetch.page.title == "Other" }
        assertSilent()

        fetch.tap(fetch.described(R.string.bar_reopen_tab_named, "Player"))
        fetch.awaitPage(url)
        assertNotSame("rebuilt from its state", session, fetch.session)
        fetch.await("it is where it was: $at") { abs(scrollY - at) <= 2 }
    }

    @Test
    fun soundTheMediaControlsDoNotKnowIsPausedUntilThePageIsBack() {
        // Too short for the engine to report it, so the page stays open.
        serveSound(seconds = 1)
        fetch.open(site.page("/other", "Other", "Other page"))
        val url = site.page("/", "Player", player("onclick = () => { sound.loop = true; sound.play() };"))
        fetch.open(url)
        val session = fetch.session
        fetch.tapPage(0.5f, 0.35f)
        fetch.await("the page plays") { beats > 0 }

        closeTab()
        fetch.await("the other tab is showing") { fetch.page.title == "Other" }
        assertSilent()

        val before = beats
        fetch.tap(fetch.described(R.string.bar_reopen_tab_named, "Player"))
        fetch.awaitPage(url)
        fetch.await("the page plays on") { beats > before + 1 }
        assertSame("the very same page", session, fetch.session)
    }

    @Test
    fun webAudioIsMutedUntilThePageIsBack() {
        fetch.open(site.page("/other", "Other", "Other page"))
        val script =
            "onclick = () => { const audio = new AudioContext(), tone = audio.createOscillator(); " +
                "tone.connect(audio.destination); tone.start() }"
        val url = site.page("/", "Synth", "<p>Synth</p><script>$script</script>")
        fetch.open(url)
        val session = fetch.session
        listening { peak ->
            fetch.tapPage(0.5f, 0.35f)
            fetch.await("the page is heard") { peak() > HEARD_MB }

            closeTab()
            fetch.await("the other tab is showing") { fetch.page.title == "Other" }
            fetch.await("it is silent") { peak() < HEARD_MB }
            fetch.staysTrue("it stays silent", durationMs = 2_000) { peak() < HEARD_MB }

            fetch.tap(fetch.described(R.string.bar_reopen_tab_named, "Synth"))
            fetch.awaitPage(url)
            assertSame("the very same page", session, fetch.session)
            fetch.await("the page is heard again") { peak() > HEARD_MB }
        }
    }

    /**
     * Measures the peak, in millibels, of all that Android plays: a page cannot tell that it is muted. Taps make
     * no sound meanwhile, as Android's click for one on a control would pass for the page.
     */
    private fun listening(block: (peak: () -> Int) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(
            instrumentation.targetContext.packageName,
            Manifest.permission.RECORD_AUDIO,
        )
        val output = Visualizer(0)
        setTouchSounds(false)
        try {
            output.measurementMode = Visualizer.MEASUREMENT_MODE_PEAK_RMS
            output.enabled = true
            val measured = Visualizer.MeasurementPeakRms()
            block {
                check(output.getMeasurementPeakRms(measured) == Visualizer.SUCCESS) { "Android did not measure" }
                measured.mPeak
            }
        } finally {
            output.release()
            setTouchSounds(true)
        }
    }

    private fun setTouchSounds(on: Boolean) {
        device.executeShellCommand("settings put system sound_effects_enabled ${if (on) 1 else 0}")
    }

    private fun closeTab() {
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.described(R.string.menu_close_tab))
    }

    private val scrollY get() =
        fetch.session
            ?.scroll
            ?.value
            ?.scrollY ?: 0

    /** Scrolls down the page, then back a little for the whole bar. Returns where the page came to rest. */
    private fun scrollDown(): Int {
        fetch.dragPage(from = 0.6f, to = 0.2f)
        fetch.await("the page is scrolled") { scrollY > 150 }
        fetch.dragPage(from = 0.3f, to = 0.4f)
        fetch.awaitShown(fetch.described(R.string.bar_menu))
        var last = -1
        fetch.await("the page is at rest") { scrollY.let { at -> (at == last).also { last = at } } }
        assertTrue("still scrolled: $last", last > 50)
        return last
    }

    /** How often the page has said that its sound went on. */
    private val beats get() = site.requestsFor("/beat").size

    private fun assertSilent() {
        // Those already on their way.
        Thread.sleep(1_000)
        val heard = beats
        Thread.sleep(2_000)
        assertEquals("nothing plays on", heard, beats)
    }

    private fun serveSound(seconds: Int) {
        site.serve("/beat") { FixtureSite.Response(status = "204 No Content") }
        site.serve("/sound.wav") {
            FixtureSite.Response(type = "audio/wav", body = tone(seconds))
        }
    }

    private fun player(script: String) =
        "<p>Player</p><audio id=sound src=/sound.wav></audio><script>" +
            "let last = 0; sound.ontimeupdate = () => { if (sound.currentTime !== last) " +
            "{ last = sound.currentTime; fetch('/beat?' + Math.random()) } }; $script</script>"

    /** A quiet tone as a WAV file: 16-bit mono at 8 kHz. */
    private fun tone(seconds: Int): ByteArray {
        val samples = SAMPLE_RATE * seconds
        val file = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        file.put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVEfmt ".toByteArray())
        file
            .putInt(16)
            .putShort(1)
            .putShort(1)
            .putInt(SAMPLE_RATE)
            .putInt(SAMPLE_RATE * 2)
        file
            .putShort(2)
            .putShort(16)
            .put("data".toByteArray())
            .putInt(samples * 2)
        repeat(samples) { file.putShort((sin(2 * PI * 440 * it / SAMPLE_RATE) * 3_000).toInt().toShort()) }
        return file.array()
    }

    private companion object {
        val GREEN = Color.rgb(0x1E, 0x8C, 0x50)
        val BLUE = Color.rgb(0x28, 0x50, 0xC8)
        const val SAMPLE_RATE = 8_000

        /** Far above silence, which is -9600, and far below a full-scale tone. */
        const val HEARD_MB = -5_000
        const val PLAYER_STYLE = "body { height: 12000px; background: #1E8C50 }"

        /** Something only this copy of the page knows. */
        const val TALL =
            "<p>Tap</p><script>let taps = 0; onclick = () => { document.title = ++taps }</script>"
    }
}
