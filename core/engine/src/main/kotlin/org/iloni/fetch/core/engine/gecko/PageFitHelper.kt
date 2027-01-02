package org.iloni.fetch.core.engine.gecko

import android.util.Log
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

/**
 * Hears from Fetch's built-in `assets/extensions/pagefit` whether a page fits the screen, as a field in it gets the focus: some
 * time before the keyboard is up. GeckoView has no word for that. Until the first page says so, each is one that scrolls.
 * Methods run on the main thread.
 */
internal class PageFitHelper(
    controller: WebExtensionController,
) {
    private var extension: WebExtension? = null
    private val waiting = mutableMapOf<GeckoSession, (Boolean) -> Unit>()

    init {
        controller.ensureBuiltIn(LOCATION, ID).accept(
            { installed ->
                extension = installed
                if (installed != null) waiting.forEach { (session, onFit) -> listen(installed, session, onFit) }
                waiting.clear()
            },
            { error ->
                Log.w("FetchPageFit", "Could not install the page fit helper", error)
                waiting.clear()
            },
        )
    }

    fun attach(
        session: GeckoSession,
        onFit: (Boolean) -> Unit,
    ) {
        val installed = extension
        if (installed != null) listen(installed, session, onFit) else waiting[session] = onFit
    }

    fun detach(session: GeckoSession) {
        waiting.remove(session)
        extension?.let { session.webExtensionController.setMessageDelegate(it, null, NATIVE_APP) }
    }

    private fun listen(
        extension: WebExtension,
        session: GeckoSession,
        onFit: (Boolean) -> Unit,
    ) {
        val delegate =
            object : WebExtension.MessageDelegate {
                override fun onMessage(
                    nativeApp: String,
                    message: Any,
                    sender: WebExtension.MessageSender,
                ): GeckoResult<Any>? {
                    // The page's word, which only chooses between two ways to the same place.
                    if (sender.isTopLevel) onFit((message as? JSONObject)?.optBoolean("fits") == true)
                    return null
                }
            }
        session.webExtensionController.setMessageDelegate(extension, delegate, NATIVE_APP)
    }

    private companion object {
        const val ID = "pagefit@fetch.iloni.org"
        const val LOCATION = "resource://android/assets/extensions/pagefit/"
        const val NATIVE_APP = "org.iloni.fetch.pagefit"
    }
}
