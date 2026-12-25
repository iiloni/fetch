package org.iloni.fetch.core.engine.extensions

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

class HttpAmoClientTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val opened = mutableListOf<FakeConnection>()
    private var status = 200
    private var body = ByteArray(0)
    private var failWith: Exception? = null

    private val client =
        HttpAmoClient(connectTimeoutMs = 1_000, readTimeoutMs = 2_000) { url ->
            FakeConnection(url, status, body, failWith).also(opened::add)
        }

    @Test
    fun readsTheListingOverHttpsWithTimeoutsAndNoRedirects() {
        body =
            """{"guid": "${UBlockOrigin.ID}", "current_version": {"version": "${UBlockOrigin.Pinned.version}", "file": {
                "url": "${UBlockOrigin.Pinned.fileUrl}",
                "hash": "sha256:${UBlockOrigin.Pinned.sha256}"}}}""".toByteArray()

        val release = client.currentRelease()

        assertEquals(UBlockOrigin.Pinned, release)
        val connection = opened.single()
        assertEquals(AmoUrls.ADDON_API, connection.url.toString())
        assertEquals(1_000, connection.connectTimeout)
        assertEquals(2_000, connection.readTimeout)
        assertFalse(connection.instanceFollowRedirects)
        assertTrue(connection.disconnected)
    }

    @Test
    fun downloadsToTheDestination() {
        body = ByteArray(1000) { it.toByte() }
        val destination = tmp.newFile()

        client.download(UBlockOrigin.Pinned.fileUrl, destination, maxBytes = 1000)

        assertArrayEquals(body, destination.readBytes())
        assertTrue(opened.single().disconnected)
    }

    @Test
    fun refusesUrlsOutsideAmoWithoutConnecting() {
        val error =
            assertThrows(AdBlockerException::class.java) {
                client.download("https://example.com/ublock_origin.xpi", tmp.newFile(), maxBytes = 10)
            }

        assertEquals(AdBlockerProblem.BadResponse, error.problem)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun aRedirectIsNotFollowed() {
        status = 302

        val error = assertThrows(AdBlockerException::class.java) { client.currentRelease() }

        assertEquals(AdBlockerProblem.BadResponse, error.problem)
    }

    @Test
    fun serverErrorsAndRateLimitsAreTemporary() {
        listOf(500, 503, 429).forEach { code ->
            status = code
            val error = assertThrows(AdBlockerException::class.java) { client.currentRelease() }
            assertEquals("$code", AdBlockerProblem.ServerBusy, error.problem)
        }
        status = 404
        assertEquals(
            AdBlockerProblem.BadResponse,
            assertThrows(AdBlockerException::class.java) {
                client.currentRelease()
            }.problem,
        )
    }

    @Test
    fun anOversizedDownloadFails() {
        body = ByteArray(2048)

        val error =
            assertThrows(AdBlockerException::class.java) {
                client.download(UBlockOrigin.Pinned.fileUrl, tmp.newFile(), maxBytes = 1024)
            }

        assertEquals(AdBlockerProblem.BadResponse, error.problem)
    }

    @Test
    fun networkFailuresStayIoExceptions() {
        failWith = SocketTimeoutException("timeout")

        assertThrows(SocketTimeoutException::class.java) { client.currentRelease() }
        assertTrue(opened.single().disconnected)
    }

    private class FakeConnection(
        url: URL,
        private val status: Int,
        private val body: ByteArray,
        private val failWith: Exception?,
    ) : HttpURLConnection(url) {
        var disconnected = false

        override fun connect() = Unit

        override fun disconnect() {
            disconnected = true
        }

        override fun usingProxy(): Boolean = false

        override fun getResponseCode(): Int {
            failWith?.let { throw it }
            return status
        }

        override fun getInputStream(): InputStream = ByteArrayInputStream(body)
    }
}
