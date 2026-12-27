package org.iloni.fetch.ui.devconsole

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.DevConsoleBridge
import org.iloni.fetch.core.engine.DevConsoleEvent
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.SameSite
import org.iloni.fetch.core.engine.StorageArea
import org.iloni.fetch.core.engine.StorageChange
import org.iloni.fetch.core.engine.StorageOutcome
import org.iloni.fetch.core.engine.StorageRead
import org.iloni.fetch.core.engine.StoredCookie
import org.iloni.fetch.core.engine.StoredItem
import org.iloni.fetch.core.engine.StoredValueRead
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the Storage tab has of a page, and that no change ends up anywhere else than in what the user sees. */
@OptIn(ExperimentalCoroutinesApi::class)
class StorageStateTest {
    private val engine = FakeBrowserEngine()
    private val bridge = engine.devConsole.apply { setEnabled(true) }
    private val one = engine.createSession()
    private val two = engine.createSession()
    private val cookies get() = bridge.stored.getValue(StorageArea.Cookies)
    private val id = StoredCookie("id", "1", domain = "example.com", isHttpOnly = true)

    /** The page takes its time: nothing is answered before the test says so. */
    private inner class Slow(
        val answer: CompletableDeferred<Unit> = CompletableDeferred(),
    ) : DevConsoleBridge by bridge {
        override suspend fun readStorage(
            session: EngineSession,
            area: StorageArea,
        ): StorageRead = bridge.readStorage(session, area).also { answer.await() }

        override suspend fun readStoredValue(
            session: EngineSession,
            document: String,
            area: StorageArea,
            name: String,
        ): StoredValueRead = bridge.readStoredValue(session, document, area, name).also { answer.await() }

        override suspend fun changeStorage(
            session: EngineSession,
            document: String,
            change: StorageChange,
        ): StorageOutcome {
            answer.await()
            return bridge.changeStorage(session, document, change)
        }
    }

    private fun TestScope.stateOf(bridge: DevConsoleBridge = this@StorageStateTest.bridge) =
        DevConsoleState(bridge, isOpen = true, tab = DevConsoleTab.Storage).also { it.scope = backgroundScope }

    private fun TestScope.follow(
        state: DevConsoleState,
        session: EngineSession,
    ): Job = backgroundScope.launch { state.follow(session) }.also { runCurrent() }

    private fun TestScope.navigate(document: String = "document-2") {
        bridge.document = document
        bridge.tell(DevConsoleEvent.Navigated("https://example.com/", null))
        runCurrent()
    }

    private val StorageState.names get() = shown().map { it.name }

    @Test
    fun itHasTheAreaThatIsShowingAndNothingOfAnotherTab() =
        runTest {
            cookies += id
            bridge.stored.getValue(StorageArea.Local) += StoredItem("theme", "dark")
            val state = stateOf()
            val first = follow(state, one)
            state.readStorage()
            assertEquals(listOf("id"), state.storage.names)
            state.storage.open(id)
            state.storage.askToClear()
            state.storage.select(StorageArea.Local)
            assertNull("at once", state.storage.read)
            assertNull(state.storage.clearing)
            state.readStorage()
            assertEquals(listOf("theme"), state.storage.names)

            first.cancelAndJoin()
            follow(state, two)
            assertNull(state.storage.read)
            assertNull(state.storage.editor)
        }

    @Test
    fun whatIsReadForAnotherTabPageOrAreaIsNotShown() =
        runTest {
            cookies += id
            val changes =
                listOf<suspend TestScope.(DevConsoleState, Job) -> Unit>(
                    { state, job ->
                        job.cancelAndJoin()
                        follow(state, two)
                    },
                    // There and back again.
                    { state, job ->
                        job.cancelAndJoin()
                        follow(state, two).cancelAndJoin()
                        follow(state, one)
                    },
                    { _, _ -> navigate() },
                    { state, _ -> state.storage.select(StorageArea.Local) },
                    { state, _ -> state.forget() },
                )
            for (change in changes) {
                val slow = Slow()
                val state = stateOf(slow)
                val job = follow(state, one)
                backgroundScope.launch { state.readStorage() }
                runCurrent()
                change(state, job)
                slow.answer.complete(Unit)
                runCurrent()
                assertNull(state.storage.read)
            }
        }

    @Test
    fun aSaveForAPageThatIsGoneGoesNowhereAndSaysSo() =
        runTest {
            cookies += id
            val state = stateOf()
            follow(state, one)
            state.readStorage()
            state.storage.open(id)
            val editor = checkNotNull(state.storage.editor)
            editor.value = "2"
            assertTrue(editor.canSave)
            // The page has gone, but the console has yet to hear of it.
            bridge.document = "document-2"
            state.saveStored(editor)
            runCurrent()
            assertEquals(listOf(id), cookies)
            assertEquals(StorageProblem.Gone, editor.problem)
            assertFalse(editor.canSave || editor.canDelete)
            assertEquals("what was typed can still be copied", "2", editor.value)
        }

    @Test
    fun anEditorOutlivesItsPageWithNothingLeftToSave() =
        runTest {
            cookies += id
            val state = stateOf()
            follow(state, one)
            state.readStorage()
            state.storage.askToClear()
            state.storage.open(id)
            val editor = checkNotNull(state.storage.editor)
            editor.value = "2"
            navigate()
            assertEquals(editor, state.storage.editor)
            assertNull(state.storage.clearing)
            state.saveStored(editor)
            state.deleteStored(editor)
            state.clearStorage()
            runCurrent()
            assertEquals(emptyList<StorageChange>(), bridge.storageChanges)
        }

    /** The save itself is the page's that it was made in, whatever the user has gone on to. */
    @Test
    fun aSaveOnItsWayDuringASwitchOfTabsShowsNothingInTheOther() =
        runTest {
            cookies += id
            val slow = Slow()
            val state = stateOf(slow)
            val job = follow(state, one)
            state.storage.took(bridge.readStorage(one, StorageArea.Cookies), state.storage.turn)
            state.storage.open(id)
            val editor = checkNotNull(state.storage.editor).apply { value = "2" }
            state.saveStored(editor)
            assertTrue(editor.isBusy)
            job.cancelAndJoin()
            follow(state, two)
            slow.answer.complete(Unit)
            runCurrent()
            assertEquals("the engine has let go of that tab", listOf(id), cookies)
            assertNull(state.storage.editor)
            assertNull(state.storage.clearProblem)
            assertEquals(0, state.storage.refreshes)
        }

    @Test
    fun onlyWhatWasShownIsReplacedDeletedOrCleared() =
        runTest {
            val twin = id.copy(value = "other", path = "/app")
            cookies += listOf(id, twin)
            val state = stateOf()
            follow(state, one)
            state.readStorage()
            state.storage.open(twin)
            var editor = checkNotNull(state.storage.editor).apply { value = " new " }
            state.saveStored(editor)
            runCurrent()
            assertNull("done", state.storage.editor)
            val saved = twin.copy(value = "new")
            assertEquals(
                "all but its value is as it was",
                StorageChange.Put(StorageArea.Cookies, saved, twin),
                bridge.storageChanges.last(),
            )
            assertEquals(listOf(id, saved), cookies)

            state.readStorage()
            state.storage.open(id)
            editor = checkNotNull(state.storage.editor)
            assertFalse("nothing to save", editor.canSave)
            state.deleteStored(editor)
            runCurrent()
            assertEquals(listOf(saved), cookies)

            state.clearStorage()
            runCurrent()
            assertEquals("not without asking", listOf(saved), cookies)
            state.storage.askToClear()
            state.clearStorage()
            runCurrent()
            assertTrue(cookies.isEmpty())
            assertNull(state.storage.clearing)
        }

    @Test
    fun whatWentWrongStaysUntilItIsMended() =
        runTest {
            cookies += listOf(id, id.copy(name = "taken"))
            val state = stateOf()
            follow(state, one)
            state.readStorage()
            state.storage.open(id)
            val editor = checkNotNull(state.storage.editor)
            editor.name = "taken"
            state.saveStored(editor)
            runCurrent()
            assertEquals(StorageProblem.Exists, editor.problem)
            assertEquals(editor, state.storage.editor)
            assertFalse(editor.isBusy)
            editor.forgetFailure()
            assertNull(editor.problem)
            bridge.storageOutcome = StorageOutcome.Refused
            state.storage.askToClear()
            state.clearStorage()
            runCurrent()
            assertEquals(StorageProblem.Refused, state.storage.clearProblem)
            state.storage.refresh()
            assertNull(state.storage.clearProblem)
        }

    @Test
    fun aLongValueIsReadWholeAndOneThatIsTooLongIsNotSavedShort() =
        runTest {
            val state = stateOf()
            follow(state, one)
            state.storage.select(StorageArea.Local)
            state.readStorage()
            val cut = StoredItem("long", "begin", isCut = true)
            for (isCut in listOf(false, true)) {
                bridge.storedValues["long"] = CapturedText("begin and end", isCut)
                state.storage.open(cut)
                val editor = checkNotNull(state.storage.editor)
                editor.name = "other"
                assertFalse("not with only its beginning", editor.canSave)
                state.readStored(editor)
                assertEquals("begin and end", editor.value)
                assertEquals(!isCut, editor.canSave)
                assertTrue(editor.canDelete)
            }
            bridge.storedValues.clear()
            state.storage.open(cut)
            val editor = checkNotNull(state.storage.editor)
            state.readStored(editor)
            assertEquals(StorageProblem.Deleted, editor.problem)
            assertFalse("only its beginning is here", editor.canCopyValue)
            state.storage.open(cut)
            bridge.document = "document-2"
            state.readStored(checkNotNull(state.storage.editor))
            assertEquals(StorageProblem.Gone, state.storage.editor?.problem)
        }

    @Test
    fun aLongValueThatDidNotComeCanBeAskedForAgain() {
        val text = CapturedText("begin and end", isCut = false)
        val editor =
            StorageEditor(StorageArea.Local, "document-1", "example.com", StoredItem("long", "begin", isCut = true))
        editor.took(StoredValueRead.NoAnswer)
        assertNull("the page is still there", editor.problem)
        assertFalse(editor.canCopyValue || editor.canSave)
        assertTrue(editor.canDelete)
        editor.readAgain()
        assertEquals(StoredValue.Loading, editor.stored)
        editor.took(StoredValueRead.Found(text))
        assertEquals("begin and end", editor.value)
        assertTrue(editor.canCopyValue)
    }

    /** It would be lost as the save is done and the entry closes. */
    @Test
    fun nothingIsTypedWhileASaveIsUnderWay() =
        runTest {
            cookies += id
            val slow = Slow()
            val state = stateOf(slow)
            follow(state, one)
            state.storage.took(bridge.readStorage(one, StorageArea.Cookies), state.storage.turn)
            state.storage.open(id)
            val editor = checkNotNull(state.storage.editor)
            editor.edit { value = "2" }
            state.saveStored(editor)
            editor.edit { value = "3" }
            assertEquals("2", editor.value)
            slow.answer.complete(Unit)
            runCurrent()
            assertEquals(listOf(id.copy(value = "2")), cookies)
            assertNull(state.storage.editor)
        }

    @Test
    fun closingForgetsAllOfIt() =
        runTest {
            cookies += id
            val state = stateOf()
            follow(state, one)
            state.readStorage()
            state.storage.startSearch()
            state.storage.query = "secret"
            state.storage.add()
            state.forget()
            assertNull(state.storage.read)
            assertNull(state.storage.editor)
            assertEquals("", state.storage.query)
        }

    private fun editor(
        cookie: StoredCookie? = null,
        change: StorageEditor.() -> Unit,
    ) = StorageEditor(StorageArea.Cookies, "document-1", "www.example.com", cookie).apply(change)

    @Test
    fun aCookiesAttributesAreWhatIsShown() {
        val full =
            StoredCookie(
                name = "id",
                value = "1",
                domain = "example.com",
                isHostOnly = false,
                path = "/app",
                isSecure = true,
                isHttpOnly = true,
                sameSite = SameSite.None,
                expiresAt = 5_000,
                isPartitioned = true,
            )
        assertEquals(full, editor(full) {}.entry(now = 1))
        assertEquals(full.copy(isHttpOnly = false), editor(full) { isHttpOnly = false }.entry(now = 1))
        assertEquals(null, (editor(full) { expiry = CookieExpiry.Session }.entry(now = 1) as StoredCookie).expiresAt)
        val inADay = editor(full) { expiry = CookieExpiry.In(1) }.entry(now = 1) as StoredCookie
        assertEquals(24 * 60 * 60 * 1000L + 1, inADay.expiresAt)

        fun domainOf(text: String) =
            (editor { domain = text }.entry(now = 1) as StoredCookie).let { it.domain to it.isHostOnly }
        assertEquals("www.example.com" to true, domainOf("WWW.example.com "))
        assertEquals("www.example.com" to false, domainOf(".www.example.com"))
        assertEquals("example.com" to false, domainOf("example.com"))
    }

    @Test
    fun whatNoServerOrBrowserWouldTakeIsNotSaved() {
        fun case(
            problem: StorageProblem?,
            change: StorageEditor.() -> Unit,
        ) = change to problem
        val problems =
            listOf(
                case(null) { },
                case(StorageProblem.NoName) { name = " " },
                case(StorageProblem.BadName) { name = "a=b" },
                case(StorageProblem.BadValue) { value = "1; other=2" },
                case(StorageProblem.BadValue) { value = "1\n2" },
                case(StorageProblem.TooLong) { value = "x".repeat(70_000) },
                case(StorageProblem.BadDomain) { domain = "example.org" },
                case(StorageProblem.BadDomain) { domain = "ample.com" },
                case(StorageProblem.BadDomain) { domain = "." },
                case(StorageProblem.BadPath) { path = "app" },
                case(StorageProblem.NeedsSecure) { sameSite = SameSite.None },
            )
        for ((change, problem) in problems) {
            val editor =
                editor {
                    name = "id"
                    value = "1"
                    change()
                }
            assertEquals(problem, editor.problem)
            assertEquals(problem == null, editor.canSave)
        }
        val long = StoredCookie("x".repeat(1_500), "1", "www.example.com")
        assertTrue("the engine took it as it is", editor(long) { value = "2" }.canSave)
        assertNull("not before anything is typed", editor {}.problem)
        assertFalse(editor {}.canSave)
    }

    /** A list with one key twice would not be drawn at all. */
    @Test
    fun rowsAreToldApartEvenWhereThePageTellsNoDifference() {
        val twins =
            listOf(id, id.copy(value = "2"), id.copy(path = "/a"), id.copy(isHostOnly = false), id.copy(name = "ID"))
        assertEquals(twins.size, twins.rowKeys().toSet().size)
        assertEquals(listOf(id).rowKeys(), listOf(id.copy(value = "changed")).rowKeys())
    }
}
