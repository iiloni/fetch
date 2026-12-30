package org.iloni.fetch.e2e

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.BySelector
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.SwipeDown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** The page itself: drawn on the glass, scrolled, pulled and carried across a fold. */
@RunWith(AndroidJUnit4::class)
class PageTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    @Test
    fun aPageIsDrawnAndStillIsAfterComingBackToTheApp() {
        val url = site.page("/", "Colors", TAP_FOR_BLUE, style = "body { background: #1E8C50 }")

        fetch.open(url)
        fetch.awaitPageShows(GREEN)

        fetch.leave()
        fetch.comeBack()
        fetch.awaitPage(url)
        fetch.awaitPageShows(GREEN)
        // Untouched: a touch makes the engine draw again, which would hide a surface gone black.
        fetch.staysTrue("the page is drawn after coming back", durationMs = 1_500) { fetch.pageShows(GREEN) }

        // The live page rather than a picture of it.
        fetch.tapPage(0.5f, 0.35f)
        fetch.awaitPageShows(BLUE)
        assertEquals("the page never loaded again", 1, site.requestsFor("/").size)
    }

    @Test
    fun scrollingDownCollapsesTheBarAndScrollingUpBringsItBack() {
        fetch.open(site.page("/", "Long", "<p>Top</p>", style = "body { height: 12000px; background: #1E8C50 }"))
        val menu = fetch.described(R.string.bar_menu)
        fetch.awaitShown(menu)

        fetch.dragPage(from = 0.55f, to = 0.2f)
        fetch.await("the bar is collapsed") { !fetch.shows(menu) }
        fetch.awaitPageShows(GREEN)

        fetch.dragPage(from = 0.2f, to = 0.55f)
        fetch.awaitShown(menu)
    }

    @Test
    fun theButtonTakesALongPageToItsTop() {
        // The second is some 160 screens long.
        for ((path, height) in listOf("/long" to 12_000, "/longer" to 150_000)) {
            val down = height * 2 / 3
            fetch.open(
                site.page(
                    path,
                    "Long",
                    // The first drag gets it far down, as many of them would.
                    "<p>Top</p><script>addEventListener('touchend', " +
                        "() => setTimeout(() => scrollTo(0, $down), 1000), { once: true })</script>",
                    style = "body { height: ${height}px; background: #1E8C50 }",
                ),
            )
            val button = fetch.described(R.string.bar_to_top)
            fetch.dragPage(from = 0.55f, to = 0.2f)
            fetch.await("the page is far down") { fetch.scrollY >= down }
            assertTrue("not on the way down", !fetch.shows(button))

            // Every little way back up brings it, with the bar.
            repeat(3) {
                fetch.dragPage(from = 0.4f, to = 0.5f)
                fetch.awaitShown(button)
                fetch.dragPage(from = 0.5f, to = 0.3f)
                fetch.await("the button goes with the bar") { !fetch.shows(button) }
            }
            fetch.dragPage(from = 0.4f, to = 0.5f)
            fetch.tap(button)
            fetch.await("the page is at its top") { fetch.scrollY == 0 }
            fetch.await("the button is gone") { !fetch.shows(button) }
            fetch.awaitShown(fetch.described(R.string.bar_menu))
            fetch.awaitPageShows(GREEN)

            assertEquals("the page never loaded again", 1, site.requestsFor(path).size)
            fetch.dragPage(from = 0.25f, to = 0.75f)
            fetch.await("a pull refreshes it from there") { site.requestsFor(path).size == 2 }
        }
    }

    @Test
    fun aPageThatScrollsItselfLeavesTheBarUntilTheUserDoes() {
        val menu = openAPageThatScrollsItself("/finger")
        fetch.dragPage(from = 0.55f, to = 0.2f)
        fetch.await("a finger collapses the bar") { !fetch.shows(menu) }
        fetch.dragPage(from = 0.2f, to = 0.55f)
        fetch.awaitShown(menu)
    }

    @Test
    fun theBarFollowsScrollingWithoutATouch() {
        val ways =
            listOf<Pair<String, (Boolean) -> Unit>>(
                // First, as a page opened over another one does not get the keyboard by itself.
                "key" to { down ->
                    fetch.shell("input keyevent ${if (down) "KEYCODE_PAGE_DOWN" else "KEYCODE_PAGE_UP"}")
                },
                "wheel" to { down -> fetch.wheelPage(if (down) 3 else -3) },
                "reader" to { down ->
                    fetch.scrollPageByAccessibility(
                        if (down) {
                            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                        } else {
                            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                        },
                    )
                },
            )
        fetch.withoutTouchMode {
            for ((way, scroll) in ways) {
                val menu = openAPageThatScrollsItself("/$way")
                scroll(true)
                fetch.await("the $way collapses the bar") { !fetch.shows(menu) }
                scroll(false)
                fetch.await("the $way brings the bar back") { fetch.shows(menu) }
            }
        }
    }

    /** Opens a page that goes down by itself well after it has loaded, and sees the bar stay. Returns what the full bar has. */
    private fun openAPageThatScrollsItself(path: String): BySelector {
        val menu = fetch.described(R.string.bar_menu)
        fetch.open(
            site.page(
                path,
                "Log",
                "<p>Top</p><script>onload = () => setTimeout(() => scrollTo(0, 900), 3000)</script>",
                style = "body { height: 12000px; background: #1E8C50 }",
            ),
        )
        fetch.awaitShown(menu)
        fetch.await("the page has scrolled itself") { fetch.scrollY >= 899 }
        fetch.staysTrue("the bar is as it was", durationMs = 1_500) { fetch.shows(menu) }
        return menu
    }

    /** The engine would have it as far down as the bar takes of the page, with white above it, until somebody touches it. */
    @Test
    fun aPageThatGoesToItsFootByItselfIsDrawnFromItsTop() {
        fetch.open(
            site.page(
                "/foot",
                "Foot",
                "<div>Top</div><script>onload = () => setTimeout(() => scrollTo(0, 1e6), 500)</script>",
                // Not the page's own background, which the engine also draws where the page is not.
                style = "div { height: 3000px; background: #1E8C50 }",
            ),
        )
        fetch.await("the page has scrolled itself") { fetch.scrollY > 0 }
        var since = SystemClock.uptimeMillis()
        fetch.await("it is drawn from its top, and stays so", 10_000) {
            val screen = fetch.screenshot()
            // Right under the status bar.
            if (screen.getPixel(screen.width / 2, fetch.px(200)) !=
                0xFF1E8C50.toInt()
            ) {
                since = SystemClock.uptimeMillis()
            }
            SystemClock.uptimeMillis() - since > 1_000
        }
    }

    /**
     * A slow frame keeps the main thread from giving the page its surface until the page has gone to its foot. Without a size
     * by then, the page ends a screen short of its foot, but not every time. That it had one is what tells (FET-227).
     * It has text there, as Fetch waits for a page to paint some.
     */
    @Test
    fun aPageThatGoesToItsFootBeforeItHasASurfaceEndsThere() {
        // Later than the engine's own start, in which it needs the main thread now and then.
        fetch.open(site.page("/first", "First", "<p>First</p>"))
        site.serve("/there") { FixtureSite.Response() }
        val url =
            site.page(
                "/foot",
                "Foot",
                "<div>Top</div><p>The end</p><script>onload = () => { scrollTo(0, 1e6); " +
                    "fetch('/there', { method: 'POST', body: String(innerHeight) }) }</script>",
                style = "div { height: 3000px }",
            )
        inASlowFrame(until = "/there") { fetch.container.browser.openFromApp(url) }
        fetch.awaitPage(url)
        val height =
            site
                .requestsFor("/there")
                .single()
                .body
                .toInt()
        assertTrue("the page had a size as it went to its foot: $height", height > 0)
        var since = SystemClock.uptimeMillis()
        // The display is about 910 high in the page's own pixels, and the page in sight a little less.
        fetch.await("the page rests at its foot", 10_000) {
            if (fetch.scrollY < 3_000 - 950) since = SystemClock.uptimeMillis()
            SystemClock.uptimeMillis() - since > 1_000
        }
    }

    /**
     * The engine can have a page ready before the screen shows it. The page then has to have the size already that it gets on
     * the screen, beside the status bar and the bar, or it is laid out twice and hears of a `resize` (FET-230).
     */
    @Test
    fun aPageThatLoadsBeforeItIsShownKeepsItsSize() {
        val started = sizedPage("/started")
        var isHeld = false
        // Any earlier, the engine still needs the main thread to start.
        val hold =
            ActivityLifecycleCallback { activity, stage ->
                if (stage == Stage.RESUMED && !isHeld) {
                    isHeld = true
                    activity.window.decorView.viewTreeObserver.addOnDrawListener(
                        object : ViewTreeObserver.OnDrawListener {
                            private var hasDrawn = false

                            override fun onDraw() {
                                if (hasDrawn) return
                                hasDrawn = true
                                Handler(Looper.getMainLooper()).post { awaitRequest("/started-size") }
                            }
                        },
                    )
                }
            }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync { ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(hold) }
        fetch.open(started)
        instrumentation.runOnMainSync { ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(hold) }
        assertKeepsItsSize("/started")

        val browser = fetch.container.browser
        val opened = sizedPage("/opened")
        inASlowFrame(until = "/opened-size") { browser.openFromApp(opened) }
        fetch.awaitPage(opened)
        assertKeepsItsSize("/opened")

        fetch.resizeDisplay(width = 1840, height = 2208, density = 420)
        fetch.await("the window is Expanded") { browser.desktopSite.value.effectiveDesktopMode }
        // Until the bar has its new form.
        SystemClock.sleep(SETTLE_MS)
        val unfolded = sizedPage("/unfolded")
        inASlowFrame(until = "/unfolded-size") { browser.openFromApp(unfolded) }
        fetch.awaitPage(unfolded)
        assertKeepsItsSize("/unfolded")
    }

    /** A page that tells of its size as it starts, and with every `resize`. */
    private fun sizedPage(path: String): String {
        site.serve("$path-size") { FixtureSite.Response() }
        return site.page(
            path,
            path,
            "<p>$path</p><script>const tell = () => fetch('$path-size', " +
                "{ method: 'POST', body: innerWidth + ' x ' + innerHeight }); tell(); onresize = tell</script>",
        )
    }

    private fun assertKeepsItsSize(path: String) {
        SystemClock.sleep(SETTLE_MS)
        val sizes = site.requestsFor("$path-size").map { it.body }
        assertEquals("$path has one size: $sizes", 1, sizes.size)
    }

    /** Does [action] in a frame that lasts until the site has been asked for [until], so that the page has no surface before. */
    private fun inASlowFrame(
        until: String,
        action: () -> Unit,
    ) = InstrumentationRegistry.getInstrumentation().runOnMainSync {
        action()
        // After what the load has posted, and before the next frame.
        Handler(Looper.getMainLooper()).post { awaitRequest(until) }
    }

    private fun awaitRequest(path: String) {
        val end = SystemClock.uptimeMillis() + SLOW_FRAME_MS
        while (site.requestsFor(path).isEmpty() && SystemClock.uptimeMillis() < end) SystemClock.sleep(10)
    }

    @Test
    fun aBarSwipedAwayStaysAwayAtTheTopAndTheBottomOfAPage() {
        collapseBySwipe(CollapseStrategy.Center)
        val menu = fetch.described(R.string.bar_menu)
        fetch.open(site.page("/", "Long", "<p>Top</p>", style = "body { height: 3000px; background: #1E8C50 }"))
        swipeBarAway()
        fetch.staysTrue("the bar is small at the top", durationMs = 2_000) { !fetch.shows(menu) }
        fetch.tap(fetch.labelled("localhost"))
        fetch.awaitShown(menu)

        // Its title says whether it has more room than the full bar leaves it.
        val tellRoom =
            "visualViewport.onresize = () => " +
                "{ document.title = visualViewport.height > innerHeight + 1 ? 'More' : 'Less' }"
        fetch.open(
            site.page(
                "/end",
                "End",
                "<p>End</p><script>$tellRoom</script>",
                // Less to scroll than one drag does, with the text in view all the way.
                style =
                    "body { height: calc(100vh + ${TO_THE_END}px); background: #1E8C50 } " +
                        "p { margin: 0; padding-top: 300px }",
            ),
        )
        // A finger takes it there: a page may load before its view has a size, and one that scrolls itself then
        // ends up elsewhere, or is moved to its end only a while later.
        fetch.dragPage(from = 0.55f, to = 0.2f)
        fetch.await("the page is at its end, with a small bar") { isAtItsEnd() && !fetch.shows(menu) }
        fetch.tap(fetch.labelled("localhost"))
        fetch.await("the full bar takes its room") { fetch.shows(menu) && fetch.page.title == "Less" }
        assertTrue("the page is still at its end", isAtItsEnd())

        // The page has more room without the bar, which must not pass for scrolling up.
        swipeBarAway()
        fetch.await("the page has the bar's room") { fetch.page.title == "More" }
        fetch.staysTrue("the bar is small at the end", durationMs = 2_000) { !fetch.shows(menu) && isAtItsEnd() }
    }

    @Test
    fun aHiddenBarComesBackOnAPageThatCannotScroll() {
        collapseBySwipe(CollapseStrategy.Hide)
        val menu = fetch.described(R.string.bar_menu)
        // The second takes every touch for itself, as a map does.
        for ((path, script) in listOf(
            "/short" to "",
            "/map" to "<script>ontouchmove = () => {}; addEventListener('touchmove', e => e.preventDefault(), " +
                "{ passive: false })</script>",
        )) {
            fetch.open(site.page(path, "Short", "<p>Short</p>$script", style = "body { background: #1E8C50 }"))
            swipeBarAway()
            fetch.staysTrue("the bar is hidden on $path", durationMs = 2_000) { !fetch.shows(menu) }
            fetch.dragPage(from = 0.3f, to = 0.4f)
            fetch.awaitShown(menu)
        }
    }

    /** Of a page [TO_THE_END] longer than the screen, give or take what rounding leaves. */
    private fun isAtItsEnd(): Boolean = fetch.scrollY >= TO_THE_END - 1

    private fun collapseBySwipe(strategy: CollapseStrategy) {
        fetch.open(site.page("/first", "First", "<p>First</p>"))
        runBlocking {
            fetch.container.settings.setCollapseStrategy(strategy)
            fetch.container.settings.changeGestures { it.copy(swipeDown = SwipeDown.CollapseBar) }
        }
    }

    private fun swipeBarAway() {
        val menu = fetch.described(R.string.bar_menu)
        fetch.awaitShown(menu)
        fetch.dragDownFrom(fetch.labelled("localhost"), by = 0.05f)
        fetch.await("the bar is out of the way") { !fetch.shows(menu) }
    }

    @Test
    fun foldingAndUnfoldingKeepsThePage() {
        val url =
            site.page(
                "/",
                "0",
                """<p>Tap</p><script>let taps = 0; onclick = () => { document.title = ++taps }</script>""",
                style = "body { height: 12000px; background: #1E8C50 }",
            )
        fetch.open(url)
        fetch.awaitPageShows(GREEN)
        // Something only this copy of the page knows.
        fetch.tapPage(0.5f, 0.35f)
        fetch.await("the page counted a tap") { fetch.page.title == "1" }
        val session = fetch.session

        fetch.resizeDisplay(width = 1840, height = 2208, density = 420)
        // The tab strip, which only the Expanded tier has.
        fetch.awaitShown(fetch.described(R.string.tab_close, "1"))
        fetch.awaitPageShows(GREEN)
        fetch.tapPage(0.5f, 0.35f)
        fetch.await("the unfolded page counted on") { fetch.page.title == "2" }

        fetch.resizeDisplay(width = 1080, height = 2400, density = 420)
        fetch.await("the bar is Compact again") { !fetch.shows(fetch.described(R.string.tab_close, "2")) }
        fetch.awaitPageShows(GREEN)
        fetch.tapPage(0.5f, 0.35f)
        fetch.await("the folded page counted on") { fetch.page.title == "3" }

        assertEquals("the page never loaded again", 1, site.requestsFor("/").size)
        assertEquals("the tab kept its session", session, fetch.session)
    }

    @Test
    fun aPageGivenMoreRoomNeverShowsWhiteInIt() {
        fetch.open(
            site.page(
                "/",
                "Folded",
                "<p>Text</p><script>onresize = () => requestAnimationFrame(() => requestAnimationFrame(() => {" +
                    "document.title = innerWidth + 'x' + innerHeight }))</script>",
                style = "body { height: 12000px; background: #1E8C50 }",
            ),
        )
        fetch.awaitPageShows(GREEN)

        fetch.neverShowsWhite {
            for ((width, height) in listOf(1840 to 2208, 2208 to 1840)) {
                val before = fetch.page.title
                fetch.resizeDisplay(width, height, density = 420)
                fetch.await("the page is laid out in ${width}x$height") { fetch.page.title != before }
                fetch.awaitPageShows(GREEN)
            }
        }
    }

    @Test
    fun pullingDownAtTheTopRefreshesThePage() {
        var visits = 0
        site.serve("/") {
            val background = if (visits++ == 0) "#1E8C50" else "#2850C8"
            val html = "<!doctype html><title>Visit $visits</title><body style='background: $background'>$visits"
            FixtureSite.Response(body = html.toByteArray())
        }
        fetch.open(site.url("/"))
        fetch.awaitPageShows(GREEN)

        fetch.dragPage(from = 0.2f, to = 0.6f)

        fetch.await("the page loaded again") { fetch.page.title == "Visit 2" }
        fetch.awaitPageShows(BLUE)
        assertEquals("one pull is one refresh", 2, site.requestsFor("/").size)
    }

    @Test
    fun aPullTakenBackUpLeavesThePageAlone() {
        fetch.open(
            site.page(
                "/",
                "Untouched",
                "<p>Top</p><script>let taps = 0; onclick = () => { document.title = 'Taps: ' + ++taps }; " +
                    "oncontextmenu = () => { document.title = 'Held' }</script>",
                style = "body { height: 12000px; background: #1E8C50 }",
            ),
        )
        fetch.awaitPageShows(GREEN)
        val indicator = fetch.described(R.string.pull_refresh)

        fetch.dragPageThrough(
            0.35f,
            // Short of the threshold: held past it, the indicator soon says something else.
            0.45f to { fetch.awaitShown(indicator) },
            // Past where it went down, and at rest for longer than a long press takes.
            0.15f to {
                fetch.staysTrue("the page is still at its top", durationMs = 1_500) { fetch.scrollY == 0 }
            },
        )
        fetch.await("the indicator is gone") { !fetch.shows(indicator) }
        fetch.staysTrue("the page is where and as it was", durationMs = 1_000) {
            fetch.scrollY == 0 && fetch.page.title == "Untouched"
        }
        assertEquals("the page never loaded again", 1, site.requestsFor("/").size)

        // The next touches are the page's own again.
        fetch.tapPage(0.5f, 0.35f)
        fetch.await("the page counted one tap") { fetch.page.title == "Taps: 1" }
        fetch.dragPage(from = 0.55f, to = 0.2f)
        fetch.await("the page scrolls") { fetch.scrollY > 0 }
    }

    private companion object {
        val GREEN = Color.rgb(0x1E, 0x8C, 0x50)
        val BLUE = Color.rgb(0x28, 0x50, 0xC8)

        /** How far a page scrolls to its end, in its own pixels. */
        const val TO_THE_END = 200

        /** For how long a slow frame lasts at most, if the page never gets to its foot. */
        const val SLOW_FRAME_MS = 4_000L

        /** After which a page that has just been shown has heard of all there is to hear of its size. */
        const val SETTLE_MS = 1_500L

        const val TAP_FOR_BLUE =
            "<p>Text, so the page is not one flat color</p>" +
                "<script>onclick = () => { document.body.style.background = '#2850C8' }</script>"
    }
}
