package org.iloni.fetch.core.engine.extensions

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** An installed add-on, as GeckoView reports it. */
internal data class InstalledExtension(
    val id: String,
    val version: String,
    val enabled: Boolean,
    val allowedInPrivateBrowsing: Boolean,
)

/**
 * GeckoView's add-on controller, reduced to what [UBlockOriginInstaller] needs, so the
 * installer is tested without a runtime. Calls are made on the main thread.
 */
internal interface ExtensionHost {
    suspend fun list(): List<InstalledExtension>

    /**
     * Installs the signed add-on in [xpi]. Only installs started here pass the permission prompt.
     * Throws [InstallPostponedException] when the engine keeps it for its next start.
     */
    suspend fun install(xpi: File): InstalledExtension

    suspend fun enable(id: String): InstalledExtension

    suspend fun setAllowedInPrivateBrowsing(
        id: String,
        allowed: Boolean,
    ): InstalledExtension
}

/**
 * The engine accepted an upgrade but applies it at its next start, since the running copy asked to
 * be told of upgrades first (`runtime.onUpdateAvailable`), as uBlock Origin does.
 */
internal class InstallPostponedException(
    cause: Throwable,
) : Exception("The install waits for the engine's next start", cause)

/** What the installer remembers between launches. Accessed off the main thread. */
internal interface InstallerStore {
    /** When addons.mozilla.org last answered an update check, in epoch milliseconds; 0 if never. */
    var lastUpstreamCheckMs: Long

    /** The latest release addons.mozilla.org reported. */
    var upstreamVersion: String?
}

/** Which release the installer moves to. */
internal enum class UpdatePolicy {
    /** The release pinned in [UBlockOrigin.Pinned], verified against its pinned hash (ADR 0004). */
    Pinned,

    /**
     * addons.mozilla.org's latest release when it is newer than the pin, verified against the
     * hash AMO reports. Not used: ADR 0004 keeps the installed copy on the reviewed pin.
     */
    FollowAmo,
}

/**
 * Installs uBlock Origin into GeckoView and keeps it on the pinned release (ADR 0004). It
 * runs once the engine's runtime exists ([attach]): it lists the installed add-ons, and only
 * if uBlock Origin is missing or older than the pin downloads the `.xpi` from
 * addons.mozilla.org into [downloadDir], checks its SHA-256, installs it and deletes the
 * download. It then makes sure the add-on is enabled and allowed in private tabs. An upgrade
 * usually waits for the engine's next start: the older copy stays in use and the download is
 * kept until then.
 *
 * At most one run is active at a time; [scope] runs on the main thread (GeckoView's
 * controller calls), and network and file work moves to [ioDispatcher].
 */
internal class UBlockOriginInstaller(
    private val amo: AmoClient,
    private val store: InstallerStore,
    private val downloadDir: File,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pin: UBlockOriginRelease = UBlockOrigin.Pinned,
    private val policy: UpdatePolicy = UpdatePolicy.Pinned,
    private val log: (String, Throwable?) -> Unit = { message, error -> Log.w(TAG, message, error) },
) : ExtensionManager {
    private val status = MutableStateFlow<AdBlockerStatus>(AdBlockerStatus.NotInstalled)
    override val adBlocker: StateFlow<AdBlockerStatus> = status.asStateFlow()

    private val running = MutableStateFlow(false)
    override val isRunning: StateFlow<Boolean> = running.asStateFlow()

    private var host: ExtensionHost? = null
    private var run: Job? = null

    /** Runs so far, so a repeated failure is a new [AdBlockerStatus] value. Touched only by runs. */
    private var attempts = 0

    /** The upgrade that waits for the engine's next start, so this process doesn't download it again. */
    private var waitingVersion: String? = null

    /** When this process last started a run; launches always run, so it lives in memory. */
    private var lastRunMs: Long? = null

    /** The engine's runtime started: check, and install if needed. Later calls do nothing. */
    @Synchronized
    fun attach(host: ExtensionHost) {
        if (this.host != null) return
        this.host = host
        start(Trigger.Launch)
    }

    override fun retryInstall() {
        if (status.value is AdBlockerStatus.Installed) return
        start(Trigger.Retry)
    }

    override fun checkForUpdates(force: Boolean) {
        start(if (force) Trigger.ForcedUpdateCheck else Trigger.UpdateCheck)
    }

    @Synchronized
    private fun start(trigger: Trigger) {
        val host = host ?: return
        if (run?.isActive == true) return
        running.value = true
        run =
            scope.launch {
                try {
                    execute(host, trigger)
                } finally {
                    running.value = false
                }
            }
    }

    private suspend fun execute(
        host: ExtensionHost,
        trigger: Trigger,
    ) {
        val previous = status.value as? AdBlockerStatus.Installed
        val checkUpstream =
            when (trigger) {
                Trigger.Retry -> {
                    false
                }

                Trigger.ForcedUpdateCheck -> {
                    true
                }

                Trigger.Launch -> {
                    withContext(ioDispatcher) {
                        clearDownloads()
                        isUpstreamCheckDue()
                    }
                }

                // Also a day after this process's last run: a failed install never reaches AMO's
                // update check, and must not be downloaded again on every resume.
                Trigger.UpdateCheck -> {
                    lastRunMs?.let { clock() - it in 0 until UPDATE_CHECK_INTERVAL_MS } != true &&
                        withContext(ioDispatcher) { isUpstreamCheckDue() }
                }
            }
        // An update check that is not due does nothing, whatever the status.
        if (trigger == Trigger.UpdateCheck && !checkUpstream) return
        val attempt = ++attempts
        lastRunMs = clock()

        // A working install stays Installed while it is rechecked in the background.
        if (previous == null) status.value = AdBlockerStatus.Checking
        val installed =
            try {
                host.list().firstOrNull { it.id == UBlockOrigin.ID }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                log("Could not list installed add-ons", error)
                status.value = previous ?: AdBlockerStatus.Failed(AdBlockerProblem.InstallRejected, attempt)
                return
            }

        // Under the pin, AMO's answer never changes what is installed, so it is asked after
        // the install rather than delaying it (by up to a timeout when offline).
        var upstream = if (checkUpstream && policy == UpdatePolicy.FollowAmo) fetchUpstream() else null
        val target =
            upstream
                ?.takeIf { policy == UpdatePolicy.FollowAmo && compareVersions(it.version, pin.version) > 0 }
                ?: pin

        var current = installed
        val isWaiting = waitingVersion?.let { compareVersions(it, target.version) >= 0 } == true
        if (current == null || (compareVersions(current.version, target.version) < 0 && !isWaiting)) {
            current =
                try {
                    install(host, target)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: InstallPostponedException) {
                    if (current == null) {
                        // Only a running copy can postpone its upgrade, so this is not expected.
                        // Nothing blocks ads now, so it must not count as installed.
                        log("Installing uBlock Origin ${target.version} was postponed without an older copy", error)
                        status.value = AdBlockerStatus.Failed(AdBlockerProblem.InstallRejected, attempt)
                        return
                    }
                    waitingVersion = target.version
                    log("uBlock Origin ${target.version} replaces ${current.version} at the next start", null)
                    current
                } catch (error: Exception) {
                    val problem = problemOf(error)
                    log("Installing uBlock Origin ${target.version} failed: $problem", error)
                    // An older copy keeps blocking ads; the upgrade is retried on the next launch.
                    current ?: run {
                        status.value =
                            if (problem.isTemporary) {
                                AdBlockerStatus.OfflineRetry(problem, attempt)
                            } else {
                                AdBlockerStatus.Failed(problem, attempt)
                            }
                        return
                    }
                }
        }

        val ready = makeUsable(host, current, attempt) ?: return
        if (checkUpstream && policy == UpdatePolicy.Pinned) upstream = fetchUpstream()
        val latest = upstream?.version ?: withContext(ioDispatcher) { store.upstreamVersion }
        status.value =
            AdBlockerStatus.Installed(
                version = ready.version,
                enabledInPrivate = ready.allowedInPrivateBrowsing,
                newerOnAmo =
                    latest?.takeIf {
                        compareVersions(it, ready.version) > 0 &&
                            compareVersions(it, pin.version) > 0
                    },
            )
    }

    private fun isUpstreamCheckDue(): Boolean {
        val elapsed = clock() - store.lastUpstreamCheckMs
        // A clock set backwards makes the check due rather than postponing it indefinitely.
        return elapsed !in 0 until UPDATE_CHECK_INTERVAL_MS
    }

    /** AMO's latest release, remembered with the time of the check; null if AMO could not be asked. */
    private suspend fun fetchUpstream(): UBlockOriginRelease? =
        try {
            withContext(ioDispatcher) {
                amo.currentRelease().also { release ->
                    store.lastUpstreamCheckMs = clock()
                    store.upstreamVersion = release.version
                    if (release.version == pin.version && release.sha256 != pin.sha256) {
                        log(
                            "AMO reports a different SHA-256 for the pinned ${pin.version}; the pin still applies",
                            null,
                        )
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            log("Update check failed", error)
            null
        }

    private suspend fun install(
        host: ExtensionHost,
        release: UBlockOriginRelease,
    ): InstalledExtension {
        status.value = AdBlockerStatus.Downloading
        val xpi = withContext(ioDispatcher) { download(release) }
        var keepDownload = false
        try {
            status.value = AdBlockerStatus.Installing
            val extension = host.install(xpi)
            if (extension.id != UBlockOrigin.ID) {
                throw AdBlockerException(
                    AdBlockerProblem.InstallRejected,
                    "Installed ${extension.id}, not uBlock Origin",
                )
            }
            return extension
        } catch (error: InstallPostponedException) {
            // If uBlock Origin restarts itself before then, GeckoView installs the upgrade at once,
            // from this file: without it that fails and the waiting upgrade is lost. The next start
            // deletes it.
            keepDownload = true
            throw error
        } finally {
            if (!keepDownload) withContext(NonCancellable + ioDispatcher) { xpi.delete() }
        }
    }

    /** Deletes what a postponed upgrade, or a run the process did not live to finish, left behind. */
    private fun clearDownloads() {
        downloadDir.listFiles()?.forEach(File::delete)
    }

    /** Downloads [release] and checks its SHA-256; the file is deleted unless it is returned. */
    private fun download(release: UBlockOriginRelease): File {
        if (!AmoUrls.isTrusted(release.fileUrl)) {
            throw AdBlockerException(AdBlockerProblem.BadResponse, "Refusing a download outside ${AmoUrls.HOST}")
        }
        downloadDir.mkdirs()
        clearDownloads()
        val file = File(downloadDir, DOWNLOAD_NAME)
        try {
            amo.download(release.fileUrl, file, MAX_XPI_BYTES)
            if (!hasSha256(file, release.sha256)) {
                throw AdBlockerException(
                    AdBlockerProblem.HashMismatch,
                    "uBlock Origin ${release.version} does not match its SHA-256",
                )
            }
            return file
        } catch (error: Throwable) {
            file.delete()
            throw error
        }
    }

    /** Enables [extension] and allows it in private tabs; null (with the status set) if it cannot be enabled. */
    private suspend fun makeUsable(
        host: ExtensionHost,
        extension: InstalledExtension,
        attempt: Int,
    ): InstalledExtension? {
        var current = extension
        try {
            if (!current.enabled) current = host.enable(current.id)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            log("Could not enable uBlock Origin", error)
            status.value = AdBlockerStatus.Failed(AdBlockerProblem.InstallRejected, attempt)
            return null
        }
        try {
            if (!current.allowedInPrivateBrowsing) current = host.setAllowedInPrivateBrowsing(current.id, true)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Regular tabs are still covered; the next launch tries again.
            log("Could not allow uBlock Origin in private tabs", error)
        }
        return current
    }

    private fun problemOf(error: Throwable): AdBlockerProblem =
        when (error) {
            is AdBlockerException -> error.problem
            is IOException -> AdBlockerProblem.Network
            else -> AdBlockerProblem.InstallRejected
        }

    private enum class Trigger { Launch, Retry, UpdateCheck, ForcedUpdateCheck }

    companion object {
        const val UPDATE_CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000

        /** uBlock Origin's `.xpi` is about 6 MB; anything far larger is not it. */
        const val MAX_XPI_BYTES = 64L * 1024 * 1024

        private const val DOWNLOAD_NAME = "ublock-origin.xpi"
        private const val TAG = "FetchAdBlocker"
    }
}

/** [InstallerStore] in a small private preferences file, read on first use. */
internal class SharedPreferencesInstallerStore(
    context: Context,
) : InstallerStore {
    private val prefs by lazy { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) }

    override var lastUpstreamCheckMs: Long
        get() = prefs.getLong(LAST_CHECK, 0L)
        set(value) = prefs.edit().putLong(LAST_CHECK, value).apply()

    override var upstreamVersion: String?
        get() = prefs.getString(UPSTREAM_VERSION, null)
        set(value) = prefs.edit().putString(UPSTREAM_VERSION, value).apply()

    private companion object {
        const val FILE = "fetch_extensions"
        const val LAST_CHECK = "ublock_origin_last_update_check"
        const val UPSTREAM_VERSION = "ublock_origin_upstream_version"
    }
}
