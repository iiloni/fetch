package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.extensions.AdBlockerPopup
import org.iloni.fetch.core.engine.extensions.ExtensionManager
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import java.net.URI
import java.util.WeakHashMap

/**
 * uBlock Origin's toolbar button, which Fetch has in its menu. uBlock Origin keeps the list of sites it is off for to itself and
 * takes no messages from outside, so the switch for a site is the one in its own popup (ADR 0004).
 *
 * GeckoView has no way to say which tab a popup is for: it is for the one that was last [made active][WebExtensionController.setTabActive].
 * Fetch tells it of no other, so the page is active only while its popup is open. Methods run on the main thread.
 */
internal class AdBlockerPopups(
    private val controller: () -> WebExtensionController,
    private val createSession: () -> GeckoEngineSession,
    private val scope: CoroutineScope,
) {
    /** Whether uBlock Origin is off for each page, by the title of its button there; null until it has said so. */
    private val pages = WeakHashMap<GeckoEngineSession, MutableStateFlow<Boolean?>>()

    private var extension: WebExtension? = null
    private var button: WebExtension.Action? = null

    /** The session that waits for the popup the user has just asked for. */
    private var waiting: GeckoSession? = null

    /** uBlock Origin is installed, or is another copy than before. */
    fun onExtension(extension: WebExtension) {
        this.extension = extension
        extension.setActionDelegate(Button())
        pages.forEach { (page, isOff) -> listen(page, isOff) }
    }

    fun attach(page: GeckoEngineSession) {
        val isOff = MutableStateFlow<Boolean?>(null)
        pages[page] = isOff
        listen(page, isOff)
    }

    private fun listen(
        page: GeckoEngineSession,
        isOff: MutableStateFlow<Boolean?>,
    ) {
        page.session.webExtensionController.setActionDelegate(extension ?: return, PageButton(isOff))
    }

    fun isOff(page: EngineSession): Flow<Boolean> = pages[page]?.map { it == true } ?: flowOf(false)

    fun open(page: EngineSession): AdBlockerPopup? {
        // What is chosen there is written to disk, with the site's name.
        if (page !is GeckoEngineSession || page.isPrivate) return null
        val isOff = pages[page] ?: return null
        val button = button ?: return null
        val popup = createSession()
        waiting = popup.session
        controller().setTabActive(page.session, true)
        button.click()
        return Popup(page, popup, isOff)
    }

    private inner class Popup(
        private val page: GeckoEngineSession,
        override val session: GeckoEngineSession,
        isOff: Flow<Boolean?>,
    ) : AdBlockerPopup {
        private var isClosed = false

        private val reloading =
            scope.launch { reloadOnChange(isOff, site = { siteOf(page.state.value.url) }, reload = { page.reload() }) }

        override fun close() {
            if (isClosed) return
            isClosed = true
            if (waiting === session.session) waiting = null
            session.close()
            if (page.session.isOpen) controller().setTabActive(page.session, false)
            scope.launch {
                // A change made just before may not have been told of yet.
                delay(LAST_CHANGE_MS)
                reloading.cancel()
            }
        }
    }

    private inner class Button : WebExtension.ActionDelegate {
        override fun onBrowserAction(
            extension: WebExtension,
            session: GeckoSession?,
            action: WebExtension.Action,
        ) {
            if (session == null) button = action
        }

        override fun onTogglePopup(
            extension: WebExtension,
            action: WebExtension.Action,
        ): GeckoResult<GeckoSession>? = waiting?.let { GeckoResult.fromValue(it) }.also { waiting = null }
    }

    private class PageButton(
        private val isOff: MutableStateFlow<Boolean?>,
    ) : WebExtension.ActionDelegate {
        override fun onBrowserAction(
            extension: WebExtension,
            session: GeckoSession?,
            action: WebExtension.Action,
        ) {
            if (session != null) isOffIn(action.title)?.let { isOff.value = it }
        }
    }

    private companion object {
        /** uBlock Origin puts off its button's changes by up to 0.7 s. */
        const val LAST_CHANGE_MS = 2_000L
    }
}

/** The installer, with what needs the engine's sessions. */
internal class GeckoExtensions(
    installer: ExtensionManager,
    private val popups: AdBlockerPopups,
) : ExtensionManager by installer {
    override fun isAdBlockerOff(page: EngineSession): Flow<Boolean> = popups.isOff(page)

    override fun openAdBlocker(page: EngineSession): AdBlockerPopup? = popups.open(page)
}

/**
 * Whether uBlock Origin is off, by the title of its button: its name with "off" or the number of things blocked in brackets.
 * Null for any other title, such as the one it has before a page: if that ever changes, pages are only not reloaded by themselves.
 */
internal fun isOffIn(title: String?): Boolean? {
    val told = title?.let { TOLD.find(it) }?.groupValues?.get(1) ?: return null
    return when {
        told == "off" -> true
        told.first().isDigit() -> false
        else -> null
    }
}

private val TOLD = Regex("""\(([^()]+)\)$""")

/**
 * Has the page [reload] each time [isOff] changes and stays so for a moment, unless that is because it has gone to another [site].
 * The first word of it is how the page is, and no change.
 */
internal suspend fun reloadOnChange(
    isOff: Flow<Boolean?>,
    site: () -> String,
    reload: () -> Unit,
) {
    var known: Boolean? = null
    var at = site()
    isOff.filterNotNull().collectLatest { now ->
        if (known == null) known = now
        delay(SETTLED_MS)
        val here = site()
        if (now != known && here == at) reload()
        known = now
        at = here
    }
}

private const val SETTLED_MS = 300L

private fun siteOf(url: String): String = runCatching { URI(url).host }.getOrNull() ?: url.substringBefore('?')
