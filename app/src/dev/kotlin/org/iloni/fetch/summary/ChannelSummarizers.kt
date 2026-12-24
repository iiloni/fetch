package org.iloni.fetch.summary

import android.content.Context
import android.content.pm.PackageManager
import org.iloni.fetch.BuildConfig
import java.io.File

/**
 * Dev's summarizers: ML Kit's two ways to Gemini Nano, which Android's AICore runs (FET-98).
 *
 * They are offered wherever AICore is installed. Asking ML Kit whether the phone has the model would be
 * exact, but ML Kit reports to Google when it is used, so nothing of it runs before the user agrees.
 */
fun onDeviceSummarizers(context: Context): OnDeviceSummarizers? {
    if (BuildConfig.DEBUG) {
        val script = File(context.filesDir, FAKE_SUMMARIZER_FILE)
        if (script.exists()) return fakeSummarizers(script)
    }
    val mlKit = MlKitRuntime(context)
    val hasAiCore by lazy { context.packageManager.hasEnabled(AICORE_PACKAGE) }
    return OnDeviceSummarizers(listOf(MlKitSummarizer(mlKit), MlKitPrompt(mlKit))) { hasAiCore }
}

private fun PackageManager.hasEnabled(packageName: String): Boolean =
    try {
        getApplicationInfo(packageName, 0).enabled
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

/** Visible to Fetch through the `queries` in ML Kit's own manifest. */
private const val AICORE_PACKAGE = "com.google.android.aicore"
