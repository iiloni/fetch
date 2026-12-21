package org.iloni.fetch.updates

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.ReleaseChannel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File

/** The self-updater's checks, download, verification and install handoff (ADR 0005). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class AppUpdaterTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val arm64 = "arm64 apk bytes".toByteArray()
    private val universal = "universal apk bytes".toByteArray()
    private val client = FakeUpdateClient()
    private val packages = FakePackages()
    private val store = MemoryStore()
    private val installer = FakeInstaller()
    private var now = 10 * AppUpdater.CHECK_INTERVAL_MS
    private lateinit var directory: File

    private fun stableRelease(
        version: String = "0.2.0",
        versionCode: Long = 1_200_000_012,
        notes: String? = "## Changes\n- feat: something new",
    ) {
        client.texts[UpdateUrls.RELEASES_API] =
            "[" + releaseJson("v$version", body = notes) + "," + releaseJson("v0.1.0") + "]"
        publish(version, "stable", STABLE_ID, versionCode)
    }

    private fun publish(
        version: String,
        channel: String,
        applicationId: String,
        versionCode: Long,
    ) {
        val apks = listOf(Triple("arm64-v8a", arm64, null), Triple("universal", universal, null))
        client.texts[UpdateUrls.asset("v$version", ReleaseManifests.NAME)] =
            manifestJson(version, channel, applicationId, versionCode, apks = apks)
        for ((abi, bytes) in listOf("arm64-v8a" to arm64, "universal" to universal)) {
            val name = "fetch-$version-$abi.apk"
            client.files[UpdateUrls.asset("v$version", name)] = bytes
            client.texts[UpdateUrls.asset("v$version", "$name.sha256")] = "${sha256(bytes)}  $name\n"
        }
        packages.archive = identity(packageName = applicationId, versionName = version, versionCode = versionCode)
    }

    private fun TestScope.updater(
        channel: ReleaseChannel = ReleaseChannel.Stable,
        abis: List<String> = listOf("arm64-v8a", "armeabi-v7a"),
    ): AppUpdater {
        directory = File(tmp.root, "updates")
        val dispatcher = StandardTestDispatcher(testScheduler)
        return AppUpdater(
            channel = channel,
            supportedAbis = abis,
            directory = directory,
            client = client,
            packages = packages,
            store = store,
            // The test's own scope: advanceUntilIdle runs it to the end, and runTest waits for it.
            scope = this,
            io = dispatcher,
            clock = { now },
        )
    }

    private fun TestScope.availableUpdater(channel: ReleaseChannel = ReleaseChannel.Stable): AppUpdater =
        updater(channel).also {
            it.check()
            advanceUntilIdle()
            check(it.state.value is UpdateState.Available) { it.state.value }
        }

    private fun TestScope.readyUpdater(): AppUpdater =
        availableUpdater().also {
            it.download()
            advanceUntilIdle()
            check(it.state.value is UpdateState.Ready) { it.state.value }
        }

    @Test
    fun devBuildsNeverUpdateOrGoOnline() =
        runTest {
            val updater = updater(ReleaseChannel.Dev)

            updater.checkOnLaunch()
            updater.check()
            updater.download()
            advanceUntilIdle()

            assertEquals(UpdateState.Unsupported, updater.state.value)
            assertFalse(updater.supported)
            assertTrue(client.requests.isEmpty())
        }

    @Test
    fun aNewerStableReleaseIsOfferedWithItsNotesAndTheArm64Apk() =
        runTest {
            stableRelease()
            val updater = updater()

            updater.check()
            assertEquals(UpdateState.Checking, updater.state.value)
            advanceUntilIdle()

            val update = (updater.state.value as UpdateState.Available).update
            assertEquals("0.2.0", update.version)
            assertEquals("arm64-v8a", update.apk.abi)
            assertEquals("## Changes\n- feat: something new", update.notes)
            assertEquals(
                listOf(UpdateUrls.RELEASES_API, UpdateUrls.asset("v0.2.0", ReleaseManifests.NAME)),
                client.requests,
            )
            assertEquals(now, store.lastCheckMs)
            // Asked for, so not announced.
            assertNull(updater.announcement.value)
        }

    @Test
    fun aDeviceWithoutArm64TakesTheUniversalApk() =
        runTest {
            stableRelease()
            val updater = updater(abis = listOf("x86_64"))

            updater.check()
            advanceUntilIdle()

            assertEquals("universal", (updater.state.value as UpdateState.Available).update.apk.abi)
        }

    @Test
    fun theSameOrAnOlderVersionCodeIsUpToDate() =
        runTest {
            stableRelease(versionCode = 1_200_000_005)
            packages.installed = identity(versionName = "0.1.0", versionCode = 1_200_000_005)
            val updater = updater()

            updater.check()
            advanceUntilIdle()

            assertEquals(UpdateState.UpToDate(now), updater.state.value)
        }

    @Test
    fun previewTakesOnlyPreviewReleases() =
        runTest {
            packages.installed =
                identity(packageName = PREVIEW_ID, versionName = "0.1.0-preview", versionCode = 1_200_000_005)
            client.texts[UpdateUrls.RELEASES_API] =
                "[" +
                releaseJson(
                    "v0.9.0",
                ) + "," + releaseJson("v0.3.0-preview") + "," + releaseJson("v0.2.0-preview") +
                "]"
            publish("0.3.0-preview", "preview", PREVIEW_ID, 1_200_000_030)
            val updater = availableUpdater(ReleaseChannel.Preview)

            assertEquals("0.3.0-preview", (updater.state.value as UpdateState.Available).update.version)
            assertFalse(client.requests.any { "v0.9.0" in it })
        }

    @Test
    fun aChannelWithoutReleasesSaysSo() =
        runTest {
            client.texts[UpdateUrls.RELEASES_API] = "[" + releaseJson("v0.1.0-preview") + "]"
            val updater = updater()

            updater.check()
            advanceUntilIdle()

            assertEquals(UpdateState.Failed(UpdateProblem.NoRelease), updater.state.value)
            assertEquals(0L, store.lastCheckMs)
        }

    @Test
    fun aBuildSignedWithAnotherKeyIsToldItCannotUpdate() =
        runTest {
            stableRelease()
            packages.installed = packages.installed.copy(signerSha256 = setOf(OTHER_CERT))
            val updater = updater()

            updater.check()
            advanceUntilIdle()

            assertEquals(UpdateState.Failed(UpdateProblem.SignatureMismatch), updater.state.value)
        }

    @Test
    fun aDescriptionOfAnotherReleaseOrMissingAssetsIsRefused() =
        runTest {
            stableRelease()
            client.texts[UpdateUrls.asset("v0.2.0", ReleaseManifests.NAME)] = manifestJson(version = "0.1.0")
            val updater = updater()

            updater.check()
            advanceUntilIdle()
            assertEquals(UpdateState.Failed(UpdateProblem.BadRelease), updater.state.value)

            stableRelease()
            client.texts[UpdateUrls.RELEASES_API] =
                "[" + releaseJson("v0.2.0", assets = listOf(ReleaseManifests.NAME, "fetch-0.2.0-arm64-v8a.apk")) + "]"
            updater.check()
            advanceUntilIdle()
            assertEquals(UpdateState.Failed(UpdateProblem.BadRelease), updater.state.value)
        }

    @Test
    fun whileTheApiIsRateLimitedStableFallsBackToTheLatestRelease() =
        runTest {
            stableRelease()
            client.failures[UpdateUrls.RELEASES_API] = UpdateProblem.RateLimited
            client.texts[UpdateUrls.LATEST_STABLE_MANIFEST] =
                client.texts.getValue(UpdateUrls.asset("v0.2.0", ReleaseManifests.NAME))
            val updater = updater()

            updater.check()
            advanceUntilIdle()

            val update = (updater.state.value as UpdateState.Available).update
            assertEquals("0.2.0", update.version)
            assertNull(update.notes)
        }

    @Test
    fun previewHasNoFallbackWhileRateLimited() =
        runTest {
            packages.installed = identity(packageName = PREVIEW_ID, versionCode = 1_200_000_005)
            client.failures[UpdateUrls.RELEASES_API] = UpdateProblem.RateLimited
            val updater = updater(ReleaseChannel.Preview)

            updater.check()
            advanceUntilIdle()

            assertEquals(UpdateState.Failed(UpdateProblem.RateLimited), updater.state.value)
            assertEquals(listOf(UpdateUrls.RELEASES_API), client.requests)
        }

    @Test
    fun aDownloadIsVerifiedThenReadyToInstall() =
        runTest {
            stableRelease()
            packages.installed = identity(versionName = "0.1.0", versionCode = 1_200_000_005)
            val updater = availableUpdater()
            val seen = mutableListOf<UpdateState>()
            client.duringDownload = { seen += updater.state.value }

            updater.download()
            assertEquals(0L, (updater.state.value as UpdateState.Downloading).bytes)
            advanceUntilIdle()

            assertTrue(seen.single() is UpdateState.Downloading)
            assertEquals(arm64.size / 2L, (seen.single() as UpdateState.Downloading).bytes)
            assertTrue(updater.state.value is UpdateState.Ready)
            assertTrue(UpdateUrls.asset("v0.2.0", "fetch-0.2.0-arm64-v8a.apk.sha256") in client.requests)
            val file = directory.listFiles()!!.single()
            assertArrayEquals(arm64, file.readBytes())
            assertEquals(file, packages.inspected.single())
        }

    @Test
    fun aTamperedDownloadIsDiscarded() =
        runTest {
            stableRelease()
            client.files[UpdateUrls.asset("v0.2.0", "fetch-0.2.0-arm64-v8a.apk")] = "arm64 apk BYTES".toByteArray()
            val updater = availableUpdater()

            updater.download()
            advanceUntilIdle()

            val failed = updater.state.value as UpdateState.Failed
            assertEquals(UpdateProblem.ChecksumMismatch, failed.problem)
            assertEquals("0.2.0", failed.update?.version)
            assertTrue(directory.listFiles()!!.isEmpty())
            assertTrue(packages.inspected.isEmpty())
        }

    @Test
    fun aChecksumFileThatDisagreesWithTheDescriptionStopsTheDownload() =
        runTest {
            stableRelease()
            client.texts[UpdateUrls.asset("v0.2.0", "fetch-0.2.0-arm64-v8a.apk.sha256")] =
                "${sha256(universal)}  fetch-0.2.0-arm64-v8a.apk\n"
            val updater = availableUpdater()

            updater.download()
            advanceUntilIdle()

            assertEquals(UpdateProblem.BadRelease, (updater.state.value as UpdateState.Failed).problem)
            assertTrue(directory.listFiles()!!.isEmpty())
        }

    @Test
    fun anApkForAnotherPackageVersionOrKeyIsDiscarded() =
        runTest {
            stableRelease()
            val good = packages.archive!!
            mapOf(
                good.copy(packageName = "com.example.evil") to UpdateProblem.PackageMismatch,
                good.copy(versionCode = 1_200_000_001) to UpdateProblem.VersionMismatch,
                good.copy(versionName = "0.1.0") to UpdateProblem.VersionMismatch,
                good.copy(signerSha256 = setOf(OTHER_CERT)) to UpdateProblem.SignatureMismatch,
                null to UpdateProblem.PackageMismatch,
            ).forEach { (archive, problem) ->
                val updater = availableUpdater()
                packages.archive = archive

                updater.download()
                advanceUntilIdle()

                val failed = updater.state.value as UpdateState.Failed
                assertEquals(archive.toString(), problem, failed.problem)
                // Downloading it again would fail the same way: only a new check is offered.
                assertNull(failed.update)
                assertTrue(directory.listFiles()!!.isEmpty())
            }
        }

    @Test
    fun aDowngradeIsRefusedEvenIfTheInstalledAppMovedOnMeanwhile() =
        runTest {
            stableRelease()
            val updater = availableUpdater()
            // Updated some other way between the check and the download.
            packages.installed = packages.installed.copy(versionCode = 1_200_000_050)

            updater.download()
            advanceUntilIdle()

            assertEquals(UpdateProblem.VersionMismatch, (updater.state.value as UpdateState.Failed).problem)
        }

    @Test
    fun aFailedDownloadCanBeRetried() =
        runTest {
            stableRelease()
            val url = UpdateUrls.asset("v0.2.0", "fetch-0.2.0-arm64-v8a.apk")
            client.failures[url] = UpdateProblem.Network
            val updater = availableUpdater()

            updater.download()
            advanceUntilIdle()
            assertEquals(UpdateProblem.Network, (updater.state.value as UpdateState.Failed).problem)

            client.failures.remove(url)
            updater.download()
            advanceUntilIdle()
            assertTrue(updater.state.value is UpdateState.Ready)
        }

    @Test
    fun cancellingADownloadOffersTheUpdateAgainAndLeavesNoFile() =
        runTest {
            stableRelease()
            val updater = availableUpdater()
            client.duringDownload = { updater.cancel() }

            updater.download()
            advanceUntilIdle()

            assertTrue(updater.state.value is UpdateState.Available)
            assertTrue(directory.listFiles()!!.isEmpty())
            assertTrue(packages.inspected.isEmpty())
        }

    @Test
    fun installingFirstAsksForThePermissionThenCarriesOnOnceAllowed() =
        runTest {
            stableRelease()
            val updater = readyUpdater()
            installer.allowed = false

            updater.install(installer)

            assertEquals(1, installer.permissionRequests)
            assertTrue((updater.state.value as UpdateState.Ready).needsPermission)
            assertTrue(installer.launched.isEmpty())

            // Back without allowing it.
            updater.onPermissionResult(installer)
            assertTrue((updater.state.value as UpdateState.Ready).needsPermission)
            assertTrue(installer.launched.isEmpty())

            installer.allowed = true
            updater.onPermissionResult(installer)

            assertEquals(directory.listFiles()!!.single(), installer.launched.single())
            assertFalse((updater.state.value as UpdateState.Ready).needsPermission)
        }

    @Test
    fun installingWithThePermissionOpensTheInstallerAtOnce() =
        runTest {
            stableRelease()
            val updater = readyUpdater()

            updater.install(installer)

            assertEquals(0, installer.permissionRequests)
            assertEquals(1, installer.launched.size)
        }

    @Test
    fun noInstallerKeepsTheVerifiedFileAndALostFileDownloadsAgain() =
        runTest {
            stableRelease()
            var updater = readyUpdater()
            installer.failure = IllegalStateException("no installer")

            updater.install(installer)
            advanceUntilIdle()

            assertEquals(UpdateProblem.Installer, (updater.state.value as UpdateState.Ready).problem)
            val kept = directory.listFiles()!!.single()

            installer.failure = null
            updater.install(installer)
            assertEquals(kept, installer.launched.single())
            assertNull((updater.state.value as UpdateState.Ready).problem)

            updater = readyUpdater()
            directory.listFiles()!!.forEach { it.delete() }
            updater.install(installer)

            val failed = updater.state.value as UpdateState.Failed
            assertEquals(UpdateProblem.Storage, failed.problem)
            assertEquals("0.2.0", failed.update?.version)
            assertEquals(1, installer.launched.size)
        }

    @Test
    fun aFailedLaunchCheckStaysQuietAndWaitsADayUnlessOffline() =
        runTest {
            client.texts[UpdateUrls.RELEASES_API] = "[]"
            updater().checkOnLaunch()
            advanceUntilIdle()

            assertEquals(now, store.lastCheckMs)
            assertTrue(client.requests.isNotEmpty())

            store.lastCheckMs = 0
            client.failures[UpdateUrls.RELEASES_API] = UpdateProblem.Network
            val offline = updater()
            offline.checkOnLaunch()
            advanceUntilIdle()

            assertEquals(UpdateState.Idle, offline.state.value)
            assertEquals(0L, store.lastCheckMs)
            assertNull(offline.announcement.value)
        }

    @Test
    fun aLaunchCheckDoesNotRedoACheckTheUserStarted() =
        runTest {
            stableRelease()
            val updater = updater()

            updater.checkOnLaunch()
            updater.check()
            advanceUntilIdle()

            assertTrue(updater.state.value is UpdateState.Available)
            assertEquals(1, client.requests.count { it == UpdateUrls.RELEASES_API })
            assertNull(updater.announcement.value)
        }

    @Test
    fun theLaunchCheckRunsOncePerProcessAtMostDailyAndClearsLeftovers() =
        runTest {
            stableRelease()
            val updater = updater()
            directory.mkdirs()
            File(directory, "1-fetch-0.1.0-arm64-v8a.apk").writeText("stale")
            store.lastCheckMs = now - AppUpdater.CHECK_INTERVAL_MS + 1

            updater.checkOnLaunch()
            advanceUntilIdle()

            assertTrue(directory.listFiles()!!.isEmpty())
            assertEquals(UpdateState.Idle, updater.state.value)
            assertTrue(client.requests.isEmpty())

            now += 1
            updater.checkOnLaunch()
            advanceUntilIdle()
            assertTrue(client.requests.isEmpty())

            val next = updater()
            next.checkOnLaunch()
            advanceUntilIdle()
            assertTrue(next.state.value is UpdateState.Available)
        }

    @Test
    fun aReleaseFoundAtLaunchIsAnnouncedOnce() =
        runTest {
            stableRelease()
            val first = updater()

            first.checkOnLaunch()
            advanceUntilIdle()

            assertEquals("0.2.0", first.announcement.value?.version)
            first.announced()
            assertNull(first.announcement.value)
            advanceUntilIdle()
            assertEquals(1_200_000_012L, store.announcedVersionCode)

            now += AppUpdater.CHECK_INTERVAL_MS
            val second = updater()
            second.checkOnLaunch()
            advanceUntilIdle()
            assertTrue(second.state.value is UpdateState.Available)
            assertNull(second.announcement.value)
        }

    private class FakePackages : PackageInspector {
        var installed = identity(versionName = "0.1.0", versionCode = 1_200_000_005)
        var archive: PackageIdentity? = null
        val inspected = mutableListOf<File>()

        override fun installed(): PackageIdentity = installed

        override fun archive(file: File): PackageIdentity? {
            inspected += file
            return archive
        }
    }

    private class MemoryStore : UpdateStore {
        override var lastCheckMs = 0L
        override var announcedVersionCode = 0L
    }

    private class FakeInstaller : UpdateInstaller {
        var allowed = true
        var permissionRequests = 0
        var failure: Exception? = null
        val launched = mutableListOf<File>()

        override fun canRequestInstalls(): Boolean = allowed

        override fun requestPermission() {
            permissionRequests++
        }

        override fun launch(apk: File) {
            failure?.let { throw it }
            launched += apk
        }
    }
}
