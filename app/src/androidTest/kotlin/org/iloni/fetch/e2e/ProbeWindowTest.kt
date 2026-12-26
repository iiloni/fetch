package org.iloni.fetch.e2e

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProbeWindowTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private fun say(what: String) = Log.i("FetchProbe", what)

    @Test
    fun probe() {
        val w = site.page("/w", "Window", "Window").replace("localhost", "127.0.0.1")
        val same = site.page("/w", "Window", "Window")
        val v = site.page("/v", "Second", "Second").replace("localhost", "127.0.0.1")
        val selfish =
            site
                .page("/selfish", "Selfish", "Selfish<script>setInterval(() => window.focus(), 700)</script>")
                .replace("localhost", "127.0.0.1")
        val back =
            site
                .page("/back", "Back", "<button class='all' onclick='opener.focus()'>Go</button>", STYLE)
                .replace("localhost", "127.0.0.1")
        val cases =
            listOf(
                "reuse other url" to ("w = window.open('$w', 'n')" to "window.open('$v', 'n')"),
                "reuse same url" to ("w = window.open('$w', 'n')" to "window.open('$w', 'n')"),
                "reuse empty url" to ("w = window.open('$w', 'n')" to "window.open('', 'n')"),
                "reuse with focus" to ("w = window.open('$w', 'n')" to "window.open('$v', 'n').focus()"),
                "features" to ("w = window.open('$w', 'n', 'width=500')" to "window.open('$v', 'n', 'width=500')"),
                "focus only" to ("w = window.open('$w')" to "w.focus()"),
                "focus only same origin" to ("w = window.open('$same')" to "w.focus()"),
                "focus late 1s" to ("w = window.open('$w')" to "setTimeout(() => w.focus(), 1000)"),
                "location" to ("w = window.open('$w')" to "w.location = '$v'"),
                "location late 6s" to ("w = window.open('$w')" to "setTimeout(() => w.location = '$v', 6000)"),
                "reuse late 6s" to ("w = window.open('$w', 'n')" to "setTimeout(() => window.open('$v', 'n'), 6000)"),
                "link" to ("w = window.open('$w', 'n')" to "a.click()"),
                "nothing, window focuses itself" to ("w = window.open('$selfish')" to "1"),
                "window focuses its opener" to ("w = window.open('$back')" to "w.focus()"),
                "no tap" to ("w = window.open('$w'); setInterval(() => w.focus(), 900)" to ""),
            )
        for ((index, case) in cases.withIndex()) {
            runCatching { probe(index, case.first, case.second, v) }
                .onFailure { say("!!! ${case.first} failed: ${it.message}") }
        }
        fail(fetch.shell("logcat -d -v time -s FetchProbe:I"))
    }

    private fun probe(
        index: Int,
        name: String,
        scripts: Pair<String, String>,
        v: String,
    ) {
        val browser = fetch.container.browser
        run {
            val (first, second) = scripts
            val page =
                site.page(
                    "/case$index",
                    "Case $index",
                    "<a id='a' target='n' href='$v'></a><button class='all' id='b'>Go</button><script>let w, n = 0;" +
                        "const a = document.getElementById('a');" +
                        "document.getElementById('b').onclick = () => { if (n++) { $second } else { $first } }</script>",
                    STYLE,
                )
            say("=== $name: opening")
            fetch.open(page)
            val opener = checkNotNull(browser.tabs.value.activeTabId)
            fetch.tapPage(0.5f, 0.3f)
            fetch.await("the window is a tab") {
                browser.tabs.value.activeTabId != opener && fetch.page.title.isNotEmpty() && !fetch.page.isLoading
            }
            if ("its opener" in name) {
                fetch.awaitPage(fetch.page.url)
                say("--- $name: tap in the window")
                fetch.tapPage(0.5f, 0.3f)
                Thread.sleep(2000)
            }
            InstrumentationRegistry.getInstrumentation().runOnMainSync { browser.selectTab(opener) }
            fetch.awaitPage(page)
            say("--- $name: back at the page")
            Thread.sleep(1500)
            if (second.isNotEmpty()) {
                say("--- $name: second tap")
                fetch.tapPage(0.5f, 0.3f)
            }
            Thread.sleep(if ("6s" in name) 9000 else 3000)
            say("--- $name: active is opener=${browser.tabs.value.activeTabId == opener} tabs=${browser.tabs.value.tabs.size}")
            fetch.closeOtherTabs()
        }
    }

    private companion object {
        const val STYLE = ".all { position: fixed; inset: 0; width: 100%; height: 60%; border: 0; background: #DDD }"
    }
}
