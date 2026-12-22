package org.iloni.fetch.core.engine.gecko

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.SiteData
import org.iloni.fetch.core.engine.SiteDataScope
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.StorageController.ClearFlags
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class SiteDataHelperTest {
    private val sent = mutableListOf<JSONObject>()
    private var installs = 0
    private var installFailure: Exception? = null
    private lateinit var connection: SiteDataHelper.Connection
    private val helper =
        SiteDataHelper(install = {
            installs++
            installFailure?.let { failure -> throw failure }
            connection = it
        })
    private val cleared = mutableListOf<Pair<String, Long>>()
    private var clearing = CompletableDeferred(Unit)
    private val store =
        GeckoSiteDataStore(helper) { site, flags ->
            cleared += site to flags
            clearing.await()
        }

    private fun answer(
        request: JSONObject,
        vararg sites: Pair<String, Int>,
    ) {
        val rows = JSONArray(sites.map { (site, cookies) -> JSONObject().put("site", site).put("cookies", cookies) })
        connection.onMessage(JSONObject().put("id", request.getInt("id")).put("sites", rows))
    }

    /** Runs [ask], which must fail with an [IOException], and returns it. */
    private fun TestScope.failing(ask: suspend () -> Unit) = async { runCatching { ask() }.exceptionOrNull() }

    @Test
    fun theHelperIsInstalledOnceSomethingIsAskedAndToldOnceItConnects() =
        runTest {
            assertEquals(0, installs)
            val sites = async { store.all(listOf("www.example.com", "www.example.com")) }
            runCurrent()
            assertEquals(1, installs)
            assertTrue(sent.isEmpty())

            connection.onConnect(sent::add)
            runCurrent()
            val request = sent.single()
            assertTrue(request.getBoolean("all"))
            assertEquals("[\"www.example.com\"]", request.getJSONArray("hosts").toString())
            answer(request, "example.com" to 2, "other.example" to 1)
            assertEquals(listOf(SiteData("example.com", 2), SiteData("other.example", 1)), sites.await())
        }

    @Test
    fun eachAnswerGoesToItsQuestion() =
        runTest {
            val first = async { store.of("one.example") }
            val second = async { store.of("two.example") }
            runCurrent()
            connection.onConnect(sent::add)
            runCurrent()
            assertEquals(1, installs)
            assertFalse(sent.any { it.getBoolean("all") })
            answer(sent[1], "two.example" to 2)
            answer(sent[0], "one.example" to 1)
            assertEquals(listOf(1, 2), listOf(first.await().cookies, second.await().cookies))
        }

    @Test
    fun aFailedInstallFailsTheQuestionAndTheNextOneTriesAgain() =
        runTest {
            val failed = failing { store.of("one.example") }
            runCurrent()
            connection.onFailure(IllegalStateException())
            assertTrue(failed.await() is IOException)

            val retried = async { store.of("one.example") }
            runCurrent()
            assertEquals(2, installs)
            connection.onConnect(sent::add)
            runCurrent()
            answer(sent.single(), "one.example" to 0)
            assertEquals(SiteData("one.example", 0), retried.await())
        }

    @Test
    fun anInstallThatCannotStartIsTriedAgainToo() =
        runTest {
            installFailure = IllegalStateException()
            assertTrue(failing { store.of("one.example") }.await() is IllegalStateException)
            installFailure = null

            val retried = async { store.of("one.example") }
            runCurrent()
            assertEquals(2, installs)
            connection.onConnect(sent::add)
            runCurrent()
            answer(sent.single(), "one.example" to 0)
            assertEquals(SiteData("one.example", 0), retried.await())
        }

    @Test
    fun aHelperThatStopsFailsWhatItWasAskedAndIsWaitedForAgain() =
        runTest {
            val lost = failing { store.of("one.example") }
            runCurrent()
            connection.onConnect(sent::add)
            runCurrent()
            connection.onDisconnect()
            assertTrue(lost.await() is IOException)

            val next = async { store.of("one.example") }
            runCurrent()
            assertEquals("nothing goes to the closed port", 1, sent.size)
            connection.onConnect(sent::add)
            runCurrent()
            answer(sent.last(), "one.example" to 3)
            assertEquals(3, next.await().cookies)
            assertEquals(1, installs)
        }

    @Test
    fun aHelperThatFailsOrNeverAnswersIsAnError() =
        runTest {
            val refused = failing { store.of("one.example") }
            runCurrent()
            connection.onConnect(sent::add)
            runCurrent()
            connection.onMessage(JSONObject().put("id", sent.single().getInt("id")).put("error", "no"))
            assertTrue(refused.await() is IOException)

            // Not a cancellation, which would pass for the caller going away.
            val silent = failing { store.of("one.example") }
            assertTrue(silent.await() is IOException)
            assertEquals(SiteDataHelper.TIMEOUT_MS, currentTime)
        }

    @Test
    fun clearingNeverTakesPermissionsOrOtherSitesSignIns() =
        runTest {
            store.clear("example.com", SiteDataScope.StorageOnly)
            store.clear("example.com", SiteDataScope.CookiesAndStorage)
            assertEquals(listOf("example.com", "example.com"), cleared.map { it.first })
            val (storage, everything) = cleared.map { it.second }
            assertEquals(0L, storage and ClearFlags.COOKIES)
            assertEquals(storage or ClearFlags.COOKIES, everything)
            assertEquals(ClearFlags.DOM_STORAGES, storage and ClearFlags.DOM_STORAGES)
            assertEquals(0L, everything and (ClearFlags.SITE_SETTINGS or ClearFlags.AUTH_SESSIONS or ClearFlags.ALL))
        }

    @Test
    fun aClearTheEngineNeverFinishesFails() =
        runTest {
            clearing = CompletableDeferred()
            assertTrue(failing { store.clear("example.com", SiteDataScope.StorageOnly) }.await() is IOException)
        }
}
