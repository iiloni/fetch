package org.iloni.fetch.ui.devconsole

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.DevConsoleBridge
import org.iloni.fetch.core.engine.DevConsoleEvent
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EvalResult
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DevConsoleStateTest {
    private val engine = FakeBrowserEngine()
    private val bridge = engine.devConsole.apply { setEnabled(true) }
    private val one = engine.createSession()
    private val two = engine.createSession()

    private fun TestScope.stateOf(bridge: DevConsoleBridge = this@DevConsoleStateTest.bridge): DevConsoleState {
        val state = DevConsoleState(bridge, isOpen = true)
        state.scope = this
        backgroundScope.launch { state.publishChanges() }
        return state
    }

    private fun TestScope.follow(
        state: DevConsoleState,
        session: EngineSession?,
    ): Job {
        val job = backgroundScope.launch { state.follow(session) }
        runCurrent()
        return job
    }

    private fun TestScope.log(text: String) {
        bridge.tell(DevConsoleEvent.Logged(listOf(entry(text))))
        advanceTimeBy(DevConsoleState.PUBLISH_EVERY_MS + 1)
    }

    private val DevConsoleState.texts get() = console.items.map { it.text }

    @Test
    fun itTriesAgainWhileTheEngineHasNotHeardOfTheSwitch() =
        runTest {
            bridge.setEnabled(false)
            val state = stateOf()
            follow(state, one)
            assertEquals(DevConsoleStatus.Connecting, state.status)
            bridge.setEnabled(true)
            advanceTimeBy(200)
            assertEquals(DevConsoleStatus.Attached, state.status)
        }

    @Test
    fun itGivesUpInTheEndAndTriesAgainWhenAsked() =
        runTest {
            bridge.setEnabled(false)
            val state = stateOf()
            follow(state, one).join()
            assertEquals(DevConsoleStatus.Ended, state.status)
            bridge.setEnabled(true)
            follow(state, one)
            assertEquals(DevConsoleStatus.Attached, state.status)
        }

    @Test
    fun whatItHasStaysOnceTheConsoleEndsAndWhileItTriesAgain() =
        runTest {
            val state = stateOf()
            follow(state, one)
            log("before")
            bridge.setEnabled(false)
            runCurrent()
            assertEquals(DevConsoleStatus.Ended, state.status)
            bridge.setEnabled(true)
            follow(state, one)
            assertEquals(listOf("before"), state.texts)
        }

    @Test
    fun anotherTabStartsEmptyAtOnce() =
        runTest {
            val state = stateOf()
            val first = follow(state, one)
            log("the first's")
            assertEquals(listOf("the first's"), state.texts)
            first.cancelAndJoin()
            follow(state, two)
            assertEquals(emptyList<String>(), state.texts)
            log("the second's")
            assertEquals(listOf("the second's"), state.texts)
        }

    @Test
    fun aPageWhoseProcessEndsIsLookedAtAgain() =
        runTest {
            val state = stateOf()
            follow(state, one)
            bridge.tell(DevConsoleEvent.Interrupted)
            runCurrent()
            assertEquals(DevConsoleStatus.Connecting, state.status)
            bridge.tell(DevConsoleEvent.Attached)
            advanceTimeBy(200)
            assertEquals(DevConsoleStatus.Attached, state.status)
            assertEquals(ConsoleItem.Note.Kind.ProcessEnded, (state.console.items.single() as ConsoleItem.Note).kind)
        }

    @Test
    fun codeIsShownWithWhatItComesTo() =
        runTest {
            val state = stateOf()
            follow(state, one)
            bridge.answers["1 + 1"] = EvalResult.Value(number("2"))
            bridge.answers["oops"] = EvalResult.Thrown(string("ReferenceError"))
            bridge.answers["wait"] = EvalResult.TimedOut
            for (code in listOf("1 + 1", "oops", "wait", "gone")) {
                state.run(code)
                advanceTimeBy(200)
            }
            val items = state.console.items
            assertEquals(listOf("1 + 1", "2", "oops", "ReferenceError", "wait", "", "gone", ""), items.map { it.text })
            assertEquals(
                listOf(ConsoleItem.Note.Kind.StillRunning, ConsoleItem.Note.Kind.CannotRun),
                items.filterIsInstance<ConsoleItem.Note>().map { it.kind },
            )
        }

    @Test
    fun anAnswerIsNotShownForAnotherTab() =
        runTest {
            val answer = CompletableDeferred<EvalResult>()
            val slow =
                object : DevConsoleBridge by bridge {
                    override suspend fun evaluate(
                        session: EngineSession,
                        code: String,
                    ): EvalResult = answer.await()

                    override fun attach(session: EngineSession): Flow<DevConsoleEvent> = bridge.attach(session)
                }
            val state = stateOf(slow)
            var job = follow(state, one)
            state.run("secret")
            runCurrent()
            for (next in listOf(two, one)) {
                job.cancelAndJoin()
                job = follow(state, next)
            }
            answer.complete(EvalResult.Value(string("of the first visit")))
            advanceUntilIdle()
            assertEquals(emptyList<String>(), state.texts)
        }

    @Test
    fun aFloodIsShownAFewTimesASecond() =
        runTest {
            val state = stateOf()
            follow(state, one)
            var shown = 0
            var last: List<ConsoleItem> = emptyList()
            repeat(100) {
                bridge.tell(DevConsoleEvent.Logged(listOf(entry("$it"))))
                advanceTimeBy(10)
                if (state.console.items !== last) shown++
                last = state.console.items
            }
            assertEquals("Shown $shown times in a second", true, shown in 5..12)
        }

    @Test
    fun forgettingLeavesNothing() =
        runTest {
            val state = stateOf()
            follow(state, one)
            log("secret")
            state.run("secret()")
            state.console.startSearch()
            state.forget()
            assertEquals(emptyList<String>(), state.texts)
            assertEquals(false, state.console.canRecallOlder)
            assertEquals(false, state.console.isSearching)
        }

    private fun TestScope.ask(id: String) {
        bridge.tell(DevConsoleEvent.Requested(listOf(request(id, code = 200))))
        advanceTimeBy(DevConsoleState.PUBLISH_EVERY_MS + 1)
    }

    private val DevConsoleState.requests get() = network.items.map { it.id }

    @Test
    fun requestsGoWithTheirTab() =
        runTest {
            val state = stateOf()
            val first = follow(state, one)
            ask("a")
            state.network.open(state.network.items.single() as NetworkItem.Request)
            state.network.startSearch()
            assertEquals(listOf("a"), state.requests)
            first.cancelAndJoin()
            follow(state, two)
            assertEquals(emptyList<String>(), state.requests)
            assertEquals(null, state.network.opened)
            ask("b")
            state.forget()
            assertEquals(emptyList<String>(), state.requests)
            assertEquals(false, state.network.isSearching)
        }

    @Test
    fun preservingIsForEveryTab() =
        runTest {
            val state = stateOf()
            follow(state, one)
            state.isPreserved = true
            log("kept")
            ask("a")
            bridge.tell(DevConsoleEvent.Navigated("https://example.com/", null))
            advanceTimeBy(200)
            assertEquals("kept", state.texts.first())
            assertEquals("a", state.requests.first())
            state.isPreserved = false
            bridge.tell(DevConsoleEvent.Navigated("https://example.com/", null))
            advanceTimeBy(200)
            assertEquals(emptyList<String>(), state.texts + state.requests)
        }

    @Test
    fun aResponseIsReadForTheRequestThatIsOpen() =
        runTest {
            val state = stateOf()
            follow(state, one)
            bridge.bodies["a"] = CapturedText("hello")
            ask("a")
            state.network.open(state.network.items.single() as NetworkItem.Request)
            state.readBody("a")
            assertEquals(ResponseBody.Kept(CapturedText("hello")), state.network.body)
        }
}
