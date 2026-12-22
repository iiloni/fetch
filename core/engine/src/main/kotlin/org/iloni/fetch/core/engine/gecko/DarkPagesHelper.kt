package org.iloni.fetch.core.engine.gecko

import android.util.Log
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.WebExtension

/**
 * Darkens pages through Fetch's built-in helper (`assets/extensions/darkpages`), which carries
 * Dark Reader's engine (ADR 0006). The app says which pages ([DarkPages]) over a native port that
 * the helper opens; pages open by then follow at once.
 *
 * The helper is installed the first time a page is to be darkened, and stays installed but idle
 * when none is, as while darkening is paused. While every page is darkened, sites are also told the user prefers dark, so
 * those with a dark theme show it. Methods run on the main thread.
 */
internal class DarkPagesHelper(
    private val preferDark: (Boolean) -> Unit,
    private val install: (onConnect: (send: (JSONObject) -> Unit) -> Unit, onFailure: () -> Unit) -> Unit,
) {
    constructor(runtime: GeckoRuntime) : this(
        preferDark = { dark ->
            runtime.settings.preferredColorScheme =
                if (dark) GeckoRuntimeSettings.COLOR_SCHEME_DARK else GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
        },
        install = { onConnect, onFailure -> installInto(runtime, onConnect, onFailure) },
    )

    private var current = DarkPages()
    private var isInstalled = false
    private var send: ((JSONObject) -> Unit)? = null

    fun apply(asked: DarkPages) {
        val pages = asked.effective
        if (pages.enabled != current.enabled) preferDark(pages.enabled)
        current = pages
        send?.invoke(pages.toMessage())
        if (pages.isNeeded && !isInstalled) {
            isInstalled = true
            // Each time the helper starts, such as after Android ended its process, it connects anew.
            install(
                { connection ->
                    send = connection
                    connection(current.toMessage())
                },
                // The next change tries again.
                { isInstalled = false },
            )
        }
    }

    internal companion object {
        const val ID = "darkpages@fetch.iloni.org"
        const val LOCATION = "resource://android/assets/extensions/darkpages/"
        const val NATIVE_APP = "org.iloni.fetch.darkpages"

        private fun installInto(
            runtime: GeckoRuntime,
            onConnect: ((JSONObject) -> Unit) -> Unit,
            onFailure: () -> Unit,
        ) {
            val delegate =
                object : WebExtension.MessageDelegate {
                    override fun onConnect(port: WebExtension.Port) = onConnect(port::postMessage)
                }
            runtime.webExtensionController.ensureBuiltIn(LOCATION, ID).accept(
                { installed -> installed?.setMessageDelegate(delegate, NATIVE_APP) ?: onFailure() },
                { error ->
                    // Pages keep their own colors.
                    Log.w("FetchDarkPages", "Could not install the dark pages helper", error)
                    onFailure()
                },
            )
        }
    }
}
