package org.iloni.fetch.updates

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.iloni.fetch.ReleaseChannel
import java.io.File

/** What the updater remembers between launches. */
interface UpdateStore {
    /** When a check last completed, or 0. */
    var lastCheckMs: Long

    /** The newest version code already announced, so each release is announced once. */
    var announcedVersionCode: Long
}

/** [UpdateStore] in a small private preferences file, read on first use. */
class SharedPreferencesUpdateStore(
    context: Context,
) : UpdateStore {
    private val prefs by lazy { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) }

    override var lastCheckMs: Long
        get() = prefs.getLong(LAST_CHECK, 0L)
        set(value) = prefs.edit { putLong(LAST_CHECK, value) }

    override var announcedVersionCode: Long
        get() = prefs.getLong(ANNOUNCED, 0L)
        set(value) = prefs.edit { putLong(ANNOUNCED, value) }

    private companion object {
        const val FILE = "fetch_updates"
        const val LAST_CHECK = "last_check"
        const val ANNOUNCED = "announced_version_code"
    }
}

/** Hands a verified APK to Android's installer; implemented over the visible activity. */
interface UpdateInstaller {
    /** Whether the user lets Fetch install apps (`canRequestPackageInstalls`). */
    fun canRequestInstalls(): Boolean

    /** Opens the system screen where the user allows it. */
    fun requestPermission()

    /** Opens Android's installer on [apk]. Throws if no installer takes it. */
    fun launch(apk: File)
}

/**
 * The self-updater (ADR 0005, docs/releases.md). On stable and preview it lists the channel's
 * GitHub Releases, reads the newest one's `fetch-release.json` and, when its version code is
 * above the installed one and it is signed with the installed app's key, offers it. Downloading
 * takes the APK for the device's ABI into [directory], and nothing reaches the installer until
 * it matches the release's published checksums, package, version and signing certificate.
 * Anything downloaded that fails a check, or is cancelled, is deleted. Dev builds are never
 * published, so on [ReleaseChannel.Dev] it stays [UpdateState.Unsupported] and never goes online.
 *
 * Its state changes on [scope]'s thread (the main thread in the app); network and file work run
 * on [io].
 */
class AppUpdater(
    private val channel: ReleaseChannel,
    private val supportedAbis: List<String>,
    private val directory: File,
    private val client: UpdateClient,
    private val packages: PackageInspector,
    private val store: UpdateStore,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val supported: Boolean = channel != ReleaseChannel.Dev

    private val _state = MutableStateFlow(if (supported) UpdateState.Idle else UpdateState.Unsupported)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _announcement = MutableStateFlow<AvailableUpdate?>(null)

    /**
     * A release the launch check found and has not announced before, for a quiet prompt. Call
     * [announced] once it has been shown.
     */
    val announcement: StateFlow<AvailableUpdate?> = _announcement.asStateFlow()

    private var job: Job? = null

    // Which download may still change the state; bumped by each download and cancel.
    @Volatile private var attempt = 0
    private var readyFile: File? = null
    private var launched = false

    /**
     * At launch: clears what an earlier run left in [directory], then checks if the last check is
     * a day old. Only the first call in a process counts, so a recreated activity is not a launch.
     * Does nothing on dev builds.
     */
    fun checkOnLaunch() {
        if (!supported || launched) return
        launched = true
        scope.launch {
            // The preferences file is first read here, off the main thread.
            val last =
                withContext(io) {
                    clearDirectory()
                    store.lastCheckMs
                }
            val now = clock()
            // A check the user started meanwhile has already answered.
            if (_state.value != UpdateState.Idle) return@launch
            if (now - last >= CHECK_INTERVAL_MS || now < last) check(automatic = true)
        }
    }

    /** Checks for a newer release now, unless a check or download is under way or one is ready. */
    fun check() = check(automatic = false)

    private fun check(automatic: Boolean) {
        if (!supported) return
        when (_state.value) {
            UpdateState.Checking, is UpdateState.Downloading, is UpdateState.Verifying, is UpdateState.Ready -> return
            else -> Unit
        }
        _state.value = UpdateState.Checking
        job =
            scope.launch {
                _state.value =
                    try {
                        val (found, announce) =
                            withContext(io) {
                                val found = findUpdate()
                                store.lastCheckMs = clock()
                                found to
                                    (
                                        automatic && found != null &&
                                            found.manifest.versionCode > store.announcedVersionCode
                                    )
                            }
                        when {
                            found == null -> {
                                UpdateState.UpToDate(clock())
                            }

                            else -> {
                                if (announce) _announcement.value = found
                                UpdateState.Available(found)
                            }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        val problem = (error as? UpdateException)?.problem ?: UpdateProblem.Network
                        Log.w(TAG, "Update check failed: ${error.message}", error)
                        if (automatic) {
                            // Only being offline is worth retrying at the next launch; anything
                            // else would ask GitHub again at every start. The launch check stays
                            // quiet: Settings shows the reason once the user checks.
                            if (problem != UpdateProblem.Network) withContext(io) { store.lastCheckMs = clock() }
                            UpdateState.Idle
                        } else {
                            UpdateState.Failed(problem)
                        }
                    }
            }
    }

    /** The announcement has been shown: the same release is not announced again. */
    fun announced() {
        val update = _announcement.value ?: return
        _announcement.value = null
        scope.launch(io) {
            store.announcedVersionCode = maxOf(store.announcedVersionCode, update.manifest.versionCode)
        }
    }

    /**
     * Downloads and verifies the offered update, or the one whose download failed in a way that
     * trying again can fix.
     */
    fun download() {
        val update =
            when (val current = _state.value) {
                is UpdateState.Available -> current.update
                is UpdateState.Failed -> current.update ?: return
                else -> return
            }
        val token = ++attempt
        _state.value = UpdateState.Downloading(update, 0)
        job =
            scope.launch {
                val file = File(directory, "$token-${update.apk.name}")
                try {
                    withContext(io) { fetchAndVerify(update, file, token) }
                    if (token == attempt) {
                        readyFile = file
                        _state.value = UpdateState.Ready(update)
                    } else {
                        withContext(io + NonCancellable) { file.delete() }
                    }
                } catch (error: CancellationException) {
                    withContext(io + NonCancellable) { file.delete() }
                    if (token == attempt) _state.value = UpdateState.Available(update)
                    throw error
                } catch (error: Exception) {
                    withContext(io + NonCancellable) { file.delete() }
                    val problem = (error as? UpdateException)?.problem ?: UpdateProblem.Storage
                    Log.w(TAG, "Update download failed: ${error.message}", error)
                    // A release that failed verification would fail again: it is not offered.
                    if (token ==
                        attempt
                    ) {
                        _state.value = UpdateState.Failed(problem, update.takeIf { problem in RETRYABLE })
                    }
                }
            }
    }

    /** Stops a download under way; the update is offered again. */
    fun cancel() {
        val current = _state.value
        val update =
            when (current) {
                is UpdateState.Downloading -> current.update
                is UpdateState.Verifying -> current.update
                else -> return
            }
        job?.cancel()
        // A later download must not be undone by this one's late cleanup.
        attempt++
        _state.value = UpdateState.Available(update)
    }

    /**
     * Installs the verified download through [installer]: asks for the permission to install apps
     * first if Fetch does not have it, after which [onPermissionResult] carries on.
     */
    fun install(installer: UpdateInstaller) {
        val ready = _state.value as? UpdateState.Ready ?: return
        val file = readyFile
        if (file == null || !file.isFile || file.length() != ready.update.apk.size) {
            discardReady()
            _state.value = UpdateState.Failed(UpdateProblem.Storage, ready.update)
            return
        }
        if (!installer.canRequestInstalls()) {
            _state.value = ready.copy(needsPermission = true)
            installer.requestPermission()
            return
        }
        try {
            installer.launch(file)
            _state.value = ready.copy(needsPermission = false, problem = null)
        } catch (error: Exception) {
            // The verified file is kept: downloading it again would not bring an installer.
            Log.w(TAG, "No installer took the update", error)
            _state.value = ready.copy(needsPermission = false, problem = UpdateProblem.Installer)
        }
    }

    /** Back from the system's "install unknown apps" screen: installs if the user allowed it. */
    fun onPermissionResult(installer: UpdateInstaller) {
        val ready = _state.value as? UpdateState.Ready ?: return
        if (ready.needsPermission && installer.canRequestInstalls()) install(installer)
    }

    private fun discardReady() {
        val file = readyFile ?: return
        readyFile = null
        scope.launch(io) { file.delete() }
    }

    private fun findUpdate(): AvailableUpdate? {
        val installed = packages.installed()
        val (manifest, notes) = latestRelease(installed.packageName)
        if (!UpdateVerification.isUpdate(manifest, installed)) return null
        val apk =
            selectApk(manifest.apks, supportedAbis)
                ?: throw UpdateException(UpdateProblem.BadRelease, "No APK for ${supportedAbis.joinToString()}")
        return AvailableUpdate(manifest = manifest, apk = apk, notes = notes)
    }

    /** The channel's newest release description, and its notes when the API listed them. */
    private fun latestRelease(applicationId: String): Pair<ReleaseManifest, String?> {
        val releases =
            try {
                GitHubReleases.parse(client.text(UpdateUrls.RELEASES_API, MAX_API_BYTES))
            } catch (error: UpdateException) {
                // Anonymous API calls are rate limited per address; stable releases have a
                // fixed "latest" address that is not.
                if (error.problem != UpdateProblem.RateLimited || channel != ReleaseChannel.Stable) throw error
                val text = client.text(UpdateUrls.LATEST_STABLE_MANIFEST, MAX_MANIFEST_BYTES)
                return ReleaseManifests.parse(text, channel, applicationId) to null
            }
        val release =
            GitHubReleases.newest(releases, channel)
                ?: throw UpdateException(UpdateProblem.NoRelease, "No $channel release yet")
        val manifest =
            ReleaseManifests.parse(
                client.text(UpdateUrls.asset(release.tag, ReleaseManifests.NAME), MAX_MANIFEST_BYTES),
                channel,
                applicationId,
            )
        if (manifest.tag != release.tag) {
            throw UpdateException(UpdateProblem.BadRelease, "${release.tag} describes ${manifest.tag}")
        }
        if (manifest.apks.any { it.name !in release.assets || "${it.name}$CHECKSUM_SUFFIX" !in release.assets }) {
            throw UpdateException(UpdateProblem.BadRelease, "${release.tag} lacks an APK it describes")
        }
        return manifest to release.notes
    }

    private suspend fun fetchAndVerify(
        update: AvailableUpdate,
        file: File,
        token: Int,
    ) {
        val manifest = update.manifest
        val apk = update.apk
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw UpdateException(UpdateProblem.Storage, "Could not create $directory")
        }
        // Earlier attempts' leftovers; a cancelled one still writing keeps its own open file.
        directory.listFiles()?.filter { it != file }?.forEach { it.delete() }
        val checksum =
            UpdateVerification.parseChecksum(
                client.text(UpdateUrls.asset(manifest.tag, "${apk.name}$CHECKSUM_SUFFIX"), MAX_CHECKSUM_BYTES),
                apk.name,
            )
        val context = currentCoroutineContext()
        var shownPercent = -1
        client.download(UpdateUrls.asset(manifest.tag, apk.name), file, apk.size) { bytes ->
            context.ensureActive()
            val percent = (bytes * PERCENT / apk.size).toInt()
            if (percent != shownPercent) {
                shownPercent = percent
                advanceDownload(token, UpdateState.Downloading(update, bytes))
            }
        }
        context.ensureActive()
        advanceDownload(token, UpdateState.Verifying(update))
        // The file must be the published one before Android parses it as a package.
        UpdateVerification.verifyDigest(apk, checksum, file.length(), sha256Of(file))
        UpdateVerification.verifyPackage(manifest, apk, packages.archive(file), packages.installed())
    }

    /**
     * Moves download [token] on to [next], unless it has been cancelled or replaced meanwhile.
     * Checked and set at once, so a cancel on the main thread always wins.
     */
    private fun advanceDownload(
        token: Int,
        next: UpdateState,
    ) {
        _state.update { current -> if (token == attempt && current is UpdateState.Downloading) next else current }
    }

    private fun clearDirectory() {
        directory.listFiles()?.forEach { it.deleteRecursively() }
    }

    companion object {
        const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000

        /** Download failures that another try may get past. */
        private val RETRYABLE =
            setOf(
                UpdateProblem.Network,
                UpdateProblem.RateLimited,
                UpdateProblem.Storage,
                UpdateProblem.ChecksumMismatch,
            )
        private const val CHECKSUM_SUFFIX = ".sha256"
        private const val MAX_API_BYTES = 2 * 1024 * 1024
        private const val MAX_MANIFEST_BYTES = 64 * 1024
        private const val MAX_CHECKSUM_BYTES = 1024
        private const val PERCENT = 100
        private const val TAG = "FetchUpdates"
    }
}
