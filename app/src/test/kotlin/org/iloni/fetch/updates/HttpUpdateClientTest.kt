package org.iloni.fetch.updates

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.SocketTimeoutException

/** Where the updater may go, and how its HTTP client follows GitHub's redirects. */
class HttpUpdateClientTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val asset = UpdateUrls.asset("v0.2.0", "fetch-0.2.0-arm64-v8a.apk")
    private val storage = "https://release-assets.githubusercontent.com/github-production-release-asset/1/abc?sig=x"

    /** Each URL's answer: status, body, Location. */
    private val answers = mutableMapOf<String, Triple<Int, ByteArray, String?>>()
    private val opened = mutableListOf<FakeConnection>()

    private val client =
        HttpUpdateClient(connectTimeoutMs = 1_000, readTimeoutMs = 2_000) { url ->
            val (status, body, location) = answers[url.toString()] ?: Triple(404, ByteArray(0), null)
            FakeConnection(url, status, body, location).also(opened::add)
        }

    @Test
    fun assetAddressesAreBuiltFromTheTagAndName() {
        assertEquals("https://github.com/iiloni/fetch/releases/download/v0.2.0/fetch-0.2.0-arm64-v8a.apk", asset)
        assertTrue(UpdateUrls.isReleaseAsset(asset))
        assertThrows(IllegalArgumentException::class.java) { UpdateUrls.asset("..", "x.apk") }
        assertThrows(IllegalArgumentException::class.java) { UpdateUrls.asset("v0.2.0", "../x.apk") }
        assertThrows(IllegalArgumentException::class.java) { UpdateUrls.asset("v0.2.0?x=1", "x.apk") }
        assertThrows(IllegalArgumentException::class.java) { UpdateUrls.asset("v0.2.0", "x.apk#y") }
    }

    @Test
    fun onlyFetchsOwnReleaseAssetsOnGithubAreAccepted() {
        listOf(
            "http://github.com/iiloni/fetch/releases/download/v0.2.0/a.apk",
            "https://github.com/iiloni/other/releases/download/v0.2.0/a.apk",
            "https://github.com/iiloni/fetch/archive/v0.2.0/a.apk",
            "https://github.com.evil.example/iiloni/fetch/releases/download/v0.2.0/a.apk",
            "https://user@github.com/iiloni/fetch/releases/download/v0.2.0/a.apk",
            "https://github.com:8443/iiloni/fetch/releases/download/v0.2.0/a.apk",
            "https://github.com/iiloni/fetch/releases/download/v0.2.0/a.apk?x=1",
            "https://github.com/iiloni/fetch/releases/download/v0.2.0/a.apk#x",
            "https://github.com/iiloni/fetch/releases/download/../a.apk",
            "https://github.com/iiloni/fetch/releases/download/v0.2.0/sub/a.apk",
            "https://github.com/iiloni/fetch/releases/download/v0.2.0/%2e%2e",
            "file:///data/a.apk",
            "not a url",
        ).forEach { assertFalse(it, UpdateUrls.isReleaseAsset(it)) }
        assertTrue(UpdateUrls.isReleaseAsset("https://github.com:443/iiloni/fetch/releases/download/v0.2.0/a.apk"))
    }

    @Test
    fun redirectsMayOnlyLeadToGithubsAssetStorageOverHttps() {
        assertTrue(UpdateUrls.isRedirectTarget(storage))
        assertTrue(UpdateUrls.isRedirectTarget("https://objects.githubusercontent.com/x"))
        assertTrue(UpdateUrls.isRedirectTarget(asset))
        assertFalse(UpdateUrls.isRedirectTarget("http://objects.githubusercontent.com/x"))
        assertFalse(UpdateUrls.isRedirectTarget("https://evil.example/x"))
        assertFalse(UpdateUrls.isRedirectTarget("https://objects.githubusercontent.com.evil.example/x"))
        assertFalse(UpdateUrls.isRedirectTarget("https://github.com/someone/else/releases/download/v1/x.apk"))
        assertFalse(UpdateUrls.isRedirectTarget("https://api.github.com/repos/iiloni/fetch/releases"))
    }

    @Test
    fun aDownloadFollowsGithubsRedirectToItsStorage() {
        val bytes = ByteArray(200_000) { it.toByte() }
        answers[asset] = Triple(302, ByteArray(0), storage)
        answers[storage] = Triple(200, bytes, null)
        val destination = tmp.newFile()
        val progress = mutableListOf<Long>()

        client.download(asset, destination, maxBytes = bytes.size.toLong()) { progress += it }

        assertArrayEquals(bytes, destination.readBytes())
        assertEquals(listOf(asset, storage), opened.map { it.url.toString() })
        assertTrue(opened.all { it.disconnected && !it.instanceFollowRedirects })
        assertEquals(1_000, opened[0].connectTimeout)
        assertEquals(2_000, opened[0].readTimeout)
        assertEquals(bytes.size.toLong(), progress.last())
        assertTrue(progress.size > 1)
    }

    @Test
    fun aRelativeRedirectToAnotherAssetIsFollowed() {
        val other = UpdateUrls.asset("v0.2.0", "fetch-release.json")
        answers[UpdateUrls.LATEST_STABLE_MANIFEST] =
            Triple(302, ByteArray(0), "/iiloni/fetch/releases/download/v0.2.0/fetch-release.json")
        answers[other] = Triple(200, "{}".toByteArray(), null)

        assertEquals("{}", client.text(UpdateUrls.LATEST_STABLE_MANIFEST, 100))
    }

    @Test
    fun aRedirectOffGithubOrToPlainHttpIsRefused() {
        listOf(
            "https://evil.example/a.apk",
            "http://objects.githubusercontent.com/a.apk",
            "ftp://github.com/x",
        ).forEach {
            opened.clear()
            answers[asset] = Triple(302, ByteArray(0), it)
            val error = assertThrows(UpdateException::class.java) { client.download(asset, tmp.newFile(), 10) {} }
            assertEquals(UpdateProblem.BadRelease, error.problem)
            assertEquals(1, opened.size)
        }
    }

    @Test
    fun aRedirectLoopEnds() {
        answers[asset] = Triple(302, ByteArray(0), asset)

        val error = assertThrows(UpdateException::class.java) { client.text(asset, 10) }

        assertEquals(UpdateProblem.BadRelease, error.problem)
        assertEquals(6, opened.size)
    }

    @Test
    fun theApiIsAskedForJsonAndNeverRedirected() {
        answers[UpdateUrls.RELEASES_API] = Triple(301, ByteArray(0), asset)

        assertThrows(UpdateException::class.java) { client.text(UpdateUrls.RELEASES_API, 10) }

        val connection = opened.single()
        assertEquals("application/vnd.github+json", connection.headers["Accept"])
        assertEquals("Fetch-Android-Updater", connection.headers["User-Agent"])
    }

    @Test
    fun nothingOutsideTheReleasesIsRequested() {
        listOf("https://evil.example/a.apk", "https://api.github.com/repos/iiloni/fetch/releases/latest").forEach {
            val error = assertThrows(UpdateException::class.java) { client.text(it, 10) }
            assertEquals(UpdateProblem.BadRelease, error.problem)
        }
        assertTrue(opened.isEmpty())
    }

    @Test
    fun statusesBecomeProblemsByWhatWasAsked() {
        val listing =
            mapOf(
                403 to UpdateProblem.RateLimited,
                429 to UpdateProblem.RateLimited,
                404 to UpdateProblem.NoRelease,
                503 to UpdateProblem.Network,
                400 to UpdateProblem.BadRelease,
            )
        // A listed release's asset: storage refusing is worth retrying, a missing file is not.
        val releaseAsset =
            mapOf(
                403 to UpdateProblem.Network,
                429 to UpdateProblem.Network,
                404 to UpdateProblem.BadRelease,
                503 to UpdateProblem.Network,
                400 to UpdateProblem.BadRelease,
            )
        for ((url, expected) in listOf(UpdateUrls.RELEASES_API to listing, asset to releaseAsset)) {
            expected.forEach { (status, problem) ->
                answers[url] = Triple(status, ByteArray(0), null)
                val error = assertThrows(UpdateException::class.java) { client.text(url, 10) }
                assertEquals("$status for $url", problem, error.problem)
            }
        }
    }

    @Test
    fun aDownloadLargerThanPublishedIsCutOff() {
        answers[asset] = Triple(200, ByteArray(100), null)

        val error = assertThrows(UpdateException::class.java) { client.download(asset, tmp.newFile(), 99) {} }

        assertEquals(UpdateProblem.ChecksumMismatch, error.problem)
        answers[asset] = Triple(200, ByteArray(2_000), null)
        assertEquals(
            UpdateProblem.BadRelease,
            assertThrows(UpdateException::class.java) { client.text(asset, 1_024) }.problem,
        )
    }

    @Test
    fun aNetworkFailureIsANetworkProblem() {
        val failing =
            HttpUpdateClient { url ->
                object : FakeConnection(url, 200) {
                    override fun getResponseCode(): Int = throw SocketTimeoutException("slow")
                }
            }

        val error = assertThrows(UpdateException::class.java) { failing.text(asset, 10) }

        assertEquals(UpdateProblem.Network, error.problem)
    }

    @Test
    fun theProgressCallbackCanStopADownload() {
        answers[asset] = Triple(200, ByteArray(200_000), null)

        assertThrows(IllegalStateException::class.java) {
            client.download(asset, tmp.newFile(), 200_000) { error("stop") }
        }
        assertTrue(opened.single().disconnected)
    }
}
