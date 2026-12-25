package org.iloni.fetch.core.engine.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AmoMetadataTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val hash = "5ffd52b863d5a02a639423e90252f7a7f8866c5599e360970f4d1f69dfc4b74a"

    /** The shape of AMO's v5 listing, trimmed to what matters and a few fields around it. */
    private fun listing(
        guid: String = UBlockOrigin.ID,
        version: String = "1.77.4",
        url: String = "https://addons.mozilla.org/firefox/downloads/file/5316374/ublock_origin-1.77.4.xpi",
        fileHash: String = "sha256:$hash",
    ) = """
        {
          "id": 607454,
          "guid": "$guid",
          "slug": "ublock-origin",
          "name": {"en-US": "uBlock Origin"},
          "current_version": {
            "id": 5960452,
            "version": "$version",
            "channel": "listed",
            "file": {
              "id": 5316374,
              "hash": "$fileHash",
              "size": 6414243,
              "status": "public",
              "url": "$url",
              "permissions": ["storage", "webRequest", "<all_urls>"]
            }
          }
        }
        """.trimIndent()

    @Test
    fun readsCurrentVersionFileUrlAndHash() {
        val release = AmoMetadata.parseAddon(listing())

        // Not the pin itself, which moves on without this answer.
        val url = "https://addons.mozilla.org/firefox/downloads/file/5316374/ublock_origin-1.77.4.xpi"
        assertEquals(UBlockOriginRelease("1.77.4", url, hash), release)
    }

    @Test
    fun normalizesTheHashToLowercase() {
        val release = AmoMetadata.parseAddon(listing(fileHash = "sha256:${hash.uppercase()}"))

        assertEquals(hash, release.sha256)
    }

    @Test
    fun rejectsAnotherAddOn() {
        assertProblem(AdBlockerProblem.BadResponse) { AmoMetadata.parseAddon(listing(guid = "evil@example.com")) }
    }

    @Test
    fun rejectsAFileOutsideAmo() {
        listOf(
            "http://addons.mozilla.org/firefox/downloads/file/1/u.xpi",
            "https://addons.mozilla.org.example.com/u.xpi",
            "https://example.com/addons.mozilla.org/u.xpi",
            "https://cdn.example/u.xpi",
        ).forEach { url ->
            assertProblem(AdBlockerProblem.BadResponse) { AmoMetadata.parseAddon(listing(url = url)) }
        }
    }

    @Test
    fun rejectsAHashThatIsNotSha256() {
        val notSha256 = listOf("sha1:${hash.take(40)}", hash, "sha256:${hash.take(63)}", "sha256:${hash.take(63)}z", "")
        notSha256.forEach { fileHash ->
            assertProblem(AdBlockerProblem.BadResponse) { AmoMetadata.parseAddon(listing(fileHash = fileHash)) }
        }
    }

    @Test
    fun rejectsMalformedAnswers() {
        listOf(
            "",
            "not json",
            "{}",
            """{"guid": "${UBlockOrigin.ID}"}""",
            """{"guid": "${UBlockOrigin.ID}", "current_version": {}}""",
        ).forEach { body ->
            assertProblem(AdBlockerProblem.BadResponse) { AmoMetadata.parseAddon(body) }
        }
        assertProblem(AdBlockerProblem.BadResponse) { AmoMetadata.parseAddon(listing(version = " ")) }
    }

    @Test
    fun allowsOnlyHttpsOnAmoItself() {
        assertTrue(AmoUrls.isTrusted("https://addons.mozilla.org/firefox/downloads/file/1/u.xpi"))
        assertTrue(AmoUrls.isTrusted("https://ADDONS.mozilla.org:443/api/v5/"))
        assertTrue(AmoUrls.isTrusted(AmoUrls.ADDON_API))
        listOf(
            "http://addons.mozilla.org/u.xpi",
            "https://addons.mozilla.org.evil.example/u.xpi",
            "https://evil.example/https://addons.mozilla.org/",
            "https://user@addons.mozilla.org/u.xpi",
            "https://addons.mozilla.org:8443/u.xpi",
            "https://mozilla.org/u.xpi",
            "file:///sdcard/u.xpi",
            "javascript:alert(1)",
            "https://addons.mozilla.org",
            "not a url at all",
            "",
        ).forEach { url -> assertFalse(url, AmoUrls.isTrusted(url)) }
    }

    @Test
    fun theShippedPinIsOnAmoWithAFullHash() {
        assertTrue(AmoUrls.isTrusted(UBlockOrigin.Pinned.fileUrl))
        assertTrue(Regex("[0-9a-f]{64}").matches(UBlockOrigin.Pinned.sha256))
        assertTrue(UBlockOrigin.Pinned.fileUrl.endsWith("-${UBlockOrigin.Pinned.version}.xpi"))
    }

    @Test
    fun sha256MatchesAKnownDigest() {
        val file = tmp.newFile().apply { writeText("abc") }

        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256Of(file))
        assertTrue(hasSha256(file, "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD"))
    }

    @Test
    fun sha256RejectsADifferentFile() {
        val file = tmp.newFile().apply { writeText("abd") }

        assertFalse(hasSha256(file, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"))
        assertFalse(hasSha256(file, ""))
    }

    @Test
    fun comparesReleaseNumbersNumerically() {
        assertTrue(compareVersions("1.10.0", "1.9.9") > 0)
        assertTrue(compareVersions("1.77.4", "1.77.10") < 0)
        assertEquals(0, compareVersions("1.77", "1.77.0"))
        assertTrue(compareVersions("2", "1.99.99") > 0)
    }

    private fun assertProblem(
        problem: AdBlockerProblem,
        block: () -> Unit,
    ) {
        val error = assertThrows(AdBlockerException::class.java, block)
        assertEquals(problem, error.problem)
    }
}
