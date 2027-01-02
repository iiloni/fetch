package org.iloni.fetch.core.engine.gecko

import android.util.Log
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

/**
 * PROTOTYPE (FET-242). Hears from Fetch's built-in `assets/extensions/pagefoot` how tall the bar is that a page fixes to the
 * bottom of the screen. Installed with the first time it is turned on; its pages do nothing while it is off.
 * Methods run on the main thread.
 */
internal class PageFootHelper(
    private val runtime: GeckoRuntime,
) {
    private var extension: WebExtension? = null
    private var isAsked = false
    private var isOn = false
    private val sessions = mutableMapOf<GeckoSession, Pages>()

    fun set(on: Boolean) {
        isOn = on
        sessions.values.forEach { it.tell() }
        if (!on || isAsked) return
        isAsked = true
        runtime.webExtensionController.ensureBuiltIn(LOCATION, ID).accept(
            { installed ->
                extension = installed
                if (installed != null) sessions.forEach { (session, pages) -> listen(installed, session, pages) }
            },
            { error -> Log.w("FetchPageFoot", "Could not install the page foot helper", error) },
        )
    }

    /** Calls [onShare] with the bar's height as a share of the page's width, 0 for none. */
    fun attach(
        session: GeckoSession,
        onShare: (Float) -> Unit,
    ) {
        val pages = Pages(onShare)
        sessions[session] = pages
        extension?.let { listen(it, session, pages) }
    }

    fun detach(session: GeckoSession) {
        sessions.remove(session)
        extension?.let { listen(it, session, null) }
    }

    private fun listen(
        extension: WebExtension,
        session: GeckoSession,
        pages: Pages?,
    ) = session.webExtensionController.setMessageDelegate(extension, pages, NATIVE_APP)

    private inner class Pages(
        private val onShare: (Float) -> Unit,
    ) : WebExtension.MessageDelegate,
        WebExtension.PortDelegate {
        /** Of the page showing. One before it has nothing to say any more. */
        private var port: WebExtension.Port? = null

        override fun onConnect(port: WebExtension.Port) {
            if (!port.sender.isTopLevel) return
            this.port = port
            port.setDelegate(this)
            tell()
        }

        override fun onDisconnect(port: WebExtension.Port) {
            if (port !== this.port) return
            this.port = null
            onShare(0f)
        }

        override fun onPortMessage(
            message: Any,
            port: WebExtension.Port,
        ) {
            if (port === this.port && isOn) onShare(footBarShare(message))
        }

        fun tell() {
            port?.postMessage(JSONObject().put("on", isOn))
            if (!isOn) onShare(0f)
        }
    }

    private companion object {
        const val ID = "pagefoot@fetch.iloni.org"
        const val LOCATION = "resource://android/assets/extensions/pagefoot/"
        const val NATIVE_APP = "org.iloni.fetch.pagefoot"
    }
}

/** What pagefoot.js said of the bar, as a share of the page's width, or 0 when it makes no sense: a page's process may say anything. */
internal fun footBarShare(message: Any?): Float {
    val told = message as? JSONObject ?: return 0f
    val height = told.optDouble("height")
    val width = told.optDouble("width")
    val isPlausible = height.isFinite() && width.isFinite() && height in 32.0..96.0 && width in 100.0..10_000.0
    return if (isPlausible) (height / width).toFloat() else 0f
}
