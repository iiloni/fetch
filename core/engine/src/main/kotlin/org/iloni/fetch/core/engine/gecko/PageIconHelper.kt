package org.iloni.fetch.core.engine.gecko

import android.util.Log
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

/**
 * Fetch's built-in favicon helper (`assets/extensions/favicons`). GeckoView reports a page's
 * title but not its icons, so, as Mozilla's own browsers on GeckoView do, a small extension
 * packaged in the app reads the page's `<link rel="icon">` and tells the app. It only reads;
 * [PageIconLoader] does the fetching.
 *
 * Gecko installs it with the runtime, which takes a moment, so sessions opened meanwhile wait
 * here; Gecko keeps a page's messages until its session listens. Methods run on the main thread.
 */
internal class PageIconHelper(
    controller: WebExtensionController,
) {
    private var extension: WebExtension? = null
    private val waiting = mutableMapOf<GeckoSession, (String, List<DeclaredIcon>) -> Unit>()

    init {
        controller.ensureBuiltIn(LOCATION, ID).accept(
            { installed ->
                extension = installed
                if (installed != null) waiting.forEach { (session, onIcons) -> listen(installed, session, onIcons) }
                waiting.clear()
            },
            { error ->
                // Pages keep their monograms.
                Log.w("FetchFavicons", "Could not install the favicon helper", error)
                waiting.clear()
            },
        )
    }

    /** Calls [onIcons] with the page's address and the icons it declares, for each page [session] shows. */
    fun attach(
        session: GeckoSession,
        onIcons: (pageUrl: String, icons: List<DeclaredIcon>) -> Unit,
    ) {
        val installed = extension
        if (installed != null) listen(installed, session, onIcons) else waiting[session] = onIcons
    }

    fun detach(session: GeckoSession) {
        waiting.remove(session)
        extension?.let { session.webExtensionController.setMessageDelegate(it, null, NATIVE_APP) }
    }

    private fun listen(
        extension: WebExtension,
        session: GeckoSession,
        onIcons: (String, List<DeclaredIcon>) -> Unit,
    ) {
        val delegate =
            object : WebExtension.MessageDelegate {
                override fun onMessage(
                    nativeApp: String,
                    message: Any,
                    sender: WebExtension.MessageSender,
                ): GeckoResult<Any>? {
                    // The sender's address is Gecko's word, unlike anything in the message.
                    if (sender.isTopLevel) declaredIcons(message)?.let { onIcons(sender.url, it) }
                    return null
                }
            }
        session.webExtensionController.setMessageDelegate(extension, delegate, NATIVE_APP)
    }

    internal companion object {
        const val ID = "favicons@fetch.iloni.org"
        const val LOCATION = "resource://android/assets/extensions/favicons/"
        const val NATIVE_APP = "org.iloni.fetch.favicons"
    }
}
