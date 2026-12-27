package org.iloni.fetch.core.engine.gecko

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.ConsoleValue
import org.iloni.fetch.core.engine.DevConsoleEvent
import org.iloni.fetch.core.engine.EvalResult
import org.iloni.fetch.core.engine.StorageArea
import org.iloni.fetch.core.engine.StorageChange
import org.iloni.fetch.core.engine.StorageOutcome
import org.iloni.fetch.core.engine.StorageRead
import org.iloni.fetch.core.engine.StoredItem
import org.iloni.fetch.core.engine.StoredValueRead
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoSession

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class DevConsoleHelperTest {
    /** The extension's side: installs and removals wait for the test only when it says so. */
    private class FakeExtension : DevConsoleHelper.Extension {
        val asked = mutableListOf<String>()
        val claimed = mutableSetOf<GeckoSession>()
        val told = mutableListOf<JSONObject>()
        var installs = true
        var gate: CompletableDeferred<Unit>? = null
        lateinit var connection: DevConsoleHelper.Connection

        override suspend fun remove() {
            asked += "remove"
            gate?.await()
        }

        override suspend fun install(connection: DevConsoleHelper.Connection): Boolean {
            asked += "install"
            gate?.await()
            this.connection = connection
            if (installs) connect()
            return installs
        }

        override fun claim(
            session: GeckoSession,
            isClaimed: Boolean,
        ) {
            if (isClaimed) claimed += session else claimed -= session
        }

        fun connect() = connection.onConnect { told += it }

        fun say(
            type: String,
            fill: JSONObject.() -> Unit = {},
        ) = connection.onMessage(JSONObject().put("type", type).apply(fill))

        fun last(type: String) = told.last { it.getString("type") == type }
    }

    private val extension = FakeExtension()
    private val session = GeckoSession()
    private val seen = mutableListOf<DevConsoleEvent>()

    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun test(body: suspend TestScope.(DevConsoleHelper) -> Unit) =
        runTest(dispatcher) { body(DevConsoleHelper(backgroundScope)) }

    private fun TestScope.attach(
        helper: DevConsoleHelper,
        to: GeckoSession = session,
        into: MutableList<DevConsoleEvent> = seen,
    ): Job = backgroundScope.launch { helper.attach(to).collect { into += it } }

    /** The extension has found the tab of the last session it was told to attach to. */
    private fun attached() =
        extension.last("attach").getInt("id").also { id ->
            extension.say("attached") { put("id", id) }
        }

    private fun logged(id: Int) =
        extension.say("console") {
            put("id", id)
            put("entries", JSONArray().put(JSONObject().put("level", "log").put("values", JSONArray())))
        }

    @Test
    fun nothingIsInstalledWhileItIsOffAndOneLeftBehindIsRemoved() =
        test { helper ->
            helper.setEnabled(false)
            assertTrue("the engine has not started", extension.asked.isEmpty())
            helper.start(extension)
            helper.setEnabled(false)
            assertEquals("looked for once", listOf("remove"), extension.asked)

            assertTrue("it ends at once", attach(helper).isCompleted)
            assertEquals(EvalResult.Unavailable, helper.evaluate(session, "1"))
            assertTrue(extension.claimed.isEmpty() && seen.isEmpty())
        }

    @Test
    fun turnedOnBeforeTheEngineStartsItIsInstalledThen() =
        test { helper ->
            helper.setEnabled(true)
            assertTrue(extension.asked.isEmpty())
            helper.start(extension)
            assertEquals("a fresh one, in place of any left", listOf("remove", "install"), extension.asked)
            assertTrue("and nothing is asked of it", extension.told.isEmpty())
        }

    @Test
    fun aSessionIsLookedAtOnlyWhileItIsCollected() =
        test { helper ->
            helper.setEnabled(true)
            helper.start(extension)
            val job = attach(helper)
            assertEquals(setOf(session), extension.claimed)
            val id = attached()
            logged(id)
            assertEquals(DevConsoleEvent.Attached, seen.first())
            assertEquals(2, seen.size)

            job.cancel()
            runCurrent()
            assertEquals("detach", extension.told.last().getString("type"))
            assertTrue(extension.claimed.isEmpty())
            logged(id)
            assertEquals("what was on its way is nobody's", 2, seen.size)
        }

    @Test
    fun anotherSessionTakesOver() =
        test { helper ->
            helper.setEnabled(true)
            helper.start(extension)
            val first = attach(helper)
            val before = attached()
            val other = GeckoSession()
            val others = mutableListOf<DevConsoleEvent>()
            attach(helper, other, others)
            assertTrue(first.isCompleted)
            assertEquals(setOf(other), extension.claimed)
            attached()
            logged(before)
            assertEquals(listOf<DevConsoleEvent>(DevConsoleEvent.Attached), others)
            assertEquals("not for the other's code", EvalResult.Unavailable, helper.evaluate(session, "1"))
        }

    @Test
    fun turningItOffWaitsForPagesToBeLetGoAndThenRemovesIt() =
        test { helper ->
            helper.setEnabled(true)
            helper.start(extension)
            val job = attach(helper)
            attached()
            helper.setEnabled(false)
            runCurrent()
            assertTrue(job.isCompleted)
            assertEquals("detach", extension.told.last().getString("type"))
            assertEquals("not before pages have their own console", listOf("remove", "install"), extension.asked)
            extension.say(
                "detached",
            ) { put("id", extension.told.first { it.getString("type") == "detach" }.getInt("id")) }
            runCurrent()
            assertEquals("only the last word counts", listOf("remove", "install"), extension.asked)
            extension.say("detached") { put("id", extension.last("detach").getInt("id")) }
            runCurrent()
            assertEquals(listOf("remove", "install", "remove"), extension.asked)
        }

    /** The one on its way out would change the page's console again, and take its functions with it. */
    @Test
    fun whoeverAttachesWhileItIsBeingRemovedWaitsForTheNext() =
        test { helper ->
            helper.setEnabled(true)
            helper.start(extension)
            helper.setEnabled(false)
            helper.setEnabled(true)
            val job = attach(helper)
            assertTrue("nothing is asked of the old one", extension.told.none { it.getString("type") == "attach" })
            extension.say("detached") { put("id", extension.last("detach").getInt("id")) }
            runCurrent()
            assertEquals(listOf("remove", "install", "remove", "install"), extension.asked)
            attached()
            assertFalse(job.isCompleted)
            assertEquals(listOf<DevConsoleEvent>(DevConsoleEvent.Attached), seen)
        }

    @Test
    fun aHelperThatNeverAnswersIsRemovedAllTheSame() =
        test { helper ->
            helper.setEnabled(true)
            helper.start(extension)
            helper.setEnabled(false)
            advanceTimeBy(DevConsoleHelper.RELEASE_MS + 1)
            assertEquals(listOf("remove", "install", "remove"), extension.asked)
        }

    @Test
    fun quickChangesEndWithTheLastOne() =
        test { helper ->
            val gate = CompletableDeferred<Unit>().also { extension.gate = it }
            helper.start(extension)
            helper.setEnabled(true)
            helper.setEnabled(false)
            helper.setEnabled(true)
            gate.complete(Unit)
            runCurrent()
            assertEquals("install", extension.asked.last())
            assertEquals(1, extension.asked.count { it == "install" })
        }

    @Test
    fun aHelperWhoseProcessEndedIsInstalledAgainAndAttaches() =
        test { helper ->
            helper.setEnabled(true)
            helper.start(extension)
            attach(helper)
            attached()
            val evaluating = async { helper.evaluate(session, "1") }
            extension.connection.onDisconnect()
            runCurrent()
            assertEquals("nobody waits for it", EvalResult.Unavailable, evaluating.await())
            assertEquals(2, extension.asked.count { it == "install" })
            attached()
            assertEquals(
                listOf(DevConsoleEvent.Attached, DevConsoleEvent.Interrupted, DevConsoleEvent.Attached),
                seen,
            )
        }

    @Test
    fun aHelperThatEndsBeforeItAttachesIsNotTriedForever() =
        test { helper ->
            helper.setEnabled(true)
            helper.start(extension)
            val job = attach(helper)
            extension.connection.onDisconnect()
            runCurrent()
            assertTrue(job.isCompleted)
            assertEquals(1, extension.asked.count { it == "install" })
            attach(helper)
            assertEquals("the next time is another try", 2, extension.asked.count { it == "install" })
        }

    @Test
    fun attachingEndsWhenTheEngineWouldNotInstallIt() =
        test { helper ->
            extension.installs = false
            helper.setEnabled(true)
            val job = attach(helper)
            assertFalse("it waits for the engine", job.isCompleted)
            helper.start(extension)
            runCurrent()
            assertTrue(job.isCompleted)
        }

    @Test
    fun onlyTheOneAskedForAnswers() =
        test { helper ->
            helper.setEnabled(true)
            helper.start(extension)
            attach(helper)
            assertEquals("not attached yet", EvalResult.Unavailable, helper.evaluate(session, "1 + 1"))
            attached()
            val evaluating = async { helper.evaluate(session, "1 + 1") }
            val body = async { helper.readResponseBody("7.0") }
            runCurrent()
            assertEquals("1 + 1", extension.last("evaluate").getString("code"))
            assertEquals("7.0", extension.last("body").getString("request"))
            extension.say("answer") {
                put("ask", extension.last("body").getInt("ask")).put("answer", JSONObject().put("text", "{}"))
            }
            extension.say("answer") {
                put("ask", extension.last("evaluate").getInt("ask"))
                put("answer", JSONObject().put("value", JSONObject().put("kind", "number").put("text", "2")))
            }
            assertEquals(EvalResult.Value(ConsoleValue(ConsoleValue.Kind.Number, "2")), evaluating.await())
            assertEquals(CapturedText("{}"), body.await())
        }

    @Test
    fun codeThatNeverEndsIsNotWaitedFor() =
        test { helper ->
            helper.setEnabled(true)
            helper.start(extension)
            attach(helper)
            attached()
            assertEquals(EvalResult.TimedOut, helper.evaluate(session, "await new Promise(() => {})"))
            assertNull(helper.readResponseBody("7.0"))
        }

    @Test
    fun storageIsReadAndChangedForTheAttachedSessionAlone() =
        test { helper ->
            val clear = StorageChange.Clear(StorageArea.Local)
            helper.setEnabled(true)
            helper.start(extension)
            attach(helper)
            assertEquals("not attached yet", StorageRead.Unavailable, helper.readStorage(session, StorageArea.Local))
            attached()
            val other = GeckoSession()
            assertEquals(StorageRead.Unavailable, helper.readStorage(other, StorageArea.Local))
            assertEquals(StoredValueRead.NoAnswer, helper.readStoredValue(other, "d1", StorageArea.Local, "a"))
            assertEquals(StorageOutcome.Unavailable, helper.changeStorage(other, "d1", clear))
            assertTrue(extension.told.none { it.getString("type") == "storage" })

            val reading = async { helper.readStorage(session, StorageArea.Local) }
            runCurrent()
            val asked = extension.last("storage")
            assertEquals("list local", "${asked.getString("action")} ${asked.getString("area")}")
            val item = JSONObject().put("name", "a").put("value", "1")
            extension.say("answer") {
                put("ask", asked.getInt("ask"))
                put(
                    "answer",
                    JSONObject().put("document", "d1").put("host", "example.com").put("entries", JSONArray().put(item)),
                )
            }
            assertEquals(StorageRead.Kept("d1", "example.com", listOf(StoredItem("a", "1"))), reading.await())

            val changing = async { helper.changeStorage(session, "d1", clear) }
            runCurrent()
            assertEquals("for that page alone", "d1", extension.last("storage").getString("document"))
            assertEquals("clear", extension.last("storage").getJSONObject("change").getString("change"))
            extension.say("answer") {
                put("ask", extension.last("storage").getInt("ask")).put("answer", JSONObject().put("outcome", "done"))
            }
            assertEquals(StorageOutcome.Done, changing.await())
        }

    @Test
    fun aChangeWithoutAnAnswerIsNotSaidToBeMade() =
        test { helper ->
            helper.setEnabled(true)
            helper.start(extension)
            val job = attach(helper)
            attached()
            val clear = StorageChange.Clear(StorageArea.Cookies)
            assertEquals(StorageRead.TimedOut, helper.readStorage(session, StorageArea.Cookies))
            assertEquals(StorageOutcome.Unknown, helper.changeStorage(session, "d1", clear))
            assertEquals(StoredValueRead.NoAnswer, helper.readStoredValue(session, "d1", StorageArea.Local, "a"))
            val reading = async { helper.readStoredValue(session, "d1", StorageArea.Local, "a") }
            val changing = async { helper.changeStorage(session, "d1", clear) }
            runCurrent()
            job.cancel()
            assertEquals(StorageOutcome.Unknown, changing.await())
            assertEquals("the page may well be there", StoredValueRead.NoAnswer, reading.await())
        }
}
