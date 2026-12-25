package org.iloni.fetch.e2e

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.R
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** A page's layout across a fold: the one it was loaded in, until the tab goes somewhere else. */
@RunWith(AndroidJUnit4::class)
class UnfoldedLayoutTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    @Test
    fun anOpenPageKeepsItsLayoutWhenTheDeviceUnfolds() {
        fetch.open(page("/"))
        awaitLayout("mobile 411")
        unfold()
        fetch.await("the page has its new room: ${fetch.page.title}") { !fetch.page.title.endsWith(" 411") }
        fetch.staysTrue("the page is still a mobile one: ${fetch.page.title}", 3_000) {
            fetch.page.title == "mobile 701"
        }
    }

    @Test
    fun anOpenPageKeepsItsLayoutWhenTheDeviceFolds() {
        unfoldedFirst()
        fetch.open(page("/second"))
        awaitLayout("desktop 980")
        fold()
        fetch.staysTrue("the page is still a desktop one: ${fetch.page.title}", 3_000) {
            fetch.page.title == "desktop 980"
        }
    }

    @Test
    fun probe() {
        fetch.open(page("/one"))
        note("opened /one")
        fetch.goTo(site, page("/two"))
        note("typed /two")
        unfold()
        note("unfolded")
        step("anchor") { fetch.tapPage(0.5f, 0.05f) }
        step("pushState") { fetch.tapPage(0.5f, 0.15f) }
        step("back over pushState") { fetch.goBack() }
        step("back over anchor") { fetch.goBack() }
        step("script reload") { fetch.tapPage(0.5f, 0.25f) }
        step("back to /one") { fetch.goBack() }
        step("link to /three") {
            page("/three")
            fetch.tapPage(0.5f, 0.35f)
        }
        step("script back") { fetch.tapPage(0.5f, 0.45f) }
        fold()
        note("folded")
        step("204 link") {
            site.serve("/nothing") { FixtureSite.Response(status = "204 No Content") }
            fetch.tapPage(0.5f, 0.55f)
        }
        step("user reload") { fetch.session!!.let { s -> onMain { s.reload() } } }
        error("probe over")
    }

    private fun onMain(action: () -> Unit) =
        androidx.test.platform.app.InstrumentationRegistry
            .getInstrumentation()
            .runOnMainSync(action)

    private fun step(
        name: String,
        action: () -> Unit,
    ) {
        Log.i("FET134", ">>> $name")
        action()
        Thread.sleep(3_000)
        note(name)
    }

    private fun note(name: String) {
        val asked = site.requests.map { it.path + if ("Android" in it.headers["user-agent"].orEmpty()) " m" else " d" }
        Log.i("FET134", "=== after $name: ${fetch.page.title} | asked $asked | ${fetch.page}")
    }

    private fun unfoldedFirst() {
        fetch.open(page("/first"))
        unfold()
    }

    private fun awaitLayout(layout: String) = fetch.await("the layout is $layout") { fetch.page.title == layout }

    private fun unfold() {
        fetch.resizeDisplay(width = 1840, height = 2208, density = 420)
        fetch.awaitShown(fetch.described(R.string.bar_menu))
    }

    private fun fold() = fetch.resizeDisplay(width = 1080, height = 2400, density = 420)

    private fun page(path: String): String {
        val html =
            """
            <!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1">
            <style>body { margin: 0; height: 100vh } a { position: absolute; left: 0; right: 0; height: 9vh; background: #ccc }</style></head><body>
            <a style="top: 0" href="#part">anchor</a>
            <a style="top: 10vh" onclick="history.pushState(0, '', '/pushed'); return false" href="#">push</a>
            <a style="top: 20vh" onclick="location.reload(); return false" href="#">reload</a>
            <a style="top: 30vh" href="/three">three</a>
            <a style="top: 40vh" onclick="history.back(); return false" href="#">back</a>
            <a style="top: 50vh" href="/nothing">nothing</a>
            <script>
            onpageshow = e => { if (e.persisted) document.body.dataset.cached = 1 };
            setInterval(() => {
                const now = (/Android/.test(navigator.userAgent) ? 'mobile ' : 'desktop ') +
                    document.documentElement.clientWidth + (document.body.dataset.cached ? ' cached' : '');
                if (document.title !== now) document.title = now;
            }, 50)</script></body></html>
            """.trimIndent()
        site.serve(
            path,
        ) { FixtureSite.Response(headers = mapOf("Cache-Control" to "no-cache"), body = html.toByteArray()) }
        return site.url(path)
    }
}
