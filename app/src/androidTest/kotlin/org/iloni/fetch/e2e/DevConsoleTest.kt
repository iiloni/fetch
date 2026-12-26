package org.iloni.fetch.e2e

import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.iloni.fetch.R
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.ConsoleEntry
import org.iloni.fetch.core.engine.ConsoleLevel
import org.iloni.fetch.core.engine.ConsoleValue
import org.iloni.fetch.core.engine.DevConsoleEvent
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EvalResult
import org.iloni.fetch.core.engine.NetworkEntry
import org.iloni.fetch.core.engine.NetworkStatus
import org.iloni.fetch.core.engine.SameSite
import org.iloni.fetch.core.engine.StorageArea
import org.iloni.fetch.core.engine.StorageChange
import org.iloni.fetch.core.engine.StorageOutcome
import org.iloni.fetch.core.engine.StorageRead
import org.iloni.fetch.core.engine.StoredCookie
import org.iloni.fetch.core.engine.StoredEntry
import org.iloni.fetch.core.engine.StoredItem
import org.iloni.fetch.core.engine.StoredValueRead
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.zip.GZIPOutputStream
import kotlin.math.abs

/** What the dev console is told of real pages, and that they don't notice. */
@RunWith(AndroidJUnit4::class)
class DevConsoleTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val console get() = fetch.container.engine.devConsole

    /** All that was told of one attachment, by the main thread, for the test's to read. */
    private inner class Watching(
        val session: EngineSession,
    ) {
        @Volatile var events = emptyList<DevConsoleEvent>()
            private set
        val job: Job = CoroutineScope(Dispatchers.Main).launch { console.attach(session).collect { events += it } }

        val entries: List<ConsoleEntry> get() = events.filterIsInstance<DevConsoleEvent.Logged>().flatMap { it.entries }
        val texts: List<String> get() = entries.map { entry -> entry.values.joinToString(" ") { it.text } }

        /** Each request as it was told of last. */
        val requests: List<NetworkEntry>
            get() =
                events
                    .filterIsInstance<DevConsoleEvent.Requested>()
                    .flatMap { it.entries }
                    .associateBy { it.id }
                    .values
                    .toList()

        fun request(path: String) = requests.last { it.url.substringBefore('?').endsWith(path) }

        fun awaitText(text: String) = fetch.await("$text is told, of $texts") { texts.any { text in it } }

        fun awaitDone(path: String): NetworkEntry {
            fetch.await("$path is over") {
                requests.any { it.url.substringBefore('?').endsWith(path) && it.status != NetworkStatus.Pending }
            }
            return request(path)
        }

        fun run(code: String): EvalResult = onMain { console.evaluate(session, code) }

        fun value(code: String): String =
            when (val result = run(code)) {
                is EvalResult.Value -> result.value.text
                is EvalResult.Thrown -> "threw ${result.error.text}"
                else -> "$result"
            }

        fun body(path: String): CapturedText? = onMain { console.readResponseBody(request(path).id) }
    }

    private fun <T> onMain(block: suspend () -> T): T = runBlocking { withContext(Dispatchers.Main) { block() } }

    private fun turn(on: Boolean) =
        runBlocking {
            fetch.container.settings.setDeveloperMode(on)
            fetch.container.settings.setDevConsoleEnabled(on)
        }

    private fun watch(session: EngineSession = checkNotNull(fetch.session)): Watching {
        turn(on = true)
        fetch.await("the console is on") {
            runBlocking {
                fetch.container.settings.settings
                    .first()
            }.isDevConsoleOn
        }
        val watching = Watching(session)
        fetch.await("the page is attached") { DevConsoleEvent.Attached in watching.events }
        return watching
    }

    private fun reload(watching: Watching) {
        val before = watching.events.count { it is DevConsoleEvent.Navigated }
        InstrumentationRegistry.getInstrumentation().runOnMainSync { watching.session.reload() }
        fetch.await("the page is there again") {
            watching.events.count { it is DevConsoleEvent.Navigated } > before &&
                !watching.session.state.value.isLoading
        }
    }

    /** A page that lets nothing run but its own [script], as strict sites do. */
    private fun strictPage(
        script: String,
        path: String = "/",
        body: String = "",
    ): String {
        val html =
            "<!doctype html><meta name='viewport' content='width=device-width'><title>Strict</title>" +
                "<p id='text'>Strict</p>$body<script nonce='own'>$script</script>"
        site.serve(path) {
            FixtureSite.Response(
                headers =
                    mapOf(
                        "Content-Security-Policy" to
                            "default-src 'self'; script-src 'nonce-own'; connect-src *; frame-src *",
                    ),
                body = html.toByteArray(),
            )
        }
        return site.url(path)
    }

    private fun text(
        path: String,
        body: ByteArray,
        type: String = "text/plain",
        headers: Map<String, String> = emptyMap(),
    ) = site.serve(path) { FixtureSite.Response(type = type, headers = headers, body = body) }

    @Test
    fun aStrictPagesConsoleIsToldFromItsFirstScript() {
        val frame = strictPage("console.log('from the frame')", "/frame").replace("localhost", "127.0.0.1")
        fetch.open(
            strictPage(
                "console.warn('first', {user: {name: 'ada'}, go() {}, get secret() { console.log('READ') }});" +
                    "const trap = () => { console.log('TRAPPED'); return [] };" +
                    "console.log('closed', new Proxy({}, {ownKeys: trap, get: trap, getPrototypeOf: trap}));" +
                    "console.log('map', new Map([['k', {a: 1}]]));" +
                    "Promise.reject(new TypeError('nobody waits')); setTimeout(() => { nowhere.to }, 0);",
                body = "<iframe src='$frame'></iframe><button onclick='1'></button>",
            ),
        )
        val watching = watch()
        assertTrue("nothing from before", watching.entries.isEmpty())
        reload(watching)
        watching.awaitText("from the frame")
        watching.awaitText("nowhere is not defined")
        watching.awaitText("nobody waits")
        watching.awaitText("Content Security Policy")

        val first = watching.entries.first { it.values.firstOrNull()?.text == "first" }
        assertEquals(ConsoleLevel.Warning, first.level)
        assertTrue("its line: ${first.source}", first.source.orEmpty().startsWith(site.url("/")))
        assertNull(first.frame)
        assertEquals(
            listOf("user Object", "go ƒ go()", "secret (…)"),
            first.values[1].properties.map { "${it.name} ${it.value.text}" },
        )
        assertTrue("${watching.texts}", "closed Proxy" in watching.texts && "map Map(1)" in watching.texts)
        val framed = watching.entries.single { it.values.firstOrNull()?.text == "from the frame" }
        assertEquals("http://127.0.0.1", framed.frame?.substringBeforeLast(':'))
        assertTrue("no code of the page ran for it", watching.texts.none { "READ" in it || "TRAPPED" in it })
    }

    @Test
    fun typedCodeRunsWhereThePagesPolicyLetsNoneRun() {
        fetch.open(
            strictPage(
                "window.greet = name => 'hi ' + name; try { eval('1') } catch (e) { document.title = 'No eval' }",
            ),
        )
        assertEquals("the policy holds", "No eval", fetch.page.title)
        val page = checkNotNull(fetch.session)
        val watching = watch(page)
        assertEquals("hi ada", watching.value("greet('ada')"))
        assertEquals("2", watching.value("await Promise.resolve(2)"))
        assertEquals("not waited for", "Promise", watching.value("(async () => { await new Promise(() => {}) })()"))
        assertEquals("6", watching.value("let kept = 5; kept + 1"))
        assertEquals("it is still there", "5", watching.value("kept"))
        assertEquals("p#text", watching.value("document.querySelector('p')"))
        assertTrue(watching.value("nowhere").startsWith("threw ReferenceError: nowhere is not defined"))
        assertTrue(watching.value("let = = 2").startsWith("threw SyntaxError"))
        assertEquals(
            listOf(ConsoleValue.Property("a", ConsoleValue(ConsoleValue.Kind.Number, "1"))),
            (watching.run("({a: 1})") as EvalResult.Value).value.properties,
        )
        assertEquals(
            "nothing of it stays",
            "0",
            watching.value("Object.getOwnPropertyNames(window).filter(n => /fetch./.test(n)).length"),
        )
        assertEquals(
            "only while attached",
            EvalResult.Unavailable,
            onMain {
                watching.job.cancel()
                console.evaluate(page, "1")
            },
        )
    }

    @Test
    fun theWindowShowsWhatThePageLogsAndRunsWhatIsTyped() {
        fetch.open(strictPage("console.error('it broke'); window.greet = name => 'hi ' + name"))
        turn(on = true)
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.labelled(R.string.devconsole_title))
        // Nothing from before it was opened.
        fetch.tap(fetch.labelled(R.string.devconsole_reload))
        fetch.awaitShown(fetch.labelled("it broke"))
        fetch.tap(fetch.described(R.string.devconsole_input))
        fetch.type(fetch.described(R.string.devconsole_input), "greet('ada')")
        fetch.tap(fetch.described(R.string.devconsole_run))
        fetch.awaitShown(fetch.labelled("hi ada"))
        fetch.tap(fetch.described(R.string.devconsole_more))
        fetch.tap(fetch.labelled(R.string.library_park))
        val title = fetch.plural(R.plurals.devconsole_title_errors, 1)
        fetch.awaitShown(fetch.described(R.string.library_parked, title))
        assertEquals("Strict", fetch.page.title)
    }

    @Test
    fun theNetworkTabShowsWhatThePageAsksForAndWhatCameBack() {
        text("/api", "{\"name\":\"ada\"}".toByteArray(), "application/json")
        fetch.open(strictPage("fetch('/api')"))
        turn(on = true)
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.labelled(R.string.devconsole_title))
        fetch.tap(fetch.labelled(R.string.devconsole_tab_network))
        fetch.tap(fetch.labelled(R.string.devconsole_reload))
        // The page's own request is there too, though it began before the page did.
        fetch.awaitShown(fetch.labelled("GET /"))
        fetch.tap(fetch.labelled("GET /api"))
        fetch.tap(fetch.labelled(R.string.devconsole_section_response))
        fetch.awaitShown(fetch.labelled("  \"name\": \"ada\""))
        assertEquals("Strict", fetch.page.title)
    }

    /** A page at [path] whose answer sets [cookies]. */
    private fun cookiePage(
        path: String,
        vararg cookies: String,
        body: String = "",
    ): String {
        site.serve(path) {
            FixtureSite.Response(
                headers = mapOf("Set-Cookie" to cookies.joinToString("\r\nSet-Cookie: ")).filterValues { it != "" },
                body = "<!doctype html><title>Keeps</title><p>Keeps</p>$body".toByteArray(),
            )
        }
        return site.url(path)
    }

    private fun Watching.kept(area: StorageArea = StorageArea.Cookies): StorageRead.Kept {
        val read = onMain { console.readStorage(session, area) }
        return read as? StorageRead.Kept ?: throw AssertionError("$area came to $read")
    }

    private fun Watching.cookie(
        name: String,
        path: String = "/",
    ) = kept().entries.filterIsInstance<StoredCookie>().single { it.name == name && it.path == path }

    private fun Watching.change(
        change: StorageChange,
        document: String = kept().document,
    ): StorageOutcome = onMain { console.changeStorage(session, document, change) }

    private fun Watching.replace(
        old: StoredCookie,
        new: StoredCookie,
    ) = change(StorageChange.Put(StorageArea.Cookies, new, old))

    /** The cookies that the site is sent with the next request of the page for [path]. */
    private fun Watching.sentTo(path: String): Set<String> {
        text(path, "x".toByteArray())
        assertEquals("200", value("(await fetch('$path')).status"))
        val header = site.requestsFor(path).last().headers["cookie"]
        return header?.split("; ")?.toSet().orEmpty()
    }

    @Test
    fun cookiesAreChangedOneAtATimeAndKeepWhatElseTheyHave() {
        // The same host has some inside another site too, which are not this page's.
        val embedded =
            cookiePage(
                "/embedded",
                "embedded=1; Secure; SameSite=None",
                "both=1; Secure; SameSite=None; Partitioned",
            )
        val around = cookiePage("/around", body = "<iframe src='$embedded'></iframe>")
        fetch.open(around.replace("localhost", "127.0.0.1"))
        fetch.await("the frame has its cookies") { site.requestsFor("/embedded").isNotEmpty() }
        fetch.open(
            cookiePage(
                "/",
                "session=s3cret; HttpOnly; SameSite=Strict; Max-Age=86400",
                "both=own; Path=/; Secure; HttpOnly; SameSite=None; Partitioned",
                "id=root; Path=/",
                "id=deep; Path=/deep",
                "script=1",
            ),
        )
        val watching = watch()
        assertEquals(
            listOf("both=own", "id=root", "id=deep", "script=1", "session=s3cret"),
            watching.kept().entries.map { "${it.name}=${it.value}" },
        )

        for (name in listOf("session", "both")) {
            val old = watching.cookie(name)
            assertEquals(StorageOutcome.Done, watching.replace(old, old.copy(value = "edited")))
            val new = watching.cookie(name)
            // The engine is told it in seconds, with fractions.
            assertTrue("$old then $new", abs((old.expiresAt ?: 0) - (new.expiresAt ?: 0)) <= 1)
            assertEquals(old.copy(value = "edited", expiresAt = null), new.copy(expiresAt = null))
            assertTrue("$new", new.isHttpOnly)
        }
        assertTrue(watching.cookie("both").isPartitioned && watching.cookie("both").isSecure)
        assertEquals(SameSite.Strict, watching.cookie("session").sameSite)
        assertEquals("script=1; id=root".split("; ").toSet(), watching.value("document.cookie").split("; ").toSet())

        // The engine's own way of removing one takes the first of that name, which is the other.
        assertEquals(
            StorageOutcome.Done,
            watching.change(StorageChange.Delete(StorageArea.Cookies, watching.cookie("id"))),
        )
        assertEquals("deep", watching.cookie("id", "/deep").value)
        val script = watching.cookie("script")
        assertEquals(StorageOutcome.Exists, watching.replace(script, script.copy(name = "session")))
        assertEquals(StorageOutcome.Refused, watching.replace(script, script.copy(domain = "other.example")))
        assertEquals(StorageOutcome.Done, watching.replace(script, script.copy(name = "renamed")))
        val sent = watching.sentTo("/deep/ask")
        assertTrue("$sent", sent.containsAll(listOf("session=edited", "id=deep", "renamed=1")))
        assertTrue("$sent", sent.none { it.startsWith("script=") || it.startsWith("id=root") })

        assertEquals(StorageOutcome.Done, watching.change(StorageChange.Clear(StorageArea.Cookies)))
        assertEquals(emptyList<StoredEntry>(), watching.kept().entries)
        assertEquals(emptySet<String>(), watching.sentTo("/deep/again"))
        // Those inside the other site are still there.
        fetch.open(around.replace("localhost", "127.0.0.1"))
        fetch.await("the frame comes with its cookies") {
            "both=1" in
                site
                    .requestsFor("/embedded")
                    .last()
                    .headers["cookie"]
                    .orEmpty()
        }
    }

    @Test
    fun aPrivateTabHasItsOwnCookiesAloneAndARegularOneItsOwn() {
        fetch.open(cookiePage("/", "who=regular; HttpOnly"))
        val regular = checkNotNull(fetch.session)
        fetch.openPrivateTab()
        fetch.goTo(site, cookiePage("/private", "who=private; HttpOnly"))
        val hidden = watch()
        val old = hidden.cookie("who")
        assertEquals("private", old.value)
        assertEquals(StorageOutcome.Done, hidden.replace(old, old.copy(value = "edited")))
        assertEquals(
            StorageOutcome.Done,
            hidden.change(StorageChange.Put(StorageArea.Cookies, StoredCookie("new", "1", old.domain))),
        )
        assertEquals(setOf("who=edited", "new=1"), hidden.sentTo("/ask/private"))

        val open = watch(regular)
        assertEquals(listOf("who=regular"), open.kept().entries.map { "${it.name}=${it.value}" })
        assertEquals(StorageOutcome.Done, open.replace(open.cookie("who"), open.cookie("who").copy(value = "changed")))
        assertEquals(StorageOutcome.Done, open.change(StorageChange.Clear(StorageArea.Cookies)))
        assertEquals(
            "no more for the private one",
            StorageRead.Unavailable,
            onMain { console.readStorage(hidden.session, StorageArea.Cookies) },
        )
        assertEquals(setOf("who=edited", "new=1"), watch(hidden.session).sentTo("/ask/again"))
    }

    @Test
    fun itemsAreThePagesOwnAndAChangeForAPageThatIsGoneGoesNowhere() {
        // It would have the console believe other things, and has items called as the methods are.
        fetch.open(
            strictPage(
                "if (!localStorage.length) { localStorage.setItem('getItem', 'a');" +
                    "localStorage.setItem('long', 'x'.repeat(70000)); sessionStorage.setItem('step', '1') }" +
                    "Storage.prototype.getItem = Storage.prototype.key = () => 'LIE';",
            ),
        )
        val watching = watch()
        val local = watching.kept(StorageArea.Local)
        assertEquals(
            listOf(StoredItem("getItem", "a"), StoredItem("long", "x".repeat(1024), isCut = true)),
            local.entries,
        )
        assertEquals(listOf(StoredItem("step", "1")), watching.kept(StorageArea.Session).entries)
        val long = onMain { console.readStoredValue(watching.session, local.document, StorageArea.Local, "long") }
        assertEquals(StoredValueRead.Found(CapturedText("x".repeat(64 * 1024), isCut = true)), long)
        val none = onMain { console.readStoredValue(watching.session, local.document, StorageArea.Local, "none") }
        assertEquals(StoredValueRead.Deleted, none)

        val put = StorageChange.Put(StorageArea.Local, StoredItem("length", "7"), StoredItem("getItem", "a"))
        assertEquals(StorageOutcome.Done, watching.change(put))
        assertEquals(
            listOf("length" to "7"),
            watching
                .kept(StorageArea.Local)
                .entries
                .map { it.name to it.value }
                .take(1),
        )
        val big = StorageChange.Put(StorageArea.Local, StoredItem("big", "x".repeat(6_000_000)))
        assertEquals(StorageOutcome.Full, watching.change(big))

        reload(watching)
        val gone = onMain { console.readStoredValue(watching.session, local.document, StorageArea.Local, "long") }
        assertEquals(StoredValueRead.Gone, gone)
        assertEquals(
            "the same address, but another page",
            StorageOutcome.Gone,
            watching.change(StorageChange.Clear(StorageArea.Local), local.document),
        )
        assertEquals(StorageOutcome.Gone, watching.change(StorageChange.Clear(StorageArea.Cookies), local.document))
        assertEquals(listOf("length", "long"), watching.kept(StorageArea.Local).entries.map { it.name })
        assertEquals(StorageOutcome.Done, watching.change(StorageChange.Clear(StorageArea.Local)))
        assertEquals("0", watching.value("Object.keys(localStorage).length"))
    }

    @Test
    fun theStorageTabChangesACookieOfThePage() {
        fetch.open(cookiePage("/", "login=before; HttpOnly"))
        turn(on = true)
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.labelled(R.string.devconsole_title))
        fetch.tap(fetch.labelled(R.string.devconsole_tab_storage))
        fetch.tap(fetch.labelled("login"))
        fetch.tap(fetch.described(R.string.devconsole_storage_value))
        fetch.type(fetch.described(R.string.devconsole_storage_value), "after")
        fetch.tap(fetch.labelled(R.string.devconsole_storage_save))
        fetch.awaitShown(fetch.labelled("after"))
        // Loaded again, the page sends it, and sets its own anew.
        fetch.tap(fetch.described(R.string.devconsole_more))
        fetch.tap(fetch.labelled(R.string.devconsole_reload))
        fetch.await("the site is sent the new one") { site.requestsFor("/").last().headers["cookie"] == "login=after" }
        fetch.awaitShown(fetch.labelled("before"))
    }

    /** Touches there are the system's while its bar is up, which only Android itself can show. */
    @Test
    fun parkedItsHandleHasTheStatusBarsPlaceAndNothingMoves() {
        fetch.open(strictPage("onresize = () => { document.title = 'Moved' }"))
        turn(on = true)
        val handle = fetch.described(R.string.library_parked, fetch.string(R.string.devconsole_title))
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.labelled(R.string.devconsole_title))
        val back =
            mapOf(
                "a tap" to { fetch.tapPage(0.5f, IN_STATUS_BAR) },
                "a pull" to { fetch.dragPage(IN_STATUS_BAR, 0.5f) },
            )
        for ((what, act) in back) {
            fetch.await("the status bar has its touches") { !fetch.hasTouchesAt(0.5f, IN_STATUS_BAR) }
            fetch.tap(fetch.described(R.string.devconsole_more))
            fetch.tap(fetch.labelled(R.string.library_park))
            fetch.awaitShown(handle)
            fetch.await("the status bar is out of the way") { fetch.hasTouchesAt(0.5f, IN_STATUS_BAR) }
            act()
            fetch.await("$what brings the console back") {
                fetch.shows(fetch.described(R.string.devconsole_input))
            }
        }
        fetch.await("the status bar is back") { !fetch.hasTouchesAt(0.5f, IN_STATUS_BAR) }
        assertEquals("Strict", fetch.page.title)
    }

    /** Also that a response reaches the page as it comes, whole, whatever is kept of it. */
    @Test
    fun requestsAreToldWithWhatTheySentAndGot() {
        val held = CountDownLatch(1)
        val zipped =
            ByteArrayOutputStream().also { out ->
                GZIPOutputStream(out).use { it.write("{\"name\":\"ada\"}".toByteArray()) }
            }
        text(
            "/api",
            zipped.toByteArray(),
            "application/json",
            mapOf(
                "Content-Encoding" to "gzip",
                "Set-Cookie" to "s=1; HttpOnly",
            ),
        )
        text("/long", ByteArray(LONG) { 'a'.code.toByte() })
        site.serve("/moved") { FixtureSite.Response("302 Found", headers = mapOf("Location" to "/api")) }
        site.serve("/slow") {
            FixtureSite.Response(type = "text/plain", body = "begin ".toByteArray(), announcedLength = 9) {
                held.await()
                "end".toByteArray()
            }
        }
        fetch.open(strictPage("", body = ""))
        val watching = watch()
        // One that nobody listens at any more; the engine asks for nothing at a port it knows to be another service's.
        val closedPort = ServerSocket(0).use { it.localPort }
        val script =
            """
            (async () => {
                window.got = {};
                got.api = (await (await fetch('/api')).json()).name;
                got.long = (await (await fetch('/long')).text()).length;
                got.moved = (await fetch('/moved', {method: 'POST', body: 'hello'})).url;
                await fetch('http://localhost:$closedPort/refused').catch(() => {});
                await fetch('https://itisatracker.org/a.js', {mode: 'no-cors'}).catch(() => {});
                const stop = new AbortController();
                const stopped = fetch('/slow?stopped', {signal: stop.signal}).then(it => it.text()).catch(() => {});
                setTimeout(() => stop.abort(), 500);
                await stopped;
                const reader = (await fetch('/slow')).body.getReader();
                got.begin = new TextDecoder().decode((await reader.read()).value);
                document.title = 'Begun';
                got.end = new TextDecoder().decode((await reader.read()).value);
                document.title = 'Ended';
            })()
            """.trimIndent()
        assertEquals("Promise", watching.value(script))
        fetch.await("the slow one has begun") { fetch.page.title == "Begun" }
        assertEquals("begin ", watching.value("got.begin"))
        assertEquals(NetworkStatus.Pending, watching.requests.last().status)
        held.countDown()
        fetch.await("and ended") { fetch.page.title == "Ended" }
        assertEquals(
            "ada $LONG ${site.url("/api")} end",
            watching.value("[got.api, got.long, got.moved, got.end].join(' ')"),
        )

        val api = watching.awaitDone("/api")
        assertEquals(200, api.statusCode)
        assertEquals("application/json", api.mimeType)
        assertTrue(
            api.responseHeaders.any {
                it.name.equals("set-cookie", ignoreCase = true) &&
                    it.value.startsWith("s=1")
            },
        )
        assertTrue(api.requestHeaders.any { it.name.equals("host", ignoreCase = true) })
        assertTrue("$api", checkNotNull(api.responseSize) > 0 && checkNotNull(api.durationMs) >= 0)
        assertEquals("decoded", CapturedText("{\"name\":\"ada\"}"), watching.body("/api"))
        assertEquals(CapturedText("a".repeat(64 * 1024), isCut = true), watching.body("/long"))

        val moved = watching.request("/moved")
        assertEquals("POST", moved.method)
        assertEquals(CapturedText("hello"), moved.payload)
        assertEquals(302, moved.statusCode)
        assertEquals(NetworkStatus.Redirected(site.url("/api")), moved.status)
        assertEquals(NetworkStatus.Failed("NS_ERROR_CONNECTION_REFUSED"), watching.awaitDone("/refused").status)
        assertEquals(NetworkStatus.BlockedAsTracker, watching.awaitDone("/a.js").status)
        assertEquals(NetworkStatus.Cancelled, watching.requests.single { it.url.endsWith("?stopped") }.status)
    }

    @Test
    fun onlyTheAttachedTabIsToldOfBesideAnotherAndInPrivate() {
        listOf("left", "right", "private").forEach { text("/who/$it", "x".toByteArray()) }

        fun page(name: String) =
            strictPage(
                "console.log('I am $name'); setInterval(() => { console.log('$name'); fetch('/who/$name').catch(() => {}) }, 200)",
                "/$name",
            )
        val left = page("left")
        val right = page("right")
        fetch.open(left)
        val leftSession = checkNotNull(fetch.session)
        val leftTab = checkNotNull(fetch.container.browser.tabs.value.activeTabId)
        fetch.open(right)
        val rightSession = checkNotNull(fetch.session)
        fetch.resizeDisplay(width = 1840, height = 2208, density = 420)
        fetch.await("both are on screen") {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                fetch.container.browser.openInSplit(leftTab, SplitSlot.First)
            }
            fetch.container.browser.tabs.value.split != null
        }

        fun assertOnly(
            watching: Watching,
            name: String,
        ) {
            reload(watching)
            watching.awaitText("I am $name")
            fetch.await("its requests are told") { watching.requests.count { it.url.endsWith("/who/$name") } >= 5 }
            assertEquals(emptyList<String>(), watching.texts.filterNot { it.endsWith(name) })
            assertEquals(emptyList<String>(), watching.requests.map { it.url }.filterNot { it.endsWith(name) })
        }
        val onLeft = watch(leftSession)
        assertOnly(onLeft, "left")
        val onRight = watch(rightSession)
        assertOnly(onRight, "right")
        assertTrue("one at a time", onLeft.job.isCompleted)

        fetch.openPrivateTab()
        val hidden = page("private")
        fetch.goTo(site, hidden)
        fetch.await("the private page is at work") { site.requestsFor("/who/private").size >= 5 }
        assertEquals("the regular one is still attached", "2", onRight.value("1 + 1"))
        assertTrue(onRight.requests.none { "private" in it.url } && onRight.texts.none { "private" in it })
        assertOnly(watch(), "private")
    }

    /**
     * As sites and their error reporters do: this one keeps the console's functions and puts its own in their place.
     * It says in its title how it fares, and whether a function it left alone is the engine's own.
     */
    @Test
    fun aPageGoesOnAsItWasOnceTheConsoleIsTurnedOff() {
        fetch.open(
            strictPage(
                "const kept = console.warn, theirs = console.error; let reported;" +
                    "console.error = (...values) => { reported = values[0]; theirs.apply(console, values) };" +
                    "setInterval(() => { try { kept('kept'); console.log('plain'); console.error('error');" +
                    "document.title = (console.debug + '').split('(')[0] + ' ' + reported } " +
                    "catch (e) { document.title = 'broken ' + e } }, 100)",
            ),
        )
        fetch.await("the page is itself: ${fetch.page.title}") { fetch.page.title == UNTOUCHED }
        val watching = watch()
        reload(watching)
        listOf("kept", "plain", "error").forEach(watching::awaitText)
        assertFalse("and is looked at", fetch.page.title == UNTOUCHED)

        turn(on = false)
        fetch.await("the attachment has ended") { watching.job.isCompleted }
        val told = watching.events.size
        fetch.await("the page has its own console back") { fetch.page.title == UNTOUCHED }
        fetch.staysTrue("it works without the helper: ${fetch.page.title}", 5_000) { fetch.page.title == UNTOUCHED }
        assertEquals("nothing more was told", told, watching.events.size)

        fetch.open(strictPage("document.title = 'New: ' + console.log", "/new"))
        assertTrue(fetch.page.title, fetch.page.title.startsWith("New: function log()"))
    }

    /** Gecko ends an idle helper after half a minute, which must not happen to this one. */
    @Test
    fun itStillListensAfterAWhileInWhichNothingHappened() {
        fetch.open(strictPage(""))
        val watching = watch()
        fetch.staysTrue("nothing happens", IDLE_MS) { watching.entries.isEmpty() }
        assertEquals("3", watching.value("console.log('awake'); 1 + 2"))
        watching.awaitText("awake")
        assertFalse(DevConsoleEvent.Interrupted in watching.events)
    }

    @Test
    fun aDownloadIsSavedWholeWhileAttached() {
        val contents = ByteArray(300_000) { 'x'.code.toByte() }
        val name = "e2e-console-${System.currentTimeMillis()}.txt"
        text("/$name", contents, headers = mapOf("Content-Disposition" to "attachment"))
        fetch.open(strictPage(""))
        val watching = watch()
        watching.run("location.href = '/$name'")
        val downloads = fetch.container.downloadManager
        fetch.tap(fetch.labelled(R.string.download_confirm_download))
        fetch.await("the download has ended") {
            runBlocking { downloads.items.first() }.singleOrNull()?.status?.isFinished == true
        }
        val item = runBlocking { downloads.items.first() }.single()
        assertEquals(DownloadStatus.Completed, item.status)
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val saved = resolver.openInputStream(checkNotNull(item.destinationUri).toUri())?.use { it.readBytes() }
        assertArrayEquals("the file is what the site sent", contents, saved)
        assertFalse(watching.request("/$name").hasResponseBody)
        assertEquals("the page is still there", site.url("/"), fetch.page.url)
    }

    @Test
    fun soundAndEventsReachThePageAsTheyCome() {
        val held = CountDownLatch(1)
        text("/sound.wav", silence(seconds = 2), "audio/wav")
        site.serve("/events") {
            FixtureSite.Response(
                type = "text/event-stream",
                body = "data: one\n\n".toByteArray(),
                announcedLength = 22,
            ) {
                held.await()
                "data: two\n\n".toByteArray()
            }
        }
        fetch.open(strictPage(""))
        val watching = watch()
        watching.run(
            "new EventSource('/events').onmessage = ({ data }) => { document.title += ' ' + data; }",
        )
        fetch.await("the first event is there while the second is held back") { fetch.page.title == "Strict one" }
        held.countDown()
        fetch.await("and then the second") { fetch.page.title.startsWith("Strict one two") }
        assertEquals(
            "2",
            watching.value(
                "await new Promise((done, fail) => { const sound = new Audio('/sound.wav'); " +
                    "sound.onerror = () => fail(sound.error); " +
                    "sound.oncanplaythrough = () => done(sound.duration) })",
            ),
        )
        assertTrue(watching.requests.none { it.hasResponseBody })
    }

    /** A WAV file of 8 bits at 8 kHz. */
    private fun silence(seconds: Int): ByteArray {
        val size = seconds * RATE
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header
            .put("RIFF".toByteArray())
            .putInt(36 + size)
            .put("WAVEfmt ".toByteArray())
            .putInt(16)
        header
            .putShort(1)
            .putShort(1)
            .putInt(RATE)
            .putInt(RATE)
            .putShort(1)
            .putShort(8)
        header.put("data".toByteArray()).putInt(size)
        return header.array() + ByteArray(size) { 0x80.toByte() }
    }

    private companion object {
        /** A share of the screen's height, well within its status bar. */
        const val IN_STATUS_BAR = 0.01f
        const val RATE = 8_000
        const val LONG = 1_000_000
        const val IDLE_MS = 45_000L

        /** The title of the page that looks after itself. */
        const val UNTOUCHED = "function debug error"
    }
}
