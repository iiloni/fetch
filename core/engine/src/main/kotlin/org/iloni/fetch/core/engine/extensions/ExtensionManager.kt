package org.iloni.fetch.core.engine.extensions

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import org.iloni.fetch.core.engine.EngineSession

/**
 * The engine's add-ons as the app sees them. v1 has exactly one: uBlock Origin, Fetch's
 * built-in ad blocker, installed on first launch from addons.mozilla.org and never bundled
 * (ADR 0004). The engine starts the install when its runtime starts, with the first
 * session; nothing here starts the runtime.
 */
interface ExtensionManager {
    /** What the ad blocker is doing. Starts as [AdBlockerStatus.NotInstalled]. */
    val adBlocker: StateFlow<AdBlockerStatus>

    /**
     * Whether a check, install or update check is running. A working install stays
     * [AdBlockerStatus.Installed] while it is rechecked, so this is how Settings tells that
     * a check it asked for has finished, even when nothing changed.
     */
    val isRunning: StateFlow<Boolean>

    /**
     * Tries the install again now, as the banner's Retry does. Does nothing while a check is
     * running, once uBlock Origin is installed, or before the engine has started (which runs
     * the check itself).
     */
    fun retryInstall()

    /**
     * Rechecks the installed copy against the pinned release, and asks addons.mozilla.org
     * whether a newer release exists, at most once a day unless [force]. uBlock Origin keeps
     * its own filter lists up to date; this only concerns the extension itself.
     */
    fun checkForUpdates(force: Boolean = false)

    /** Whether uBlock Origin says that it is off for the site [page] shows. False until it says anything. */
    fun isAdBlockerOff(page: EngineSession): Flow<Boolean> = flowOf(false)

    /**
     * Opens uBlock Origin's own popup for [page], which has its switch for the site. The page reloads when that is changed.
     * Null while there is no popup to open, and for a private page: uBlock Origin writes the site down for good.
     */
    fun openAdBlocker(page: EngineSession): AdBlockerPopup? = null
}

/** uBlock Origin's popup for a page. Whoever opened it must [close] it. */
interface AdBlockerPopup : AutoCloseable {
    /** Shows the popup. It closes itself by [asking to][org.iloni.fetch.core.engine.EngineSessionState.isCloseRequested]. */
    val session: EngineSession

    override fun close()
}

/** uBlock Origin's state (spec: Engine and privacy). */
sealed interface AdBlockerStatus {
    /** Not installed, or not checked yet because the engine has not started. */
    data object NotInstalled : AdBlockerStatus

    /** Looking for an installed copy. */
    data object Checking : AdBlockerStatus

    /** Downloading the `.xpi` from addons.mozilla.org and verifying its SHA-256. */
    data object Downloading : AdBlockerStatus

    /** GeckoView is installing the verified download. */
    data object Installing : AdBlockerStatus

    /**
     * Installed and enabled. [enabledInPrivate] says whether it also runs in private tabs.
     * [newerOnAmo] is a newer release addons.mozilla.org offers than the one Fetch pins, for
     * maintainers (in Settings); Fetch does not install it on its own.
     */
    data class Installed(
        val version: String,
        val enabledInPrivate: Boolean,
        val newerOnAmo: String? = null,
    ) : AdBlockerStatus

    /**
     * The install could not reach addons.mozilla.org. It is retried on the next launch or by
     * [ExtensionManager.retryInstall]. [attempt] counts the installer's runs, so a retry that
     * fails the same way is still a new value.
     */
    data class OfflineRetry(
        val reason: AdBlockerProblem,
        val attempt: Int = 0,
    ) : AdBlockerStatus

    /** The install failed for a reason a retry is unlikely to fix by itself. [attempt] as for [OfflineRetry]. */
    data class Failed(
        val reason: AdBlockerProblem,
        val attempt: Int = 0,
    ) : AdBlockerStatus
}

/** Why installing uBlock Origin did not work. */
enum class AdBlockerProblem(
    /** Whether the failure is likely temporary, which makes it an [AdBlockerStatus.OfflineRetry]. */
    val isTemporary: Boolean,
) {
    /** No connection, a DNS failure, a timeout or a dropped download. */
    Network(isTemporary = true),

    /** addons.mozilla.org answered with a server error or asked Fetch to slow down. */
    ServerBusy(isTemporary = true),

    /** addons.mozilla.org answered something unexpected: another status, malformed metadata, a file outside it. */
    BadResponse(isTemporary = false),

    /** The download's SHA-256 differs from the pinned hash, so it was discarded. */
    HashMismatch(isTemporary = false),

    /** GeckoView refused the add-on (signature, corrupt file) or the add-on controller failed. */
    InstallRejected(isTemporary = false),
}
