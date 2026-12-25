package org.iloni.fetch.core.engine.extensions

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus.Checking
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus.Downloading
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus.Failed
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus.Installed
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus.Installing
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus.NotInstalled
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus.OfflineRetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest

@OptIn(ExperimentalCoroutinesApi::class)
class UBlockOriginInstallerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val xpi = "a signed uBlock Origin stand-in".toByteArray()
    private val pin =
        UBlockOriginRelease(
            version = "1.77.4",
            fileUrl = "https://addons.mozilla.org/firefox/downloads/file/1/ublock_origin-1.77.4.xpi",
            sha256 = sha256(xpi),
        )

    private val amo = FakeAmo(served = xpi, current = pin)
    private val host = FakeHost()
    private val store = MemoryStore()
    private var now = 1_000_000_000_000L
    private val downloadDir by lazy { tmp.newFolder("extensions") }

    private val logged = mutableListOf<String>()

    private fun TestScope.installer(
        release: UBlockOriginRelease = pin,
        policy: UpdatePolicy = UpdatePolicy.Pinned,
    ) = UBlockOriginInstaller(
        amo = amo,
        store = store,
        downloadDir = downloadDir,
        // Not backgroundScope: advanceUntilIdle only drives foreground work.
        scope = CoroutineScope(StandardTestDispatcher(testScheduler)),
        ioDispatcher = StandardTestDispatcher(testScheduler),
        clock = { now },
        pin = release,
        policy = policy,
        log = { message, _ -> logged += message },
    )

    private fun TestScope.statesOf(installer: UBlockOriginInstaller): List<AdBlockerStatus> {
        val states = mutableListOf<AdBlockerStatus>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { installer.adBlocker.collect { states += it } }
        return states
    }

    @Test
    fun firstLaunchDownloadsVerifiesInstallsAndAllowsPrivateTabs() =
        runTest {
            val installer = installer()
            val states = statesOf(installer)

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(
                listOf(NotInstalled, Checking, Downloading, Installing, Installed("1.77.4", enabledInPrivate = true)),
                states,
            )
            assertEquals(listOf(pin.fileUrl), amo.downloads)
            assertEquals(listOf(xpi.toList()), host.installedBytes)
            assertEquals(listOf(UBlockOrigin.ID), host.privateRequests)
            assertTrue("the download is deleted", downloadDir.listFiles().orEmpty().isEmpty())
        }

    @Test
    fun anInstalledPinnedCopyShortCircuits() =
        runTest {
            host.extensions +=
                InstalledExtension(UBlockOrigin.ID, "1.77.4", enabled = true, allowedInPrivateBrowsing = true)
            store.lastUpstreamCheckMs = now
            val installer = installer()
            val states = statesOf(installer)

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(listOf(NotInstalled, Checking, Installed("1.77.4", enabledInPrivate = true)), states)
            assertEquals(emptyList<String>(), amo.downloads)
            assertEquals(0, amo.currentCalls)
            assertEquals(emptyList<String>(), host.privateRequests)
        }

    @Test
    fun anInstalledCopyNotYetAllowedInPrivateTabsIsAllowed() =
        runTest {
            host.extensions +=
                InstalledExtension(UBlockOrigin.ID, "1.77.4", enabled = true, allowedInPrivateBrowsing = false)
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(Installed("1.77.4", enabledInPrivate = true), installer.adBlocker.value)
            assertEquals(listOf(UBlockOrigin.ID), host.privateRequests)
            assertEquals(emptyList<String>(), amo.downloads)
        }

    @Test
    fun aDisabledCopyIsEnabled() =
        runTest {
            host.extensions +=
                InstalledExtension(UBlockOrigin.ID, "1.77.4", enabled = false, allowedInPrivateBrowsing = true)
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(listOf(UBlockOrigin.ID), host.enableRequests)
            assertEquals(Installed("1.77.4", enabledInPrivate = true), installer.adBlocker.value)
        }

    @Test
    fun anOlderCopyIsUpgradedToThePin() =
        runTest {
            host.extensions +=
                InstalledExtension(UBlockOrigin.ID, "1.70.0", enabled = true, allowedInPrivateBrowsing = true)
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(listOf(pin.fileUrl), amo.downloads)
            assertEquals(Installed("1.77.4", enabledInPrivate = true), installer.adBlocker.value)
        }

    @Test
    fun aFailedUpgradeKeepsTheOlderCopy() =
        runTest {
            host.extensions +=
                InstalledExtension(UBlockOrigin.ID, "1.70.0", enabled = true, allowedInPrivateBrowsing = true)
            amo.downloadError = IOException("offline")
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(Installed("1.70.0", enabledInPrivate = true), installer.adBlocker.value)
            assertEquals(listOf("Installing uBlock Origin 1.77.4 failed: Network"), logged)
        }

    @Test
    fun aRefusedUpgradeIsLoggedAndTriedAgain() =
        runTest {
            host.extensions +=
                InstalledExtension(UBlockOrigin.ID, "1.70.0", enabled = true, allowedInPrivateBrowsing = true)
            host.installError = IllegalStateException("ERROR_CORRUPT_FILE")
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()
            assertEquals(Installed("1.70.0", enabledInPrivate = true), installer.adBlocker.value)
            assertEquals(listOf("Installing uBlock Origin 1.77.4 failed: InstallRejected"), logged)

            installer.checkForUpdates(force = true)
            advanceUntilIdle()
            assertEquals(2, amo.downloads.size)
        }

    @Test
    fun aPostponedUpgradeKeepsTheOlderCopyAndIsNoFailure() =
        runTest {
            host.extensions +=
                InstalledExtension(UBlockOrigin.ID, "1.70.0", enabled = true, allowedInPrivateBrowsing = true)
            host.installError = InstallPostponedException(Exception("-101"))
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(Installed("1.70.0", enabledInPrivate = true), installer.adBlocker.value)
            assertEquals(listOf("uBlock Origin 1.77.4 replaces 1.70.0 at the next start"), logged)
        }

    @Test
    fun aPostponedUpgradeKeepsItsDownloadUntilTheNextStart() =
        runTest {
            host.extensions +=
                InstalledExtension(UBlockOrigin.ID, "1.70.0", enabled = true, allowedInPrivateBrowsing = true)
            host.installError = InstallPostponedException(Exception("-101"))
            installer().attach(host)
            advanceUntilIdle()
            assertEquals(listOf(xpi.toList()), downloadDir.listFiles().orEmpty().map { it.readBytes().toList() })

            // The next process: GeckoView has applied the upgrade.
            host.extensions[0] = host.extensions[0].copy(version = "1.77.4")
            val next = installer()
            next.attach(host)
            advanceUntilIdle()

            assertEquals(Installed("1.77.4", enabledInPrivate = true), next.adBlocker.value)
            assertEquals(listOf(pin.fileUrl), amo.downloads)
            assertTrue(downloadDir.listFiles().orEmpty().isEmpty())
        }

    @Test
    fun aWaitingUpgradeIsNotReplacedByAnOlderRelease() =
        runTest {
            host.extensions +=
                InstalledExtension(UBlockOrigin.ID, "1.70.0", enabled = true, allowedInPrivateBrowsing = true)
            host.installError = InstallPostponedException(Exception("-101"))
            amo.current =
                UBlockOriginRelease("1.78.0", "https://addons.mozilla.org/firefox/downloads/file/2/u.xpi", sha256(xpi))
            val installer = installer(policy = UpdatePolicy.FollowAmo)
            installer.attach(host)
            advanceUntilIdle()

            amo.currentError = IOException("offline")
            installer.checkForUpdates(force = true)
            advanceUntilIdle()

            assertEquals(listOf(amo.current.fileUrl), amo.downloads)
        }

    @Test
    fun aWaitingUpgradeIsNotDownloadedAgain() =
        runTest {
            host.extensions +=
                InstalledExtension(UBlockOrigin.ID, "1.70.0", enabled = true, allowedInPrivateBrowsing = true)
            host.installError = InstallPostponedException(Exception("-101"))
            val installer = installer()
            installer.attach(host)
            advanceUntilIdle()
            val states = statesOf(installer)

            installer.retryInstall()
            installer.checkForUpdates(force = true)
            advanceUntilIdle()

            assertEquals(listOf(pin.fileUrl), amo.downloads)
            assertEquals("AMO is still asked for newer releases", 2, amo.currentCalls)
            assertEquals(listOf(Installed("1.70.0", enabledInPrivate = true)), states)
        }

    @Test
    fun aPostponedInstallWithoutAnOlderCopyFailsAndCanBeRetried() =
        runTest {
            host.installError = InstallPostponedException(Exception("-101"))
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()
            assertEquals(Failed(AdBlockerProblem.InstallRejected, attempt = 1), installer.adBlocker.value)
            assertEquals(listOf("Installing uBlock Origin 1.77.4 was postponed without an older copy"), logged)

            host.installError = null
            installer.retryInstall()
            advanceUntilIdle()
            assertEquals(Installed("1.77.4", enabledInPrivate = true), installer.adBlocker.value)
        }

    @Test
    fun offlineFirstLaunchOffersRetryAndRetryInstalls() =
        runTest {
            amo.downloadError = IOException("Unable to resolve host")
            amo.currentError = IOException("Unable to resolve host")
            val installer = installer()
            val states = statesOf(installer)

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(OfflineRetry(AdBlockerProblem.Network, attempt = 1), installer.adBlocker.value)
            assertTrue(downloadDir.listFiles().orEmpty().isEmpty())
            assertEquals(0L, store.lastUpstreamCheckMs)

            amo.downloadError = null
            installer.retryInstall()
            advanceUntilIdle()

            assertEquals(
                listOf(
                    NotInstalled,
                    Checking,
                    Downloading,
                    OfflineRetry(AdBlockerProblem.Network, attempt = 1),
                    Checking,
                    Downloading,
                    Installing,
                    Installed("1.77.4", enabledInPrivate = true),
                ),
                states,
            )
        }

    @Test
    fun aBusyServerIsTemporary() =
        runTest {
            amo.downloadError = AdBlockerException(AdBlockerProblem.ServerBusy, "503")
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(OfflineRetry(AdBlockerProblem.ServerBusy, attempt = 1), installer.adBlocker.value)
        }

    @Test
    fun aDownloadWithTheWrongHashIsDiscardedAndNeverInstalled() =
        runTest {
            amo.served = "tampered".toByteArray()
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(Failed(AdBlockerProblem.HashMismatch, attempt = 1), installer.adBlocker.value)
            assertEquals(emptyList<List<Byte>>(), host.installedBytes)
            assertTrue(downloadDir.listFiles().orEmpty().isEmpty())
        }

    @Test
    fun aReleaseOutsideAmoIsNeverDownloaded() =
        runTest {
            val installer = installer(release = pin.copy(fileUrl = "https://example.com/ublock_origin.xpi"))

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(Failed(AdBlockerProblem.BadResponse, attempt = 1), installer.adBlocker.value)
            assertEquals(emptyList<String>(), amo.downloads)
        }

    @Test
    fun geckoRefusingTheAddOnFails() =
        runTest {
            host.installError = IllegalStateException("ERROR_SIGNEDSTATE_REQUIRED")
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(Failed(AdBlockerProblem.InstallRejected, attempt = 1), installer.adBlocker.value)
            assertTrue(downloadDir.listFiles().orEmpty().isEmpty())
        }

    @Test
    fun anInstallThatIsNotUBlockOriginFails() =
        runTest {
            host.installAs = "someone-else@example.com"
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(Failed(AdBlockerProblem.InstallRejected, attempt = 1), installer.adBlocker.value)
        }

    @Test
    fun aControllerThatCannotListFails() =
        runTest {
            host.listError = IllegalStateException("runtime shut down")
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(Failed(AdBlockerProblem.InstallRejected, attempt = 1), installer.adBlocker.value)
        }

    @Test
    fun privateTabsThatCannotBeAllowedStillInstall() =
        runTest {
            host.privateError = IllegalStateException("no")
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(Installed("1.77.4", enabledInPrivate = false), installer.adBlocker.value)
        }

    @Test
    fun leftoverDownloadsAreRemoved() =
        runTest {
            File(downloadDir, "ublock-origin.xpi.part").writeText("interrupted")
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertTrue(downloadDir.listFiles().orEmpty().isEmpty())
        }

    @Test
    fun nothingRunsBeforeTheEngineStarts() =
        runTest {
            val installer = installer()

            installer.retryInstall()
            installer.checkForUpdates(force = true)
            advanceUntilIdle()

            assertEquals(NotInstalled, installer.adBlocker.value)
            assertEquals(0, amo.currentCalls)
        }

    @Test
    fun retryDoesNothingOnceInstalled() =
        runTest {
            val installer = installer()
            installer.attach(host)
            advanceUntilIdle()

            installer.retryInstall()
            advanceUntilIdle()

            assertEquals(1, host.listCalls)
        }

    @Test
    fun updateChecksAskAmoAtMostOnceADay() =
        runTest {
            host.extensions +=
                InstalledExtension(UBlockOrigin.ID, "1.77.4", enabled = true, allowedInPrivateBrowsing = true)
            store.lastUpstreamCheckMs = now - HOUR
            val installer = installer()
            val states = statesOf(installer)

            installer.attach(host)
            advanceUntilIdle()
            installer.checkForUpdates()
            advanceUntilIdle()

            assertEquals(0, amo.currentCalls)
            assertEquals(listOf(NotInstalled, Checking, Installed("1.77.4", enabledInPrivate = true)), states)

            now += UBlockOriginInstaller.UPDATE_CHECK_INTERVAL_MS
            installer.checkForUpdates()
            advanceUntilIdle()
            assertEquals(1, amo.currentCalls)
            assertEquals(now, store.lastUpstreamCheckMs)

            installer.checkForUpdates()
            advanceUntilIdle()
            assertEquals(1, amo.currentCalls)

            installer.checkForUpdates(force = true)
            advanceUntilIdle()
            assertEquals(2, amo.currentCalls)
        }

    @Test
    fun aForcedCheckOfACurrentInstallReportsRunningThoughTheStatusStays() =
        runTest {
            host.extensions +=
                InstalledExtension(UBlockOrigin.ID, "1.77.4", enabled = true, allowedInPrivateBrowsing = true)
            val installer = installer()
            installer.attach(host)
            advanceUntilIdle()
            assertFalse(installer.isRunning.value)
            val installed = installer.adBlocker.value

            installer.checkForUpdates(force = true)
            assertTrue(installer.isRunning.value)
            advanceUntilIdle()

            assertFalse(installer.isRunning.value)
            assertEquals(installed, installer.adBlocker.value)
        }

    @Test
    fun aClockSetBackwardsMakesTheCheckDue() =
        runTest {
            store.lastUpstreamCheckMs = now + HOUR
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(1, amo.currentCalls)
        }

    @Test
    fun aNewerReleaseOnAmoIsReportedButNotInstalled() =
        runTest {
            amo.current =
                UBlockOriginRelease("1.78.0", "https://addons.mozilla.org/firefox/downloads/file/2/u.xpi", sha256(xpi))
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(Installed("1.77.4", enabledInPrivate = true, newerOnAmo = "1.78.0"), installer.adBlocker.value)
            assertEquals(listOf(pin.fileUrl), amo.downloads)
            assertEquals("1.78.0", store.upstreamVersion)
        }

    @Test
    fun aRememberedNewerReleaseIsReportedWithoutAskingAgain() =
        runTest {
            host.extensions +=
                InstalledExtension(UBlockOrigin.ID, "1.77.4", enabled = true, allowedInPrivateBrowsing = true)
            store.lastUpstreamCheckMs = now
            store.upstreamVersion = "1.78.0"
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(Installed("1.77.4", enabledInPrivate = true, newerOnAmo = "1.78.0"), installer.adBlocker.value)
            assertEquals(0, amo.currentCalls)
        }

    @Test
    fun followingAmoInstallsItsNewerReleaseVerifiedAgainstItsHash() =
        runTest {
            val newer =
                UBlockOriginRelease("1.78.0", "https://addons.mozilla.org/firefox/downloads/file/2/u.xpi", sha256(xpi))
            amo.current = newer
            val installer = installer(policy = UpdatePolicy.FollowAmo)

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(listOf(newer.fileUrl), amo.downloads)
            assertEquals(Installed("1.78.0", enabledInPrivate = true), installer.adBlocker.value)
        }

    @Test
    fun aFailedUpdateCheckDoesNotStopTheInstall() =
        runTest {
            amo.currentError = AdBlockerException(AdBlockerProblem.BadResponse, "garbage")
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(Installed("1.77.4", enabledInPrivate = true), installer.adBlocker.value)
            assertEquals(0L, store.lastUpstreamCheckMs)
        }

    @Test
    fun underThePinAmoIsAskedOnlyAfterTheInstall() =
        runTest {
            val installer = installer()

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(listOf("download", "current"), amo.calls)
        }

    @Test
    fun followingAmoAsksBeforeChoosingWhatToInstall() =
        runTest {
            val installer = installer(policy = UpdatePolicy.FollowAmo)

            installer.attach(host)
            advanceUntilIdle()

            assertEquals(listOf("current", "download"), amo.calls)
        }

    @Test
    fun aRetryThatFailsTheSameWayIsANewStatus() =
        runTest {
            amo.downloadError = IOException("offline")
            val installer = installer()
            installer.attach(host)
            advanceUntilIdle()
            val first = installer.adBlocker.value

            installer.retryInstall()
            advanceUntilIdle()

            assertEquals(OfflineRetry(AdBlockerProblem.Network, attempt = 2), installer.adBlocker.value)
            assertTrue(first != installer.adBlocker.value)
        }

    @Test
    fun anUpdateCheckThatIsNotDueNeverRepeatsAFailedDownload() =
        runTest {
            amo.served = "tampered".toByteArray()
            val installer = installer()
            installer.attach(host)
            advanceUntilIdle()
            val downloads = amo.calls.count { it == "download" }

            installer.checkForUpdates()
            advanceUntilIdle()

            assertEquals(downloads, amo.calls.count { it == "download" })
            assertEquals(Failed(AdBlockerProblem.HashMismatch, attempt = 1), installer.adBlocker.value)
        }

    @Test
    fun aBackgroundUpdateCheckKeepsAWorkingInstallInstalled() =
        runTest {
            host.extensions +=
                InstalledExtension(UBlockOrigin.ID, "1.77.4", enabled = true, allowedInPrivateBrowsing = true)
            store.lastUpstreamCheckMs = now
            val installer = installer()
            val states = statesOf(installer)
            installer.attach(host)
            advanceUntilIdle()

            host.listError = IllegalStateException("controller busy")
            installer.checkForUpdates(force = true)
            advanceUntilIdle()

            assertEquals(listOf(NotInstalled, Checking, Installed("1.77.4", enabledInPrivate = true)), states)
        }

    private class FakeAmo(
        var served: ByteArray,
        var current: UBlockOriginRelease,
    ) : AmoClient {
        var currentError: Exception? = null
        var downloadError: Exception? = null
        var currentCalls = 0
        val downloads = mutableListOf<String>()

        /** "current" and "download", in the order they were asked for. */
        val calls = mutableListOf<String>()

        override fun currentRelease(): UBlockOriginRelease {
            currentCalls++
            calls += "current"
            currentError?.let { throw it }
            return current
        }

        override fun download(
            url: String,
            destination: File,
            maxBytes: Long,
        ) {
            calls += "download"
            downloadError?.let { error ->
                destination.writeText("partial")
                throw error
            }
            downloads += url
            destination.writeBytes(served)
        }
    }

    private inner class FakeHost : ExtensionHost {
        val extensions = mutableListOf<InstalledExtension>()
        val installedBytes = mutableListOf<List<Byte>>()
        val privateRequests = mutableListOf<String>()
        val enableRequests = mutableListOf<String>()
        var listCalls = 0
        var listError: Exception? = null
        var installError: Exception? = null
        var privateError: Exception? = null
        var installAs = UBlockOrigin.ID

        override suspend fun list(): List<InstalledExtension> {
            yield()
            listCalls++
            listError?.let { throw it }
            return extensions.toList()
        }

        override suspend fun install(xpi: File): InstalledExtension {
            yield()
            installError?.let { throw it }
            installedBytes += xpi.readBytes().toList()
            // Gecko reads the version from the add-on's manifest; the stand-in carries the pin's.
            val version =
                amo.downloads.last().let { url ->
                    if (url ==
                        pin.fileUrl
                    ) {
                        pin.version
                    } else {
                        amo.current.version
                    }
                }
            val extension = InstalledExtension(installAs, version, enabled = true, allowedInPrivateBrowsing = false)
            extensions.removeAll { it.id == installAs }
            extensions += extension
            return extension
        }

        override suspend fun enable(id: String): InstalledExtension {
            yield()
            enableRequests += id
            return update(id) { it.copy(enabled = true) }
        }

        override suspend fun setAllowedInPrivateBrowsing(
            id: String,
            allowed: Boolean,
        ): InstalledExtension {
            yield()
            privateError?.let { throw it }
            privateRequests += id
            return update(id) { it.copy(allowedInPrivateBrowsing = allowed) }
        }

        private fun update(
            id: String,
            change: (InstalledExtension) -> InstalledExtension,
        ): InstalledExtension {
            val index = extensions.indexOfFirst { it.id == id }
            return change(extensions[index]).also { extensions[index] = it }
        }
    }

    private class MemoryStore : InstallerStore {
        override var lastUpstreamCheckMs: Long = 0L
        override var upstreamVersion: String? = null
    }

    private companion object {
        const val HOUR = 60L * 60 * 1000

        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
