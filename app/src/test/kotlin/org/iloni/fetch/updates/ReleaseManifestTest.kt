package org.iloni.fetch.updates

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.ReleaseChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** `fetch-release.json` and GitHub's release list, as the pipeline publishes them (docs/releases.md). */
@RunWith(AndroidJUnit4::class) // org.json is Android's.
class ReleaseManifestTest {
    @Test
    fun readsTheDescriptionReleasePyWrites() {
        val manifest = parsedManifest()

        assertEquals("v0.2.0", manifest.tag)
        assertEquals(ReleaseVersion(0, 2, 0, preview = false), manifest.version)
        assertEquals(ReleaseChannel.Stable, manifest.channel)
        assertEquals(STABLE_ID, manifest.applicationId)
        assertEquals(1_200_000_012L, manifest.versionCode)
        assertEquals(RELEASE_CERT, manifest.signingCertSha256)
        assertEquals(listOf("arm64-v8a", "universal"), manifest.apks.map { it.abi })
        assertEquals("fetch-0.2.0-arm64-v8a.apk", manifest.apks[0].name)
        assertEquals(sha256("arm64".toByteArray()), manifest.apks[0].sha256)
        assertEquals(5L, manifest.apks[0].size)
    }

    @Test
    fun readsAPreviewDescription() {
        val manifest =
            parsedManifest(
                channel = ReleaseChannel.Preview,
                json = manifestJson(version = "0.3.0-preview", channel = "preview", applicationId = PREVIEW_ID),
                applicationId = PREVIEW_ID,
            )

        assertEquals("v0.3.0-preview", manifest.tag)
        assertTrue(manifest.version.preview)
        assertEquals("fetch-0.3.0-preview-universal.apk", manifest.apks[1].name)
    }

    @Test
    fun refusesAnotherChannelsRelease() {
        val preview = manifestJson(version = "0.3.0-preview", channel = "preview", applicationId = PREVIEW_ID)
        assertBad { parsedManifest(json = preview, applicationId = PREVIEW_ID) }
        assertBad { parsedManifest(ReleaseChannel.Preview, manifestJson(), PREVIEW_ID) }
        // A stable version labelled preview, and the reverse, are both refused.
        assertBad { parsedManifest(json = manifestJson(channel = "preview")) }
        assertBad { parsedManifest(ReleaseChannel.Dev, manifestJson(channel = "dev"), "org.iloni.fetch.dev") }
    }

    @Test
    fun refusesAnotherApp() {
        assertBad { parsedManifest(json = manifestJson(applicationId = "org.iloni.fetch.dev")) }
        assertBad { parsedManifest(json = manifestJson(applicationId = "com.example.evil")) }
    }

    @Test
    fun refusesWhatTheSchemaDoesNotAllow() {
        assertBad { parsedManifest(json = manifestJson(schema = 2)) }
        assertBad { parsedManifest(json = manifestJson(tag = "v0.2.1")) }
        assertBad { parsedManifest(json = manifestJson(version = "0.02.0")) }
        assertBad { parsedManifest(json = manifestJson(version = "0.2.0+build")) }
        assertBad { parsedManifest(json = manifestJson(versionCode = 1_100_000_012)) }
        assertBad { parsedManifest(json = manifestJson(versionCode = 1_300_000_000)) }
        assertBad { parsedManifest(json = manifestJson(cert = "AB:CD")) }
        assertBad { parsedManifest(json = manifestJson(cert = RELEASE_CERT.uppercase())) }
        assertBad { parsedManifest(json = manifestJson(apks = emptyList())) }
        assertBad { parsedManifest(json = manifestJson(apks = listOf(Triple("x86", ByteArray(1), null)))) }
        assertBad {
            parsedManifest(json = manifestJson(apks = listOf(Triple("universal", ByteArray(1), "../../evil.apk"))))
        }
        assertBad {
            parsedManifest(json = manifestJson(apks = listOf(Triple("universal", ByteArray(0), null))))
        }
        assertBad {
            val bytes = ByteArray(1)
            parsedManifest(
                json = manifestJson(apks = listOf(Triple("universal", bytes, null), Triple("universal", bytes, null))),
            )
        }
        assertBad { parsedManifest(json = "not json") }
        assertBad { parsedManifest(json = "{}") }
    }

    @Test
    fun versionsCompareBySemVerCore() {
        val versions = listOf("0.10.0", "0.2.0", "1.0.0", "0.2.10", "0.2.9").map { ReleaseVersion.parse(it)!! }

        assertEquals(listOf("0.2.0", "0.2.9", "0.2.10", "0.10.0", "1.0.0"), versions.sorted().map { it.toString() })
        assertEquals(ReleaseVersion(0, 2, 0, true), ReleaseVersion.ofTag("v0.2.0-preview"))
        assertNull(ReleaseVersion.ofTag("0.2.0"))
        assertNull(ReleaseVersion.parse("0.2.0-preview.1"))
        assertNull(ReleaseVersion.parse("0.2"))
        assertNull(ReleaseVersion.parse("01.2.0"))
    }

    @Test
    fun theArm64ApkIsTakenWhereverTheDeviceRunsIt() {
        val apks = parsedManifest().apks

        assertEquals("arm64-v8a", selectApk(apks, listOf("arm64-v8a", "armeabi-v7a", "armeabi"))?.abi)
        assertEquals("universal", selectApk(apks, listOf("armeabi-v7a", "armeabi"))?.abi)
        assertEquals("universal", selectApk(apks, listOf("x86_64"))?.abi)
        assertEquals("universal", selectApk(apks.filter { it.abi == "universal" }, listOf("arm64-v8a"))?.abi)
        assertNull(selectApk(apks.filter { it.abi == "arm64-v8a" }, listOf("x86_64")))
    }

    @Test
    fun theNewestReleaseOfTheChannelIsPicked() {
        val releases =
            GitHubReleases.parse(
                "[" +
                    listOf(
                        releaseJson("v0.4.0-preview"),
                        releaseJson("v0.2.0"),
                        releaseJson("v0.10.0"),
                        releaseJson("v0.11.0", draft = true),
                        releaseJson("v0.12.0", assets = listOf("fetch-0.12.0-universal.apk")),
                        // A stable tag published as a pre-release, and the reverse: neither channel's.
                        releaseJson("v0.13.0", prerelease = true),
                        releaseJson("v0.14.0-preview", prerelease = false),
                        releaseJson("nightly", prerelease = false),
                        releaseJson("v0.3.0-preview"),
                    ).joinToString(",") +
                    "]",
            )

        assertEquals("v0.10.0", GitHubReleases.newest(releases, ReleaseChannel.Stable)?.tag)
        assertEquals("v0.4.0-preview", GitHubReleases.newest(releases, ReleaseChannel.Preview)?.tag)
        assertNull(GitHubReleases.newest(releases, ReleaseChannel.Dev))
        assertNull(GitHubReleases.newest(emptyList(), ReleaseChannel.Stable))
    }

    @Test
    fun releaseNotesAreKeptTrimmedAndOptional() {
        val releases =
            GitHubReleases.parse(
                "[" + releaseJson("v0.2.0", body = "  notes  ") + "," + releaseJson("v0.3.0", body = null) + "]",
            )

        assertEquals("notes", releases[0].notes)
        assertNull(releases[1].notes)
        assertBad { GitHubReleases.parse("{}") }
    }

    private fun assertBad(block: () -> Unit) {
        val error = assertThrows(UpdateException::class.java) { block() }
        assertEquals(UpdateProblem.BadRelease, error.problem)
    }
}
