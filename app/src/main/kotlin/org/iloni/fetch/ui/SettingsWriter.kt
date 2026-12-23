package org.iloni.fetch.ui

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.iloni.fetch.core.data.settings.SettingsRepository

/** Writes to [settings] from the UI. A write that fails is only logged: the setting stays as it was. */
internal class SettingsWriter(
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
) {
    /** Starts on the spot, and finishes even if what asked for it leaves in the same frame. */
    fun write(block: suspend SettingsRepository.() -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                try {
                    settings.block()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(LOG_TAG, "Settings write failed", error)
                }
            }
        }
    }
}

@Composable
internal fun rememberSettingsWriter(settings: SettingsRepository): SettingsWriter {
    val scope = rememberCoroutineScope()
    return remember(settings, scope) { SettingsWriter(settings, scope) }
}

private const val LOG_TAG = "FetchSettings"
