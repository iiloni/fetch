package org.iloni.fetch.e2e

import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.core.engine.extensions.AdBlockerProblem
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * uBlock Origin from addons.mozilla.org, and its upgrade from the release Fetch pinned before to the one it
 * pins now. The only test that needs the network, so it runs only when asked for, with
 * `dev.sh e2e --ublock-upgrade` (docs/rules/e2e.md).
 *
 * Its tests are the steps of one story, each a new start of Fetch. `scripts/e2e.py` has their order and which
 * of them keep the data of the one before (UPGRADE_STEPS), and says which release was pinned before.
 */
@RunWith(AndroidJUnit4::class)
class UBlockUpgradeTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver(installsAdBlocker = true)
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    /** The release this build of Fetch installs. */
    private lateinit var pinned: Release

    /** What the installer went through in this process, and when. */
    private val statuses = CopyOnWriteArrayList<Pair<AdBlockerStatus, Long>>()

    /** The release the engine had when this process started, by its own files. */
    private var foundAtStart: String? = null
    private var visits = 0

    @Before
    fun serve() {
        val size = "width='300' height='50'"
        val picture = "<svg xmlns='http://www.w3.org/2000/svg' $size><rect $size/></svg>"
        for (path in listOf("/pictures/one.svg", "/ads/banners/one.svg")) {
            site.serve(path) { FixtureSite.Response(type = "image/svg+xml", body = picture.toByteArray()) }
        }
        site.serve("/probe") { FixtureSite.Response(body = PROBE.toByteArray()) }
    }

    /** Without a blocker the ads show, so the page can tell. A file with another hash than the pin's is no blocker. */
    @Test
    fun aFileWithAnotherHashIsRefusedAndAdsShow() {
        start { it.copy(sha256 = "0".repeat(64)) }
        val status = awaitInstaller()
        if (status !is AdBlockerStatus.Failed || status.reason != AdBlockerProblem.HashMismatch) {
            throw AssertionError("The file was not refused for its hash. ${explain(status)}")
        }
        assertEquals("regular tab", SHOWN, inRegularTab())
        assertEquals("private tab", SHOWN, inPrivateTab())
    }

    @Test
    fun thePreviousReleaseBlocks() {
        val previous = previous()
        start { previous }
        assertEquals(previous.version, awaitInstalled().version)
        assertBlocks()
        leaveOnceSaved()
    }

    /**
     * uBlock Origin asks to hear of upgrades first, so GeckoView keeps this one for its next start (-101), and
     * this start is expected to still have the previous release. Only if the upgrade comes before uBlock Origin
     * is up does it take effect at once.
     */
    @Test
    fun thePreviousReleaseBlocksWhileTheUpgradeWaitsForARestart() {
        start()
        assertEquals("The previous release was lost between two starts", previous().version, foundAtStart)
        val version = awaitInstalled().version
        assertTrue("Fetch did not look for the upgrade: $statuses", wasSeen(AdBlockerStatus.Downloading))
        assertTrue(
            "${pinned.version} was not downloaded, or its SHA-256 is not the pin's. $NOT_THE_BLOCKER",
            wasSeen(AdBlockerStatus.Installing),
        )
        if (version == pinned.version) {
            say("The upgrade took effect at once: uBlock Origin was not up yet.")
        } else {
            assertEquals(previous().version, version)
        }
        assertBlocks()
        leaveOnceSaved()
    }

    @Test
    fun theUpgradeBlocksAfterARestart() {
        assertPinnedIsKept("The upgrade did not take effect; the log of the step before (FetchAdBlocker) may say why")
        leaveOnceSaved()
    }

    @Test
    fun theUpgradeBlocksAfterAnotherRestart() = assertPinnedIsKept("The upgrade is gone")

    @Test
    fun aFreshInstallBlocks() {
        start()
        assertEquals(pinned.version, awaitInstalled().version)
        assertNull("It was not a fresh install", foundAtStart)
        assertBlocks()
        assertItsPopupTurnsItOffForTheSiteOnScreen()
    }

    /**
     * The menu opens uBlock Origin's own popup, whose switch is for the site of the tab on screen, and the page reloads by
     * itself after it. Here rather than in a step of its own, as it needs no more than this one has.
     */
    private fun assertItsPopupTurnsItOffForTheSiteOnScreen() {
        fetch.open(probe(host = "other.localhost"))
        assertEquals("another site", BLOCKED, onceTitled(BLOCKED))
        fetch.open(probe())
        assertEquals("the site, before", BLOCKED, onceTitled(BLOCKED))

        switch(TURNS_OFF)
        assertEquals("the site, once it is off there", SHOWN, onceTitled(SHOWN))
        fetch.goBack()
        awaitClosed()
        assertEquals("another site, still", BLOCKED, inRegularTab(host = "other.localhost"))
        assertEquals("the site in a new tab", SHOWN, inRegularTab())
        fetch.openPrivateTab()
        fetch.goTo(site, probe())
        assertEquals("the site in a private tab", SHOWN, onceTitled(SHOWN))

        fetch.open(probe())
        assertEquals("the site, before it is on again", SHOWN, onceTitled(SHOWN))
        switch(TURNS_ON)
        assertEquals("the site, once it is on again", BLOCKED, onceTitled(BLOCKED))
        // Nothing goes on reloading it.
        val loads = site.requestsFor("/probe").size
        fetch.staysTrue("the page is left alone", QUIET_MS) { site.requestsFor("/probe").size == loads }

        // Its own pages have nowhere to open, and the popup closes.
        val tabs = fetch.container.browser.tabs.value.tabs.size
        click("Open the dashboard")
        awaitClosed()
        assertEquals("tabs", tabs, fetch.container.browser.tabs.value.tabs.size)
    }

    private fun switch(named: String) {
        fetch.tap(fetch.described(R.string.bar_menu))
        // Read out with more after it where it is off.
        fetch.tap(By.descStartsWith(fetch.string(R.string.ad_blocker_title)))
        touchInPopup(named)
    }

    /**
     * Touches what has a name that begins so in uBlock Origin's popup. The engine tells where things in a page are as if every page
     * began at the screen's corner, and the popup begins where the sheet's title ends, which is 48 dp tall.
     */
    private fun touchInPopup(named: String) {
        val title = fetch.atRest(fetch.labelled(R.string.ad_blocker_title))
        val at = Rect()
        fetch.await("\"$named\" is in uBlock Origin's popup") {
            val found = instrumentation.uiAutomation.rootInActiveWindow?.find { it.isCalled(named) }
            found?.getBoundsInScreen(at)
            found != null && !at.isEmpty
        }
        val screen = fetch.screenshot()
        val y = title.exactCenterY() + fetch.px(HALF_TITLE_PX) + at.exactCenterY()
        fetch.tapPage(0.5f, y / screen.height)
    }

    /**
     * Has assistive technology click what has a name that begins so in uBlock Origin's popup.
     */
    private fun click(named: String) =
        fetch.await("\"$named\" can be clicked") {
            val found = instrumentation.uiAutomation.rootInActiveWindow?.find { it.isCalled(named) }
            found?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }

    private fun AccessibilityNodeInfo.isCalled(named: String) =
        text?.startsWith(named) == true || contentDescription?.startsWith(named) == true

    private fun AccessibilityNodeInfo.find(isIt: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? =
        takeIf(isIt) ?: (0 until childCount).firstNotNullOfOrNull { getChild(it)?.find(isIt) }

    private fun awaitClosed() =
        fetch.await("the popup is gone") { !fetch.shows(fetch.labelled(R.string.ad_blocker_title)) }

    private fun onceTitled(title: String): String {
        fetch.await("the page's title is $title", LISTS_MS) { fetch.page.title == title }
        return whatShows()
    }

    private fun assertPinnedIsKept(otherwise: String) {
        start()
        assertEquals(otherwise, pinned.version, awaitInstalled().version)
        assertFalse("$otherwise: it was downloaded again", wasSeen(AdBlockerStatus.Downloading))
        assertBlocks()
    }

    // The installer

    private data class Release(
        val version: String,
        val fileUrl: String,
        val sha256: String,
    )

    /** What `main` pinned before, which scripts/e2e.py finds in the history. */
    private fun previous(): Release {
        val arguments = InstrumentationRegistry.getArguments()
        val (version, fileUrl, sha256) =
            listOf("previousVersion", "previousUrl", "previousSha256").map {
                checkNotNull(arguments.getString(it)) { "Run this with ./scripts/dev.sh e2e --ublock-upgrade" }
            }
        return Release(version, fileUrl, sha256)
    }

    /**
     * Starts Fetch, and with it the installer, with the pin that [choose] makes of its own. Reflection, so that
     * no build of Fetch has a way to install another release: the names are UBlockOriginInstaller's.
     */
    private fun start(choose: (Release) -> Release = { it }) {
        foundAtStart = savedVersion()
        say("found at start: $foundAtStart")
        instrumentation.runOnMainSync {
            val installer = fetch.container.engine.read("installer")
            val pin = installer.read("pin")
            pinned = Release(pin.read("version") as String, pin.read("fileUrl") as String, pin.read("sha256") as String)
            val chosen = choose(pinned)
            if (chosen != pinned) {
                val text = String::class.java
                val make = pin.javaClass.getDeclaredConstructor(text, text, text).apply { isAccessible = true }
                installer.field("pin").set(installer, make.newInstance(chosen.version, chosen.fileUrl, chosen.sha256))
            }
        }
        // On whichever thread sets it, so that none is missed.
        CoroutineScope(Dispatchers.Unconfined).launch {
            fetch.container.extensions.adBlocker
                .collect { statuses += it to System.currentTimeMillis() }
        }
        say("while the installer may be at work: ${inRegularTab()}")
    }

    private fun Any.field(name: String) = javaClass.getDeclaredField(name).apply { isAccessible = true }

    private fun Any.read(name: String): Any = checkNotNull(field(name).get(this)) { "$name is null" }

    private fun wasSeen(status: AdBlockerStatus) = statuses.any { it.first == status }

    private fun awaitInstaller(): AdBlockerStatus {
        val extensions = fetch.container.extensions
        fetch.await("the installer is done. $NOT_THE_BLOCKER", INSTALL_MS) {
            !extensions.isRunning.value && extensions.adBlocker.value != AdBlockerStatus.NotInstalled
        }
        return extensions.adBlocker.value.also { say("$it") }
    }

    private fun awaitInstalled(): AdBlockerStatus.Installed {
        val status = awaitInstaller()
        if (status !is AdBlockerStatus.Installed) {
            throw AssertionError(
                "There is no blocker to test. ${explain(status)}",
            )
        }
        assertTrue("uBlock Origin is not allowed in private tabs", status.enabledInPrivate)
        return status
    }

    private fun explain(status: AdBlockerStatus): String {
        val problem = (status as? AdBlockerStatus.OfflineRetry)?.reason ?: (status as? AdBlockerStatus.Failed)?.reason
        return when {
            problem?.isTemporary == true -> "$problem: $NOT_THE_BLOCKER"
            problem == AdBlockerProblem.BadResponse -> "addons.mozilla.org gave no file. Does it still have it?"
            else -> "The installer says $status."
        }
    }

    /**
     * Leaves Fetch once the engine has written down which add-ons it has, which it does a little after each
     * change. The process is killed next, and the following step starts from those files. A start that
     * installed nothing may have nothing to write.
     */
    private fun leaveOnceSaved() {
        val since = statuses.firstOrNull { it.first == AdBlockerStatus.Installing }?.second ?: 0L
        val version = (fetch.container.extensions.adBlocker.value as AdBlockerStatus.Installed).version
        fetch.leave()
        fetch.await("the engine has saved its add-ons") {
            val saved = engineFile("addonStartup.json.lz4")?.lastModified() ?: 0L
            saved > 0 && saved >= since && System.currentTimeMillis() > saved + QUIET_MS && savedVersion() == version
        }
    }

    /** The version of uBlock Origin in the engine's list of add-ons on disk. */
    private fun savedVersion(): String? {
        val addons = JSONObject(engineFile("extensions.json")?.readText() ?: return null).getJSONArray("addons")
        return (0 until addons.length())
            .map(addons::getJSONObject)
            .find { it.getString("id") == "uBlock0@raymondhill.net" }
            ?.getString("version")
    }

    private fun engineFile(name: String): File? =
        File(instrumentation.targetContext.filesDir, "mozilla").walk().maxDepth(2).find { it.name == name }

    // The page

    private fun assertBlocks() {
        assertEquals(
            "uBlock Origin is installed but does not block in a regular tab",
            BLOCKED,
            onceBlocked(::inRegularTab),
        )
        assertEquals(
            "uBlock Origin is installed but does not block in a private tab",
            BLOCKED,
            onceBlocked(::inPrivateTab),
        )
    }

    /**
     * What [look] sees once that is a clean page, or last. The lists are read, and brought up to date, for some
     * time after a start, and now and then a page keeps its box although its ad is blocked, in either kind of tab.
     */
    private fun onceBlocked(look: () -> String): String {
        val since = SystemClock.uptimeMillis()
        var seen = look()
        while (seen != BLOCKED && SystemClock.uptimeMillis() < since + LISTS_MS) seen = look()
        return seen
    }

    private fun inRegularTab(host: String = PROBE_HOST): String {
        val url = probe(host)
        fetch.open(url)
        // It may be opened dozens of times, and the emulator has no memory for that many tabs.
        fetch.closeOtherTabs()
        return whatShows()
    }

    private fun inPrivateTab(): String {
        val url = probe()
        fetch.openPrivateTab()
        fetch.goTo(site, url)
        assertTrue("the tab is private", fetch.page.isPrivate)
        fetch.closeOtherTabs()
        return whatShows()
    }

    /** Not `localhost` itself, which EasyList exempts from its general hiding rules. */
    private fun probe(host: String = PROBE_HOST) = site.url("/probe?${++visits}").replace("localhost", host)

    private fun whatShows(): String =
        fetch.page.title.also { say("${if (fetch.page.isPrivate) "private" else "regular"} tab: $it") }

    /** In the log of the run, for whoever reads it. */
    private fun say(what: String) {
        Log.i("UBlockUpgradeTest", what)
    }

    private companion object {
        const val NOT_THE_BLOCKER =
            "The network or addons.mozilla.org may have failed, which says nothing about how uBlock Origin blocks: " +
                "run it again. The log (FetchAdBlocker) has the reason."

        /** 24 dp on a phone of 420 dpi. */
        const val HALF_TITLE_PX = 63

        const val PROBE_HOST = "probe.localhost"

        /** What uBlock Origin calls its switch, as it is on and as it is off. */
        const val TURNS_OFF = "Click to disable"
        const val TURNS_ON = "Click to enable"
        const val INSTALL_MS = 180_000L
        const val LISTS_MS = 150_000L

        /** The engine puts off a save by less, so nothing more is to come. */
        const val QUIET_MS = 5_000L

        const val SHOWN = "picture=shown ad=shown box=shown"
        const val BLOCKED = "picture=shown ad=blocked box=blocked"

        /**
         * A picture that must always show, one at an address that the lists block, and a box that they hide.
         * All of it is the page's own site's: Tracking Protection stops real ad hosts in private tabs by itself.
         */
        val PROBE =
            """
            <!doctype html><html lang="en"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width"></head>
            <body><div class="ad_banner">Advertisement</div><script>
            const image = src => new Promise(done => {
                const img = new Image();
                img.onload = () => done(true);
                img.onerror = () => done(false);
                img.src = src;
                document.body.append(img);
            });
            const box = async () => {
                const shows = () => document.querySelector(".ad_banner").offsetHeight > 0;
                for (let i = 0; i < 100 && shows(); i++) await new Promise(done => setTimeout(done, 100));
                return shows();
            };
            Promise.all([image("/pictures/one.svg"), image("/ads/banners/one.svg"), box()]).then(shown => {
                document.title = ["picture", "ad", "box"]
                    .map((name, i) => name + "=" + (shown[i] ? "shown" : "blocked")).join(" ");
            });
            </script></body></html>
            """.trimIndent()
    }
}
