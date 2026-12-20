package org.iloni.fetch.core.engine.gecko

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.engine.EngineActivityLauncher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoResult
import org.robolectric.Shadows.shadowOf

/** WebAuthn's activity requests always finish: with the result, or failing, never pending. */
@RunWith(AndroidJUnit4::class)
class ActivityForwarderTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val pending: PendingIntent =
        PendingIntent.getActivity(context, 0, Intent("org.iloni.fetch.TEST"), PendingIntent.FLAG_IMMUTABLE)
    private val forwarder = ActivityForwarder()

    private class Outcome<T> {
        var value: T? = null
        var error: Throwable? = null
    }

    private fun <T> GeckoResult<T>.settle(): Outcome<T> {
        val outcome = Outcome<T>()
        accept({ outcome.value = it }, { outcome.error = it })
        shadowOf(Looper.getMainLooper()).idle()
        return outcome
    }

    @Test
    fun withoutAnActivityTheRequestFailsAtOnce() {
        val outcome = forwarder.start(pending).settle()

        assertNull(outcome.value)
        assertTrue(outcome.error is IllegalStateException)
    }

    @Test
    fun theActivityResultCompletesTheRequest() {
        val launched = mutableListOf<IntentSender>()
        val data = Intent().putExtra("fido", "response")
        forwarder.launcher =
            EngineActivityLauncher { sender, onResult ->
                launched += sender
                onResult(data)
            }

        val outcome = forwarder.start(pending).settle()

        assertEquals(listOf(pending.intentSender), launched)
        assertSame(data, outcome.value)
    }

    @Test
    fun aCancelledActivityFailsTheRequest() {
        forwarder.launcher = EngineActivityLauncher { _, onResult -> onResult(null) }

        val outcome = forwarder.start(pending).settle()

        assertTrue(outcome.error is ActivityCancelledException)
    }
}
