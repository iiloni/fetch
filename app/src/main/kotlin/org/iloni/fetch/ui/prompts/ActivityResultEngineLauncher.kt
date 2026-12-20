package org.iloni.fetch.ui.prompts

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.IntentSender
import androidx.activity.result.ActivityResultCaller
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import org.iloni.fetch.core.engine.EngineActivityLauncher

/**
 * Starts the engine's activities (WebAuthn's Google Play services sheets) from an activity
 * and hands their results back, oldest first. Create it while the activity is being
 * constructed: activity results must be registered before it starts.
 *
 * The result data is passed on whatever the result code, since a passkey provider reports
 * its errors (the user cancelled, no credential) inside it, and the engine turns them into
 * the right WebAuthn error for the page. Only no data at all is a plain failure.
 */
class ActivityResultEngineLauncher(
    caller: ActivityResultCaller,
) : EngineActivityLauncher {
    private val waiting = ArrayDeque<(Intent?) -> Unit>()

    private val launcher =
        caller.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            waiting.removeFirstOrNull()?.invoke(result.data)
        }

    override fun launch(
        sender: IntentSender,
        onResult: (Intent?) -> Unit,
    ) {
        waiting.addLast(onResult)
        try {
            launcher.launch(IntentSenderRequest.Builder(sender).build())
        } catch (_: ActivityNotFoundException) {
            waiting.removeLastOrNull()
            onResult(null)
        }
    }

    /** Answers every request still waiting with no result, for an activity going away. */
    fun cancelAll() {
        val pending = waiting.toList()
        waiting.clear()
        pending.forEach { it(null) }
    }
}
