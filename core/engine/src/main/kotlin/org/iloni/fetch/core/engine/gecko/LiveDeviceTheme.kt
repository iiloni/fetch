package org.iloni.fetch.core.engine.gecko

import android.content.res.Configuration

/**
 * The device's theme, which may change before and after the runtime starts. Gecko reads it once, as it starts and from
 * the application, whose configuration can be older than the activity's. After that it hears of a change only through a
 * `GeckoView` that has a session, so not while there is no activity (FET-236). Used on the main thread.
 */
internal class LiveDeviceTheme {
    private var isDark: Boolean? = null
    private var apply: ((Boolean) -> Unit)? = null

    /** Passed on even if it is the same: a view may have told Gecko otherwise since, and Gecko ignores what it knows. */
    fun set(isDark: Boolean) {
        this.isDark = isDark
        apply?.invoke(isDark)
    }

    fun attach(apply: (Boolean) -> Unit) {
        this.apply = apply
        isDark?.let(apply)
    }
}

/** All that Gecko reads of a configuration is whether it is night. */
internal fun nightConfiguration(isDark: Boolean): Configuration =
    Configuration().apply {
        uiMode = if (isDark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
    }
