package org.iloni.fetch.core.engine.gecko

import android.util.Log
import androidx.compose.ui.geometry.Rect
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.core.engine.LinkPreviews
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

/**
 * Holds back the links the user taps, through Fetch's built-in helper (`assets/extensions/linkpreviews`),
 * for the app to preview ([LinkPreviews]). GeckoView's own question before a load names no link, form or
 * script as its cause, and a form's body is gone once it has been refused, so the page's side of a
 * tap is the only safe place to tell.
 *
 * Every page connects to its session over a port, and is told which links to hand over: none, unless the
 * session [offers][setOffered] previews. A preview's own session [keeps][setKeepsTabLinks] the links for a new
 * tab, and those are told from windows the page may stay in touch with by the same means. The helper is installed only
 * while previews are on, or from the first preview on for as long as the app runs, as it would be too late for a tap
 * once one is open. Pages open by then take part at once. Methods run on the main thread.
 */
internal class LinkPreviewHelper(
    private val extension: Extension,
) {
    constructor(runtime: GeckoRuntime) : this(BuiltIn(runtime))

    /** The packaged extension, as far as the helper needs it. */
    interface Extension {
        /** Looks for one that an earlier run of the app has left installed. */
        fun find(onDone: (isInstalled: Boolean) -> Unit)

        fun install(onDone: (isInstalled: Boolean) -> Unit)

        fun uninstall(onDone: () -> Unit)

        /** Has [delegate] hear from the pages [session] shows, while the extension is installed. */
        fun listen(
            session: GeckoSession,
            delegate: WebExtension.MessageDelegate?,
        )
    }

    private var wanted = LinkPreviews.Off

    /** Null until known: Gecko keeps extensions, so one can be left by a run that ended before removing it. */
    private var isInstalled: Boolean? = null
    private var isChanging = false

    /** A session has had links to [keep][setKeepsTabLinks], as the next preview will. */
    private var hasKept = false
    private val isNeeded: Boolean get() = hasKept || wanted != LinkPreviews.Off
    private val pages = mutableMapOf<GeckoSession, SessionPages>()

    /** Which links to hand over, in every session that offers previews, at once. */
    fun set(previews: LinkPreviews) {
        if (previews == wanted && isInstalled != null) return
        wanted = previews
        pages.values.forEach { it.tell() }
        settle()
    }

    /** Tells [onTap] of the links tapped in [session] from now on. */
    fun attach(
        session: GeckoSession,
        onTap: (ReportedTap) -> Unit,
    ) {
        val added = SessionPages(onTap)
        pages[session] = added
        if (isInstalled == true) extension.listen(session, added)
    }

    fun setOffered(
        session: GeckoSession,
        offered: Boolean,
    ) {
        val pages = pages[session] ?: return
        if (pages.isOffered == offered) return
        pages.isOffered = offered
        pages.tell()
    }

    /** Whether [session] is handed the links for a new tab, and only those, whichever are previewed elsewhere. */
    fun setKeepsTabLinks(
        session: GeckoSession,
        keeps: Boolean,
    ) {
        val pages = pages[session] ?: return
        if (pages.keepsTabLinks == keeps) return
        pages.keepsTabLinks = keeps
        pages.tell()
        if (keeps) {
            hasKept = true
            settle()
        }
    }

    fun detach(session: GeckoSession) {
        if (pages.remove(session) != null && isInstalled == true) extension.listen(session, null)
    }

    /** Installs the helper or removes it, one after the other however quickly the setting changes. */
    private fun settle() {
        val needed = isNeeded
        if (isChanging || needed == isInstalled) return
        isChanging = true
        if (needed) {
            extension.install { installed ->
                isChanging = false
                isInstalled = installed
                // One that failed is tried again with the next change; links work as ever meanwhile.
                if (!installed) return@install
                pages.forEach { (session, delegate) -> extension.listen(session, delegate) }
                settle()
            }
        } else if (isInstalled == null) {
            extension.find { found ->
                isChanging = false
                // Wanted by now, it is installed as ever, which also brings it up to date.
                isInstalled = found && !isNeeded
                settle()
            }
        } else {
            extension.uninstall {
                isChanging = false
                isInstalled = false
                pages.values.forEach { it.forget() }
                settle()
            }
        }
    }

    /** The pages of one session: the one showing, and for a moment the one before it. */
    private inner class SessionPages(
        private val onTap: (ReportedTap) -> Unit,
    ) : WebExtension.MessageDelegate,
        WebExtension.PortDelegate {
        var isOffered = false
        var keepsTabLinks = false
        private val ports = mutableSetOf<WebExtension.Port>()

        private val links: String
            get() =
                when {
                    keepsTabLinks -> TAB_LINKS
                    isOffered -> wanted.wire
                    else -> LinkPreviews.Off.wire
                }

        override fun onConnect(port: WebExtension.Port) {
            port.setDelegate(this)
            ports += port
            tell(port)
        }

        override fun onDisconnect(port: WebExtension.Port) {
            ports -= port
        }

        override fun onPortMessage(
            message: Any,
            port: WebExtension.Port,
        ) {
            if (port in ports && links != LinkPreviews.Off.wire) reportedTap(message)?.let(onTap)
        }

        fun tell() = ports.forEach(::tell)

        fun forget() = ports.clear()

        private fun tell(port: WebExtension.Port) {
            port.postMessage(JSONObject().put("links", links))
        }
    }

    private class BuiltIn(
        private val runtime: GeckoRuntime,
    ) : Extension {
        private var installed: WebExtension? = null

        override fun find(onDone: (Boolean) -> Unit) {
            runtime.webExtensionController.list().accept(
                { extensions ->
                    installed = extensions?.firstOrNull { it.id == ID }
                    onDone(installed != null)
                },
                { error ->
                    Log.w(LOG_TAG, "Could not look for the link preview helper", error)
                    onDone(false)
                },
            )
        }

        override fun install(onDone: (Boolean) -> Unit) {
            runtime.webExtensionController.ensureBuiltIn(LOCATION, ID).accept(
                { extension ->
                    installed = extension
                    onDone(extension != null)
                },
                { error ->
                    Log.w(LOG_TAG, "Could not install the link preview helper", error)
                    onDone(false)
                },
            )
        }

        override fun uninstall(onDone: () -> Unit) {
            val extension = installed ?: return onDone()
            installed = null
            runtime.webExtensionController.uninstall(extension).accept(
                { onDone() },
                { error ->
                    // It stays idle: nothing answers its pages any more.
                    Log.w(LOG_TAG, "Could not remove the link preview helper", error)
                    onDone()
                },
            )
        }

        override fun listen(
            session: GeckoSession,
            delegate: WebExtension.MessageDelegate?,
        ) {
            installed?.let { session.webExtensionController.setMessageDelegate(it, delegate, NATIVE_APP) }
        }
    }

    internal companion object {
        const val ID = "linkpreviews@fetch.iloni.org"
        const val LOCATION = "resource://android/assets/extensions/linkpreviews/"
        const val NATIVE_APP = "org.iloni.fetch.linkpreviews"
        private const val LOG_TAG = "FetchLinkPreviews"

        /** What links.js calls the links for a new tab. */
        const val TAB_LINKS = "tabs"

        /** What links.js calls each. */
        val LinkPreviews.wire: String
            get() =
                when (this) {
                    LinkPreviews.Off -> "off"
                    LinkPreviews.OtherSites -> "other"
                    LinkPreviews.All -> "all"
                }
    }
}

/** A tapped link as its page tells of it, measured in the page's own pixels. */
internal data class ReportedTap(
    val url: String,
    val opensNewTab: Boolean,
    val sendsReferrer: Boolean,
    /** Where the link is in what shows of the page, which is [visibleWidth] wide; null when it makes no sense. */
    val box: Rect?,
    val visibleWidth: Float,
) {
    /** [box] on a page drawn [widthPx] wide at [left] and [top]. */
    fun boundsIn(
        left: Float,
        top: Float,
        widthPx: Int,
    ): Rect? {
        val scale = widthPx / visibleWidth
        return box?.let {
            Rect(left + it.left * scale, top + it.top * scale, left + it.right * scale, top + it.bottom * scale)
        }
    }
}

/** What links.js said, or null when it is no web link: a page's process may say anything. */
internal fun reportedTap(message: Any?): ReportedTap? {
    val tap = message as? JSONObject ?: return null
    val url = tap.optString("url")
    if (LinkKind.of(url) != LinkKind.Web) return null

    fun number(name: String): Float = tap.optDouble(name).toFloat()
    val width = number("width")
    val box = Rect(number("left"), number("top"), number("right"), number("bottom"))
    val isPlausible =
        width.isFinite() && width > 0f && listOf(box.left, box.top, box.right, box.bottom).all { it.isFinite() } &&
            box.width >= 0f && box.height >= 0f
    return ReportedTap(
        url = url,
        opensNewTab = tap.optBoolean("newWindow"),
        sendsReferrer = tap.optBoolean("referrer"),
        box = box.takeIf { isPlausible },
        visibleWidth = if (isPlausible) width else 1f,
    )
}
