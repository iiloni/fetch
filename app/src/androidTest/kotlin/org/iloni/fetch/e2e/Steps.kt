package org.iloni.fetch.e2e

import android.app.Instrumentation
import android.os.Bundle
import android.os.SystemClock
import org.json.JSONArray

/**
 * How long each step of a test took, for scripts/e2e.py to keep with the run (steps.jsonl): when it began after the
 * test did and how long it took, both in ms, and what it was. One within another is there too, before it.
 */
internal class Steps(
    private val instrumentation: Instrumentation,
) {
    private val start = SystemClock.uptimeMillis()

    /** Tells of it at once, as a test that crashes Fetch, and itself with it, gets to nothing later. */
    fun <T> time(
        name: String,
        action: () -> T,
    ): T {
        val begun = SystemClock.uptimeMillis()
        try {
            return action()
        } finally {
            val step = JSONArray(listOf(begun - start, SystemClock.uptimeMillis() - begun, name.take(NAME_LENGTH)))
            instrumentation.sendStatus(STATUS, Bundle().apply { putString("step", step.toString()) })
        }
    }

    private companion object {
        /** None of the test runner's own. */
        const val STATUS = 90
        const val NAME_LENGTH = 160
    }
}
