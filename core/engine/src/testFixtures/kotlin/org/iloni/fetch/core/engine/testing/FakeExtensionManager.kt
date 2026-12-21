package org.iloni.fetch.core.engine.testing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus
import org.iloni.fetch.core.engine.extensions.ExtensionManager

/**
 * An [ExtensionManager] for tests: no runtime, no network. The test sets [status] to play
 * the installer's side and reads what the UI asked for.
 */
class FakeExtensionManager(
    initial: AdBlockerStatus = AdBlockerStatus.NotInstalled,
) : ExtensionManager {
    val status = MutableStateFlow(initial)
    override val adBlocker: StateFlow<AdBlockerStatus> = status.asStateFlow()

    /** Set by the test to play a running check. */
    val running = MutableStateFlow(false)
    override val isRunning: StateFlow<Boolean> = running.asStateFlow()

    var retries = 0
        private set

    /** Every `force` value passed to [checkForUpdates], in order. */
    val updateChecks = mutableListOf<Boolean>()

    override fun retryInstall() {
        retries++
    }

    override fun checkForUpdates(force: Boolean) {
        updateChecks += force
    }
}
