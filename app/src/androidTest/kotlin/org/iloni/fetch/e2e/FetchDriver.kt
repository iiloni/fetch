package org.iloni.fetch.e2e

import android.app.Application
import android.app.UiAutomation
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Choreographer
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.core.net.toUri
import androidx.core.view.children
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.AppContainer
import org.iloni.fetch.MainActivity
import org.iloni.fetch.R
import org.iloni.fetch.appContainer
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.ui.browser.LEAVING_PAGE_TAG
import org.iloni.fetch.ui.browser.NEW_TAB_TAG
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Drives the installed Fetch as a user does: real touches on the real screen, found through
 * accessibility ([UiDevice]), with its own clock and animations. The tests run in Fetch's
 * process, so they can also read what the engine reports ([container]), but only to wait and to
 * check, never to act.
 *
 * Nothing here sleeps for a fixed time: [await] polls for a condition up to a limit. A failure
 * leaves a screenshot, the accessibility tree and the browser's state for `dev.sh e2e` to collect.
 *
 * [installsAdBlocker] is for the test of uBlock Origin itself. For the others it goes on downloading
 * ([holdAdBlocker]).
 */
class FetchDriver(
    private val installsAdBlocker: Boolean = false,
) : TestWatcher() {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val device: UiDevice = UiDevice.getInstance(instrumentation)

    private val steps = Steps(instrumentation)

    /** Whether [open] has started Fetch: there is no browser to ask about before. */
    private var isLaunched = false

    val container: AppContainer get() = context.appContainer
    val session: EngineSession? get() = container.browser.session.value
    val page: EngineSessionState get() = session?.state?.value ?: EngineSessionState()

    /** How far down the page is scrolled, in its own pixels. */
    val scrollY: Int get() = session?.scroll?.value?.scrollY ?: 0
    val width: Int get() = device.displayWidth
    val height: Int get() = device.displayHeight

    override fun starting(description: Description) {
        // UI Automator otherwise waits up to ten seconds for a quiet screen before every step,
        // which a page or a progress bar may never give it. Waiting is [await]'s.
        Configurator.getInstance().waitForIdleTimeout = 0
        if (!installsAdBlocker) holdAdBlocker()
    }

    /**
     * Keeps uBlock Origin's download from ever ending, as on a very slow connection. Offline, as the tests are,
     * it fails some seconds after Fetch has started, and a banner that says so comes up over whatever a test
     * is looking at. Reflection, so that no build of Fetch has a way to do this: `amo` is UBlockOriginInstaller's.
     */
    private fun holdAdBlocker() =
        instrumentation.runOnMainSync {
            val engine = container.engine
            val installer =
                checkNotNull(
                    engine.javaClass
                        .getDeclaredField("installer")
                        .apply { isAccessible = true }
                        .get(engine),
                )
            val amo = installer.javaClass.getDeclaredField("amo").apply { isAccessible = true }
            val silent =
                Proxy.newProxyInstance(amo.type.classLoader, arrayOf(amo.type)) { _, _, _ -> CountDownLatch(1).await() }
            amo.set(installer, silent)
        }

    override fun failed(
        e: Throwable,
        description: Description,
    ) {
        val directory = evidence()
        runCatching { keep(screenshot(), "screenshot.png") }
        runCatching { device.dumpWindowHierarchy(File(directory, "screen.xml")) }
        runCatching {
            File(directory, "state.txt").writeText(
                "$page\n${session?.scroll?.value}\n${session?.findState?.value}\n${container.browser.tabs.value}\n",
            )
        }
    }

    /** What is in it is kept if the test fails. */
    private fun evidence(): File = checkNotNull(context.getExternalFilesDir(EVIDENCE)).apply { mkdirs() }

    private fun keep(
        shot: Bitmap,
        name: String,
    ) = File(evidence(), name).outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }

    /** Keeps [text] with a failure's evidence. */
    fun keepText(
        name: String,
        text: String,
    ) = File(evidence(), name).writeText(text)

    // Getting around

    /** Opens [url] as a link from another app does, in a new tab, and waits until it is drawn and named. */
    fun open(url: String) =
        steps.time("open") {
            val before = if (isLaunched) session else null
            val launch = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
            context.startActivity(
                Intent(Intent.ACTION_VIEW, url.toUri(), context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            if (!isLaunched) {
                // The activity makes the browser, on its thread and with the link in hand. Asking for it
                // any earlier would make it here, which users never see.
                checkNotNull(launch.waitForActivityWithTimeout(TIMEOUT_MS)) { "Fetch did not start" }
                isLaunched = true
            }
            instrumentation.removeMonitor(launch)
            // The tab showing until then may well be at the same address.
            await("a new tab is showing") { session != null && session !== before }
            awaitPage(url)
        }

    /**
     * Waits until [url] has loaded in the active tab, has its title and its surface shows it, with nothing
     * over it: the last tab's page and the tab switcher stay up a moment longer than that, and take the touches meanwhile.
     */
    fun awaitPage(url: String) =
        await("$url is loaded and drawn") {
            val page = page
            page.url == url && !page.isLoading && page.title.isNotEmpty() &&
                session?.surfacePainted?.value == true && !isLeaving(LEAVING_PAGE_TAG) && !isLeaving(TAB_SWITCHER_TAG)
        }

    /** Whether what has [tag] is still on its way off the screen, which assistive technology is not told. */
    private fun isLeaving(tag: String): Boolean {
        var isUp = false
        instrumentation.runOnMainSync {
            isUp =
                WindowInspector.getGlobalWindowViews().flatMap { it.composeRoots() }.any { root ->
                    root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).any {
                        it.config.getOrNull(SemanticsProperties.TestTag) == tag
                    }
                }
        }
        return isUp
    }

    private fun View.composeRoots(): List<RootForTest> =
        listOfNotNull(this as? RootForTest) +
            (this as? ViewGroup)?.children.orEmpty().flatMap { it.composeRoots() }

    /**
     * Opens the menu and taps what is called [name] in full there. Where the menu has room for a shorter name only, the full
     * one is its description, and otherwise it is the text and there is no description.
     */
    fun tapInMenu(
        @StringRes name: Int,
    ) {
        tap(described(R.string.bar_menu))
        var item: BySelector? = null
        await("\"${string(name)}\" is in the menu") {
            item = listOf(described(name), labelled(name)).firstOrNull(::shows)
            item != null
        }
        tap(checkNotNull(item))
    }

    /**
     * Opens a private tab, which has its address field open and the keyboard on its way. The field is there
     * from the start, while the page still grows out of the bar and takes no taps where it has not got to.
     */
    fun openPrivateTab() {
        tap(described(R.string.bar_menu))
        tap(described(R.string.menu_new_private_tab))
        awaitShown(labelled(R.string.new_tab_private_title))
        awaitShown(focusedField(described(R.string.address_field)))
        await("the new tab page is all over the screen") { isNewTabPageIn() }
    }

    /** Whether the new tab page has grown to its size: what is on it is drawn smaller until then. */
    private fun isNewTabPageIn(): Boolean {
        var isIn = false
        instrumentation.runOnMainSync {
            isIn =
                WindowInspector.getGlobalWindowViews().flatMap { it.composeRoots() }.any { root ->
                    root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).any {
                        it.config.getOrNull(SemanticsProperties.TestTag) == NEW_TAB_TAG &&
                            it.boundsInRoot.width.roundToInt() == it.size.width
                    }
                }
        }
        return isIn
    }

    /**
     * Types [url], a page of [site], into the address bar of the tab showing. A field that is open already is
     * not tapped: the bar may be leaving with the keyboard, and a tap where it was is one on the page, which
     * closes the field. It is sent without the keyboard ([send]): Android can drop the request for one, right
     * after the last one went away.
     */
    fun goTo(
        site: FixtureSite,
        url: String,
    ) {
        val visits = site.requests.size
        val field = described(R.string.address_field)
        if (!shows(focusedField(field))) {
            tap(if (page.isBlank) labelled(R.string.address_placeholder) else labelled("localhost"))
        }
        fill(field, url)
        send(field)
        await("$url is asked for") { site.requests.size > visits }
        awaitPage(url)
    }

    /**
     * Turns previews on as Settings does, with the test's page open already: it counts for that page too.
     * Fetch's helper takes a moment to install, in which links still open as usual, so a page of its own is
     * tried until one is previewed.
     */
    fun previewLinks(
        site: FixtureSite,
        mode: LinkPreviewMode,
    ) = steps.time("previewLinks") {
        val browser = container.browser
        val own = checkNotNull(browser.tabs.value.activeTabId)
        val url = page.url
        val probe = site.page("/probe", "Probe", "").replace("localhost", "127.0.0.1")
        val link = "<a style='position: fixed; inset: 0; height: 60%' href='$probe'>Probe</a>"
        val probing = site.page("/probing", "Probing", link)
        runBlocking { container.settings.setLinkPreviews(mode) }
        for (attempt in 1..PREVIEW_ATTEMPTS) {
            open(probing)
            tapPage(0.5f, 0.3f)
            await("the link has been followed or previewed") { browser.peek.value != null || page.url == probe }
            if (browser.peek.value != null) break
        }
        check(browser.peek.value != null) { "Tapped links are not previewed" }
        tap(described(R.string.peek_close))
        await("the probe is gone") { browser.peek.value == null && !shows(described(R.string.peek_close)) }
        closeTabsBut(own)
        awaitPage(url)
    }

    /** Closes all tabs but the one showing, whose pages would otherwise go on taking memory. */
    fun closeOtherTabs() = closeTabsBut(checkNotNull(container.browser.tabs.value.activeTabId))

    private fun closeTabsBut(kept: String) =
        instrumentation.runOnMainSync {
            val browser = container.browser
            browser.closeTabs(
                browser.tabs.value.tabs
                    .map { it.id }
                    .filter { it != kept }
                    .toSet(),
            )
        }

    /** Leaves Fetch for the home screen, and waits until Android has stopped it: it still has its surface until then. */
    fun leave() =
        steps.time("leave") {
            press(KeyEvent.KEYCODE_HOME)
            await("Fetch is out of sight") { !device.hasObject(By.pkg(context.packageName)) }
            await("Fetch is stopped") { isStopped() }
        }

    private fun isStopped(): Boolean {
        var isStopped = false
        instrumentation.runOnMainSync {
            val activities = ActivityLifecycleMonitorRegistry.getInstance()
            isStopped = listOf(Stage.RESUMED, Stage.PAUSED).all { activities.getActivitiesInStage(it).isEmpty() }
        }
        return isStopped
    }

    /** Ends the activity while Fetch is out of sight, as Back can and Android may. The process stays, with its pages. */
    fun endActivity() {
        val activities = ActivityLifecycleMonitorRegistry.getInstance()
        instrumentation.runOnMainSync {
            for (activity in activities.getActivitiesInStage(Stage.STOPPED)) activity.finishAndRemoveTask()
        }
        await("Fetch has no activity") {
            var isGone = false
            instrumentation.runOnMainSync { isGone = activities.getActivitiesInStage(Stage.STOPPED).isEmpty() }
            isGone
        }
    }

    /** Opens Fetch from its launcher icon. */
    fun comeBack() =
        steps.time("comeBack") {
            val launch = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
            context.startActivity(launch)
            await("Fetch is on screen") { device.hasObject(By.pkg(context.packageName)) }
        }

    /** Android asks for memory back, as it may while Fetch is out of sight. The shell cannot ask for it under test. */
    fun askForMemory() =
        instrumentation.runOnMainSync {
            context.applicationContext
                .let { it as Application }
                .onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        }

    /**
     * Android's own Back, for whatever is in front but the keyboard ([closeKeyboard]). One on its way out still takes
     * it, and one can come once more for a field that has just closed, for a moment that no look at the screen tells
     * of beforehand. As a person does then, this presses again.
     */
    fun goBack() =
        await("a Back that the keyboard does not take") {
            val before = System.currentTimeMillis()
            // Returns when the key has been dealt with.
            press(KeyEvent.KEYCODE_BACK)
            !keyboardTookBack(before)
        }

    /** Whether the keyboard has taken a Back since [since], which only Android's log tells: nothing else hides one so. */
    private fun keyboardTookBack(since: Long): Boolean =
        "HIDE_SOFT_INPUT_REQUEST_HIDE_WITH_CONTROL fromUser true" in
            shell("logcat -t ${since / 1000}.${"%03d".format(since % 1000)} -s ImeTracker:I")

    /** Presses a key and lets go of it. */
    fun press(key: Int) =
        steps.time("press ${KeyEvent.keyCodeToString(key)}") {
            val down = SystemClock.uptimeMillis()
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                val time = SystemClock.uptimeMillis()
                inject(
                    KeyEvent(
                        down,
                        time,
                        action,
                        key,
                        0,
                        0,
                        KeyCharacterMap.VIRTUAL_KEYBOARD,
                        0,
                        0,
                        InputDevice.SOURCE_KEYBOARD,
                    ),
                )
            }
        }

    /** Gives the display another size and density, as folding a phone does. They are a real phone's ([px]). */
    fun resizeDisplay(
        width: Int,
        height: Int,
        density: Int,
    ) = steps.time("resizeDisplay") {
        val (w, h) = px(width) to px(height)
        device.executeShellCommand("wm size ${w}x$h")
        device.executeShellCommand("wm density ${px(density)}")
        await("the display is ${w}x$h") { this.width == w && this.height == h }
    }

    /**
     * What is [pixels] on a phone 1080 pixels wide. The emulator's display has half as many, at half the density
     * (scripts/e2e.py): as many dp, and a quarter of the drawing.
     */
    fun px(pixels: Int): Int = pixels * displayWidth / PHONE_WIDTH

    /** Of the emulator itself, whatever size a test has given the display. */
    private val displayWidth: Int by lazy {
        val told = device.executeShellCommand("wm size")
        checkNotNull(Regex("Physical size: (\\d+)x").find(told)) { "Unknown display: $told" }.groupValues[1].toInt()
    }

    // Touches

    /**
     * Sends [event], and with [sync] waits until it is dealt with.
     *
     * Unlike UI Automator and the instrumentation, it does not wait for Android's own window animations. Those would do so
     * for up to 5 s before a finger or a key goes down and after it lifts, which makes 10 s a tap once Android misses the end
     * of the splash screen's: it does when Fetch takes more than 2 s to take over from that, as on a busy runner. Every wait
     * then leaves `Timed out waiting for animations to complete` and `starting_reveal` in the logcat. The method that can
     * leave them out is not in the SDK.
     */
    private fun inject(
        event: InputEvent,
        sync: Boolean = true,
    ) {
        val waitsForAnimations = false
        val isSent = injectInputEvent.invoke(instrumentation.uiAutomation, event, sync, waitsForAnimations) as Boolean
        check(isSent) { "Android refused $event" }
    }

    /** Drags a finger straight up or down, as [UiDevice.swipe] does: one step a frame. */
    private fun swipe(
        x: Float,
        from: Float,
        to: Float,
        moves: Int,
    ) = steps.time("swipe") {
        val down = SystemClock.uptimeMillis()

        fun send(
            action: Int,
            y: Float,
        ) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            inject(event)
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, from)
        try {
            for (step in 1 until moves) {
                awaitFrame()
                send(MotionEvent.ACTION_MOVE, from + (to - from) * step / moves)
            }
            awaitFrame()
        } finally {
            send(MotionEvent.ACTION_UP, to)
        }
    }

    private fun awaitFrame() {
        val frame = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post { Choreographer.getInstance().postFrameCallback { frame.countDown() } }
        check(frame.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)) { "Fetch draws no frames" }
    }

    fun tap(selector: BySelector) = atRest(selector).let { touch(it.centerX(), it.centerY()) }

    /** Pulls what [selector] finds straight down [to] a share of the screen's height. */
    fun pullDown(
        selector: BySelector,
        to: Float,
    ) {
        val from = atRest(selector)
        swipe(from.exactCenterX(), from.exactCenterY(), height * to, PULL_STEPS)
    }

    /** Where the control is on the display, once it stays there. */
    fun atRest(selector: BySelector): Rect {
        var bounds: Rect? = null
        var looks = 0
        // Menus and sheets grow into place, and the bar moves with the keyboard: only a control that
        // has come to rest is tapped. Fetch's main thread answers each look, so frames that take
        // long do not pass for rest.
        await("$selector is on screen and at rest") {
            val found = device.findObject(selector)?.visibleBounds?.takeUnless { it.isEmpty }
            looks = if (found != null && found == bounds) looks + 1 else 0
            bounds = found
            looks >= LOOKS_AT_REST
        }
        return checkNotNull(bounds)
    }

    /** Where the control is on the display as soon as it is there, moving or not. */
    private fun placeOf(selector: BySelector): Rect {
        var bounds: Rect? = null
        // Found and asked in one look: a redraw in between makes what was found stale, and await looks again.
        await("$selector is on screen") {
            bounds = device.findObject(selector)?.visibleBounds
            bounds != null
        }
        return checkNotNull(bounds)
    }

    /** Taps the page at a place given as shares of the screen. */
    fun tapPage(
        x: Float,
        y: Float,
    ) {
        touch((width * x).toInt(), (height * y).toInt())
    }

    /**
     * A finger down and up again at once, both with Fetch before it gets to either. The engine
     * times a hold in a process of its own, so were Fetch to pass on the finger going down and then be
     * slow to hear of it lifting, the page would be held rather than tapped. [UiDevice.click] waits
     * for Fetch in between, which asks for just that.
     */
    private fun touch(
        x: Int,
        y: Int,
    ) = steps.time("touch") {
        whileFetchWaits {
            val up = SystemClock.uptimeMillis()
            val down = up - TAP_MS
            for ((action, time) in listOf(MotionEvent.ACTION_DOWN to down, MotionEvent.ACTION_UP to up)) {
                val event = MotionEvent.obtain(down, time, action, x.toFloat(), y.toFloat(), 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                inject(event, sync = false)
                event.recycle()
            }
            await("Android has handed over the touch", HANDOVER_MS) { hasHandedOverInput() }
        }
    }

    /** Does [action] while Fetch's main thread, which every touch goes through, stands still. */
    private fun whileFetchWaits(action: () -> Unit) {
        val waiting = CountDownLatch(1)
        val done = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            waiting.countDown()
            done.await()
        }
        try {
            check(waiting.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)) { "Fetch's main thread is stuck" }
            action()
        } finally {
            done.countDown()
        }
    }

    /**
     * Whether every touch sent so far is with the window it is for, read or not: Android's input
     * dispatcher has none left to look at, and none left to send.
     */
    private fun hasHandedOverInput(): Boolean {
        val dispatcher = device.executeShellCommand("dumpsys input").substringAfter("Input Dispatcher State:", "")
        // Were Android to call these something else, a tap must not pass for handed over.
        check("InboundQueue:" in dispatcher && "PendingEvent:" in dispatcher) { "Unknown input dispatcher state" }
        return "InboundQueue: <empty>" in dispatcher &&
            "PendingEvent: <none>" in dispatcher &&
            "OutboundQueue: length=" !in dispatcher
    }

    /** Holds a finger on the page, at shares of the screen, until [selector] is there for it. */
    fun holdPage(
        x: Float,
        y: Float,
        selector: BySelector,
    ) = holdAt(width * x, height * y, selector)

    /** Holds a finger on [control] until [selector] is there for it. */
    fun hold(
        control: BySelector,
        selector: BySelector,
    ) = atRest(control).let { holdAt(it.exactCenterX(), it.exactCenterY(), selector) }

    private fun holdAt(
        x: Float,
        y: Float,
        selector: BySelector,
    ) {
        val down = SystemClock.uptimeMillis()

        fun send(action: Int) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            inject(event, sync = false)
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN)
        try {
            awaitShown(selector)
        } finally {
            send(MotionEvent.ACTION_UP)
        }
    }

    /** Drags a finger from the middle of [selector] up by a share of the screen, then [across], and does [held] before it lifts. */
    fun dragUpFrom(
        selector: BySelector,
        by: Float,
        across: Float = 0f,
        held: () -> Unit,
    ) = steps.time("dragUpFrom") {
        val from = placeOf(selector)
        val down = SystemClock.uptimeMillis()
        var action = MotionEvent.ACTION_DOWN

        fun send(share: Float) {
            // One that goes sideways first changes tabs.
            val y = from.exactCenterY() - height * by * if (across == 0f) share else minOf(share * 2, 1f)
            val x = from.exactCenterX() + width * across * (share * 2 - 1f).coerceAtLeast(0f)
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            inject(event)
            event.recycle()
        }
        send(0f)
        action = MotionEvent.ACTION_MOVE
        try {
            for (step in 1..DRAG_STEPS) send(step / DRAG_STEPS.toFloat())
            held()
        } finally {
            action = MotionEvent.ACTION_UP
            send(1f)
        }
    }

    /** Drags a finger from the middle of [selector] down by a share of the screen, and lifts it. */
    fun dragDownFrom(
        selector: BySelector,
        by: Float,
    ) = dragUpFrom(selector, -by) {}

    /** Drags a finger down the middle of the page, from and to shares of the screen's height. */
    fun dragPage(
        from: Float,
        to: Float,
        steps: Int = 40,
    ) {
        swipe(width / 2f, height * from, height * to, steps)
    }

    /**
     * Drags one finger down the middle of the page from [start] through the [stops], all shares of the screen's height,
     * and does what goes with each stop while the finger rests there.
     */
    fun dragPageThrough(
        start: Float,
        vararg stops: Pair<Float, () -> Unit>,
    ) = steps.time("dragPageThrough") {
        val down = SystemClock.uptimeMillis()
        var at = start

        fun send(action: Int) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, width / 2f, height * at, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            inject(event)
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN)
        try {
            for ((stop, atRest) in stops) {
                val from = at
                for (step in 1..DRAG_STEPS) {
                    at = from + (stop - from) * step / DRAG_STEPS
                    send(MotionEvent.ACTION_MOVE)
                }
                atRest()
            }
        } finally {
            send(MotionEvent.ACTION_UP)
        }
    }

    /** Does [action] as on a device used by keyboard, where a page can have the keyboard without a touch. */
    fun withoutTouchMode(action: () -> Unit) {
        instrumentation.setInTouchMode(false)
        try {
            action()
        } finally {
            instrumentation.setInTouchMode(true)
        }
    }

    /** Turns a mouse's wheel over the middle of the page, by [notches] down or, below 0, up. */
    fun wheelPage(notches: Int) {
        val pointer =
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_MOUSE
            }
        val at =
            MotionEvent.PointerCoords().apply {
                x = width / 2f
                y = height * 0.4f
                setAxisValue(MotionEvent.AXIS_VSCROLL, -notches.toFloat())
            }
        val now = SystemClock.uptimeMillis()
        val event =
            MotionEvent.obtain(
                now,
                now,
                MotionEvent.ACTION_SCROLL,
                1,
                arrayOf(pointer),
                arrayOf(at),
                0,
                0,
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_MOUSE,
                0,
            )
        inject(event)
        event.recycle()
    }

    /** Has the page scroll by [action], as a screen reader does: without a touch. */
    fun scrollPageByAccessibility(action: Int) {
        fun AccessibilityNodeInfo.page(): AccessibilityNodeInfo? =
            if (className == "android.webkit.WebView") {
                this
            } else {
                (0 until childCount).firstNotNullOfOrNull { getChild(it)?.page() }
            }
        await("the page scrolls for assistive technology") {
            instrumentation.uiAutomation.rootInActiveWindow
                ?.page()
                ?.performAction(action) == true
        }
    }

    /** Puts [text] in the field called [label], once it has the focus, and waits for the keyboard. */
    fun type(
        label: BySelector,
        text: String,
    ) {
        fill(label, text)
        awaitKeyboard()
    }

    /** Puts [text] in the field called [label], once it has the focus. */
    private fun fill(
        label: BySelector,
        text: String,
    ) = await("$label takes text") {
        val found = device.findObject(focusedField(label))
        found?.text = text
        found != null
    }

    /**
     * Sends what is in the field called [label], as the keyboard's own key for it does, but through accessibility.
     * A press of Enter goes to the keyboard first, which can still take the text from before [fill] for selected
     * and delete that much of the new one.
     */
    private fun send(label: BySelector) =
        await("$label is sent") {
            shows(focusedField(label)) &&
                instrumentation.uiAutomation
                    .findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    ?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) == true
        }

    /** The field called [label], ready to type in. Compose describes it on a node inside that one. */
    private fun focusedField(label: BySelector): BySelector =
        By.clazz("android.widget.EditText").focused(true).hasDescendant(label)

    /** The keyboard comes a while after a field has the focus, and what is under it moves out of its way. */
    fun awaitKeyboard() = awaitShown(keyboard)

    /** How many pixels at the display's foot the keyboard has, as Fetch's window is told. */
    fun keyboardHeight(): Int {
        var height = 0
        instrumentation.runOnMainSync {
            height =
                WindowInspector.getGlobalWindowViews().maxOfOrNull {
                    it.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
                } ?: 0
        }
        return height
    }

    /** Closes the keyboard with Back, and waits until it takes no touches meant for the page any more. */
    fun closeKeyboard() {
        press(KeyEvent.KEYCODE_BACK)
        await("the keyboard is gone") { !shows(keyboard) }
    }

    private val keyboard: BySelector
        get() {
            val id = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            return By.pkg(id.substringBefore('/'))
        }

    /** What Android's shell answers to [command]. */
    fun shell(command: String): String = device.executeShellCommand(command)

    fun shows(selector: BySelector): Boolean = device.hasObject(selector)

    fun awaitShown(selector: BySelector) = await("$selector is on screen") { shows(selector) }

    // What things are called

    fun string(
        @StringRes id: Int,
        vararg arguments: Any,
    ): String = context.getString(id, *arguments)

    fun plural(
        @PluralsRes id: Int,
        count: Int,
    ): String = context.resources.getQuantityString(id, count, count)

    /** Fetch's control described as [id] to assistive technology. */
    fun described(
        @StringRes id: Int,
        vararg arguments: Any,
    ): BySelector = described(string(id, *arguments))

    fun described(description: String): BySelector = By.pkg(context.packageName).desc(description)

    /** Fetch's control whose description starts with [id], such as a tab's name after what a tap does with it. */
    fun describedFrom(
        @StringRes id: Int,
    ): BySelector = By.pkg(context.packageName).descStartsWith(string(id))

    fun labelled(
        @StringRes id: Int,
    ): BySelector = labelled(string(id))

    fun labelled(text: String): BySelector = By.pkg(context.packageName).text(text)

    // What is on the glass

    fun screenshot(): Bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot()) { "No screenshot" }

    /**
     * Whether the screen really shows [color] across the page: at places between the status bar
     * and the bar, read from the display's own pixels.
     */
    fun pageShows(color: Int): Boolean {
        val screen = screenshot().copy(Bitmap.Config.ARGB_8888, false)
        return PAGE_POINTS.all { (x, y) ->
            screen.getPixel((screen.width * x).toInt(), (screen.height * y).toInt()).isCloseTo(color)
        }
    }

    /**
     * Fails if any of the places [pageShows] looks at was plain white at any time during [action], as
     * far as screenshots taken one after the other tell.
     */
    fun neverShowsWhite(action: () -> Unit) =
        alwaysShows("no white in the page", action) { screen ->
            PAGE_POINTS.none { (x, y) ->
                screen.getPixel((screen.width * x).toInt(), (screen.height * y).toInt()) == Color.WHITE
            }
        }

    /**
     * Fails if any screenshot during [action], taken one after the other, is not as [isSo] has it. The first of those
     * is kept, and the one before it.
     */
    fun alwaysShows(
        what: String,
        action: () -> Unit,
        isSo: (Bitmap) -> Boolean,
    ) {
        val others = AtomicInteger()
        val isOver = AtomicBoolean()
        val camera =
            thread(name = "camera") {
                var last: Bitmap? = null
                while (!isOver.get()) {
                    // None can be taken at the moment the display changes.
                    val shot = instrumentation.uiAutomation.takeScreenshot() ?: continue
                    if (!isSo(shot.copy(Bitmap.Config.ARGB_8888, false)) && others.getAndIncrement() == 0) {
                        runCatching {
                            keep(shot, "not-so.png")
                            last?.let { keep(it, "before-not-so.png") }
                        }
                    }
                    last = shot
                }
            }
        try {
            action()
        } finally {
            isOver.set(true)
            camera.join()
        }
        if (others.get() > 0) throw AssertionError("Not so in ${others.get()} screenshots: $what. $page")
    }

    fun awaitPageShows(color: Int) = await("the page is drawn in #%06X".format(color and 0xFFFFFF)) { pageShows(color) }

    // Waiting

    /** Polls until [condition] holds, or fails after [timeoutMs] saying [what] never happened. */
    fun await(
        what: String,
        timeoutMs: Long = TIMEOUT_MS,
        condition: () -> Boolean,
    ) = steps.time("await: $what") {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (!holds(condition)) {
            if (SystemClock.uptimeMillis() >
                deadline
            ) {
                throw AssertionError("Not within $timeoutMs ms: $what. $page")
            }
            SystemClock.sleep(POLL_MS)
        }
    }

    /** Fails if [condition] stops holding at any time in the next [durationMs]. */
    fun staysTrue(
        what: String,
        durationMs: Long,
        condition: () -> Boolean,
    ) = steps.time("staysTrue: $what") {
        val end = SystemClock.uptimeMillis() + durationMs
        while (SystemClock.uptimeMillis() < end) {
            if (!condition()) throw AssertionError("No longer true: $what. $page")
            SystemClock.sleep(POLL_MS)
        }
    }

    /** What was found may be gone by the time it is asked: then the answer is not yet. */
    private fun holds(condition: () -> Boolean): Boolean =
        try {
            condition()
        } catch (_: StaleObjectException) {
            false
        }

    private fun Int.isCloseTo(other: Int): Boolean =
        abs(Color.red(this) - Color.red(other)) <= COLOR_TOLERANCE &&
            abs(Color.green(this) - Color.green(other)) <= COLOR_TOLERANCE &&
            abs(Color.blue(this) - Color.blue(other)) <= COLOR_TOLERANCE

    private companion object {
        /** Where the harness looks for a failure's evidence (scripts/e2e.py). */
        const val EVIDENCE = "e2e"

        /** Generous, for a slow CI host: a passing test never waits this long. */
        const val TIMEOUT_MS = 60_000L
        const val POLL_MS = 50L
        const val TAP_MS = 60L

        /** Less than the five seconds after which Android calls an app that takes no input stuck. */
        const val HANDOVER_MS = 4_000L
        const val DRAG_STEPS = 20
        const val PREVIEW_ATTEMPTS = 5
        const val LOOKS_AT_REST = 5
        const val PULL_STEPS = 40
        const val PHONE_WIDTH = 1080
        const val COLOR_TOLERANCE = 12

        val injectInputEvent: Method =
            UiAutomation::class.java.getMethod(
                "injectInputEvent",
                InputEvent::class.java,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            )

        /** Above the bar. */
        val PAGE_POINTS = listOf(0.1f to 0.2f, 0.9f to 0.2f, 0.5f to 0.35f, 0.1f to 0.5f, 0.9f to 0.5f)
    }
}
