package org.iloni.fetch.browser

import android.content.ComponentCallbacks2

/**
 * How hard Android is asking for memory back (`onTrimMemory`), as what Fetch gives: how many
 * background tabs keep their page open ([sessionsKept], the ones shown last). The rest are
 * suspended, to reopen from their saved state when next shown.
 */
enum class MemoryPressure(
    val sessionsKept: Int,
) {
    /**
     * Fetch left the screen. This comes on every trip to another app, not only when memory is
     * short, so the tabs the user was moving between stay as they are.
     */
    Hidden(sessionsKept = 3),

    /**
     * Fetch is on the list of processes to end (the smaller it is, the longer it lasts), or the
     * device runs low while it is in use.
     */
    Low(sessionsKept = 0),
    ;

    companion object {
        /**
         * What a trim [level] means, or null for one that asks nothing of the tabs. From Android
         * 14 on, apps are only sent `TRIM_MEMORY_UI_HIDDEN` and `TRIM_MEMORY_BACKGROUND`; 12 and
         * 13 also send the `RUNNING_*` levels while the app is in use, whose numbers are lower
         * though they can mean more, and `MODERATE` and `COMPLETE` past `BACKGROUND`.
         */
        @Suppress("DEPRECATION")
        fun of(level: Int): MemoryPressure? =
            when {
                level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> Low
                level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> Hidden
                level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> Low
                else -> null
            }
    }
}
