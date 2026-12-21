package org.iloni.fetch.updates

/** A newer release of the installed channel, and the APK this device would take. */
data class AvailableUpdate(
    val manifest: ReleaseManifest,
    val apk: ReleaseApk,
    /** The release's notes from GitHub, when they were listed (not on the API fallback). */
    val notes: String?,
) {
    val version: String get() = manifest.version.toString()
}

/** Where the self-updater stands (ADR 0005), as Settings' About page shows it. */
sealed interface UpdateState {
    /** Dev builds are never published, so they never update themselves. */
    data object Unsupported : UpdateState

    /** Not checked since launch. */
    data object Idle : UpdateState

    data object Checking : UpdateState

    /** The installed app is the channel's newest release, as of [checkedAtMs]. */
    data class UpToDate(
        val checkedAtMs: Long,
    ) : UpdateState

    data class Available(
        val update: AvailableUpdate,
    ) : UpdateState

    data class Downloading(
        val update: AvailableUpdate,
        val bytes: Long,
    ) : UpdateState {
        val fraction: Float get() = (bytes.toDouble() / update.apk.size).coerceIn(0.0, 1.0).toFloat()
    }

    /** Downloaded; its checksums, package, version and signature are being checked. */
    data class Verifying(
        val update: AvailableUpdate,
    ) : UpdateState

    /**
     * Downloaded and verified, waiting for the user to install it. [needsPermission] once Android
     * has said Fetch may not install apps until the user allows it; [problem] if the last try to
     * open the installer failed.
     */
    data class Ready(
        val update: AvailableUpdate,
        val needsPermission: Boolean = false,
        val problem: UpdateProblem? = null,
    ) : UpdateState

    /**
     * The last step failed. [update] is set when it was a download that another try may get
     * past, so Retry downloads again; otherwise Retry checks again.
     */
    data class Failed(
        val problem: UpdateProblem,
        val update: AvailableUpdate? = null,
    ) : UpdateState
}
