package org.iloni.fetch.core.engine.gecko

import androidx.compose.ui.geometry.Rect
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.engine.LinkPreviews
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

@RunWith(AndroidJUnit4::class)
class LinkPreviewHelperTest {
    /** Answers installs and removals only when the test says so. */
    private class FakeExtension : LinkPreviewHelper.Extension {
        val asked = mutableListOf<String>()
        val delegates = mutableMapOf<GeckoSession, WebExtension.MessageDelegate>()
        private var onFound: ((Boolean) -> Unit)? = null
        private var onInstalled: ((Boolean) -> Unit)? = null
        private var onUninstalled: (() -> Unit)? = null

        override fun find(onDone: (Boolean) -> Unit) {
            asked += "find"
            onFound = onDone
        }

        override fun install(onDone: (Boolean) -> Unit) {
            asked += "install"
            onInstalled = onDone
        }

        override fun uninstall(onDone: () -> Unit) {
            asked += "uninstall"
            onUninstalled = onDone
        }

        override fun listen(
            session: GeckoSession,
            delegate: WebExtension.MessageDelegate?,
        ) {
            if (delegate == null) delegates -= session else delegates[session] = delegate
        }

        fun found(isThere: Boolean) = onFound!!.also { onFound = null }(isThere)

        fun installed(worked: Boolean = true) = onInstalled!!.also { onInstalled = null }(worked)

        fun uninstalled() = onUninstalled!!.also { onUninstalled = null }()
    }

    private class FakePort : WebExtension.Port() {
        val told = mutableListOf<String>()
        lateinit var page: WebExtension.PortDelegate

        override fun postMessage(message: JSONObject) {
            told += message.getString("links")
        }

        override fun setDelegate(delegate: WebExtension.PortDelegate?) {
            if (delegate != null) page = delegate
        }
    }

    private val extension = FakeExtension()
    private val helper = LinkPreviewHelper(extension)
    private val session = GeckoSession()
    private val taps = mutableListOf<ReportedTap>()

    private fun attach() {
        helper.attach(session) { taps += it }
        helper.setOffered(session, true)
    }

    private fun page() = FakePort().also { extension.delegates.getValue(session).onConnect(it) }

    private fun tap(url: String = LINK) =
        JSONObject()
            .put("url", url)
            .put("newWindow", false)
            .put("referrer", true)
            .put("left", 10)
            .put("top", 20)
            .put("right", 110)
            .put("bottom", 40)
            .put("width", 400)

    @Test
    fun nothingIsInstalledWhileLinksOpenAsUsual() {
        attach()
        helper.set(LinkPreviews.Off)
        extension.found(false)
        helper.set(LinkPreviews.Off)
        assertEquals("looked for once", listOf("find"), extension.asked)
        assertTrue(extension.delegates.isEmpty())
    }

    @Test
    fun oneLeftByAnEarlierRunIsRemoved() {
        attach()
        helper.set(LinkPreviews.Off)
        extension.found(true)
        assertEquals(listOf("find", "uninstall"), extension.asked)
        extension.uninstalled()
        helper.set(LinkPreviews.All)
        extension.installed()
        assertEquals(listOf("all"), page().told)
    }

    @Test
    fun oneThatIsWantedByTheTimeItIsFoundIsKept() {
        attach()
        helper.set(LinkPreviews.Off)
        helper.set(LinkPreviews.All)
        extension.found(true)
        assertEquals("never removed", listOf("find", "install"), extension.asked)
        extension.installed()
        assertEquals(listOf("all"), page().told)
    }

    @Test
    fun aPageIsToldWhichLinksToHandOverAndEveryChange() {
        attach()
        helper.set(LinkPreviews.OtherSites)
        extension.installed()
        val page = page()
        helper.set(LinkPreviews.All)
        assertEquals(listOf("other", "all"), page.told)
        page.page.onPortMessage(tap(), page)
        assertEquals(LINK, taps.single().url)

        helper.set(LinkPreviews.Off)
        assertEquals("off", page.told.last())
        page.page.onPortMessage(tap(), page)
        assertEquals("a tap already on its way is not previewed", 1, taps.size)
        assertEquals(listOf("install", "uninstall"), extension.asked)
    }

    @Test
    fun aSessionThatOffersNoPreviewsHandsNothingOver() {
        helper.attach(session) { taps += it }
        helper.set(LinkPreviews.All)
        extension.installed()
        val page = page()
        assertEquals(listOf("off"), page.told)
        page.page.onPortMessage(tap(), page)
        assertTrue(taps.isEmpty())

        helper.setOffered(session, true)
        assertEquals(listOf("off", "all"), page.told)
    }

    @Test
    fun aPreviewKeepsLinksForANewTabWhateverIsPreviewed() {
        helper.attach(session) { taps += it }
        helper.set(LinkPreviews.Off)
        extension.found(false)
        helper.setKeepsTabLinks(session, true)
        extension.installed()
        val page = page()
        helper.set(LinkPreviews.All)
        assertEquals(listOf("tabs", "tabs"), page.told)
        page.page.onPortMessage(tap(), page)
        assertEquals(LINK, taps.single().url)

        // Kept as a tab, it goes by the setting.
        helper.setOffered(session, true)
        helper.setKeepsTabLinks(session, false)
        assertEquals("all", page.told.last())
        helper.set(LinkPreviews.Off)
        assertEquals("off", page.told.last())
        page.page.onPortMessage(tap(), page)
        assertEquals(1, taps.size)
        assertEquals("it stays for the next one", listOf("find", "install"), extension.asked)
    }

    @Test
    fun aPreviewOpenedWhileOneIsLookedForKeepsIt() {
        helper.attach(session) { taps += it }
        helper.set(LinkPreviews.Off)
        helper.setKeepsTabLinks(session, true)
        extension.found(true)
        assertEquals("brought up to date, never removed", listOf("find", "install"), extension.asked)
        extension.installed()
        assertEquals(listOf("tabs"), page().told)
    }

    @Test
    fun aQuickChangeOfMindEndsWhereItShould() {
        attach()
        helper.set(LinkPreviews.All)
        helper.set(LinkPreviews.Off)
        assertEquals("one at a time", listOf("install"), extension.asked)
        extension.installed()
        assertEquals(listOf("install", "uninstall"), extension.asked)
        helper.set(LinkPreviews.OtherSites)
        extension.uninstalled()
        assertEquals(listOf("install", "uninstall", "install"), extension.asked)
        extension.installed()
        assertNotNull(extension.delegates[session])
        assertEquals(listOf("other"), page().told)
    }

    @Test
    fun aFailedInstallIsTriedAgainWithTheNextChange() {
        attach()
        helper.set(LinkPreviews.All)
        extension.installed(worked = false)
        assertTrue(extension.delegates.isEmpty())
        helper.set(LinkPreviews.OtherSites)
        assertEquals(listOf("install", "install"), extension.asked)
    }

    @Test
    fun aClosedSessionAndAGonePageAreLetGo() {
        attach()
        helper.set(LinkPreviews.All)
        extension.installed()
        val gone = page()
        gone.page.onDisconnect(gone)
        helper.set(LinkPreviews.OtherSites)
        assertEquals(listOf("all"), gone.told)
        gone.page.onPortMessage(tap(), gone)
        assertTrue(taps.isEmpty())
        helper.detach(session)
        assertTrue(extension.delegates.isEmpty())
    }

    @Test
    fun aPagesWordIsCheckedBeforeItIsTaken() {
        for (nonsense in listOf(
            null,
            "a string",
            JSONObject(),
            tap("javascript:alert(1)"),
            tap("intent://x#Intent;end"),
        )) {
            assertNull("$nonsense", reportedTap(nonsense))
        }
        for (broken in listOf(tap().put("width", 0), tap().put("right", -5), tap().apply { remove("top") })) {
            val reported = reportedTap(broken)!!
            assertEquals(LINK, reported.url)
            assertNull("$broken", reported.boundsIn(0f, 0f, widthPx = 800))
        }
    }

    @Test
    fun aLinksPlaceGoesFromThePagesPixelsToTheScreens() {
        assertEquals(
            Rect(70f, 140f, 270f, 180f),
            reportedTap(tap())!!.boundsIn(left = 50f, top = 100f, widthPx = 800),
        )
    }

    @Test
    fun thePackagedExtensionIsTheOneAskedFor() {
        val assets = ApplicationProvider.getApplicationContext<android.content.Context>().assets
        val folder = LinkPreviewHelper.LOCATION.removePrefix("resource://android/assets/")
        val manifest = JSONObject(assets.open(folder + "manifest.json").bufferedReader().readText())
        assertEquals(
            LinkPreviewHelper.ID,
            manifest.getJSONObject("browser_specific_settings").getJSONObject("gecko").getString("id"),
        )
        val script = assets.open(folder + "links.js").bufferedReader().readText()
        assertTrue(script.contains("\"${LinkPreviewHelper.NATIVE_APP}\""))
    }

    private companion object {
        const val LINK = "https://link.example/page"
    }
}
