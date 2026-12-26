package org.iloni.fetch.ui.devconsole

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.SameSite
import org.iloni.fetch.core.engine.StorageArea
import org.iloni.fetch.core.engine.StoredCookie
import org.iloni.fetch.core.engine.StoredEntry
import org.iloni.fetch.core.engine.StoredItem

/**
 * One entry of the [area] of the page [document], as the user is changing it: [original], or a new one. It holds what the
 * page has as it is, not as it is shown elsewhere ([visibleText]), or saving would write the marks into it.
 */
@Stable
internal class StorageEditor(
    val area: StorageArea,
    val document: String,
    val host: String,
    val original: StoredEntry?,
) {
    private val cookie = original as? StoredCookie
    val isCookie: Boolean = area == StorageArea.Cookies

    var name by mutableStateOf(original?.name.orEmpty())
    var value by mutableStateOf(original?.value.orEmpty())

    /** With a dot before it for the hosts below it too, as developer tools write it. */
    var domain by mutableStateOf(cookie?.let { if (it.isHostOnly) it.domain else ".${it.domain}" } ?: host)
    var path by mutableStateOf(cookie?.path ?: "/")
    var isSecure by mutableStateOf(cookie?.isSecure ?: false)
    var isHttpOnly by mutableStateOf(cookie?.isHttpOnly ?: false)
    var sameSite by mutableStateOf(cookie?.sameSite ?: SameSite.Unset)
    val firstExpiry: CookieExpiry = cookie?.expiresAt?.let(CookieExpiry::At) ?: CookieExpiry.Session
    var expiry by mutableStateOf(firstExpiry)
    val isPartitioned: Boolean = cookie?.isPartitioned == true

    var stored by mutableStateOf(if ((original as? StoredItem)?.isCut == true) StoredValue.Loading else StoredValue.Whole)
        private set

    /** The value that the page has, all of it once it [is there][stored]. */
    private var firstValue = original?.value.orEmpty()

    /** Whether a change is on its way to the page. */
    var isBusy by mutableStateOf(false)
        private set

    /** Whether the page it is for is gone: nothing can be done to it from here. */
    var isStale by mutableStateOf(false)
        private set
    private var failure by mutableStateOf<StorageProblem?>(null)

    /** Why it can't be saved as it is now, or was not. A new one is not found fault with before anything is typed. */
    val problem: StorageProblem?
        get() = if (isStale) StorageProblem.Gone else failure ?: check().takeIf { it != StorageProblem.NoName || value != "" }

    private val isChanged: Boolean
        get() =
            original == null || name != original.name || value != firstValue ||
                (cookie != null && entry(now = 0) != cookie)

    val canSave: Boolean
        get() = !isBusy && !isStale && stored == StoredValue.Whole && isChanged && check() == null
    val canDelete: Boolean get() = original != null && !isBusy && !isStale

    /** All of the value has come, or null if it is no longer there. */
    fun took(text: CapturedText?) {
        if (stored != StoredValue.Loading) return
        if (text == null) {
            failure = StorageProblem.Gone
            isStale = true
            stored = StoredValue.Cut
            return
        }
        value = text.text
        firstValue = text.text
        stored = if (text.isCut) StoredValue.Cut else StoredValue.Whole
    }

    fun begin() {
        isBusy = true
        failure = null
    }

    fun failed(problem: StorageProblem) {
        isBusy = false
        if (problem == StorageProblem.Gone) isStale = true else failure = problem
    }

    /** What was wrong may no longer be. */
    fun forgetFailure() {
        failure = null
    }

    fun pageHasGone() {
        isBusy = false
        isStale = true
    }

    /** What is to be saved. */
    fun entry(now: Long): StoredEntry {
        if (!isCookie) return StoredItem(name, value)
        val host = domain.trim().lowercase()
        val bare = host.removePrefix(".")
        return StoredCookie(
            // Servers and the engine leave out what is around them, and keyboards put a space after a word.
            name = name.trim(),
            value = value.trim(),
            domain = bare,
            // Without a dot it can only be for this host: the browser takes any other as one with a dot.
            isHostOnly = host == this.host,
            path = path.trim(),
            isSecure = isSecure,
            isHttpOnly = isHttpOnly,
            sameSite = sameSite,
            expiresAt = expiry.time(now),
            isPartitioned = isPartitioned,
        )
    }

    /** What the browser or the page's server would not take, as far as it can be told here. */
    private fun check(): StorageProblem? {
        val entry = entry(now = 0)
        return when {
            // The page may have one without a name, but hardly anybody means to add one.
            entry.name.isEmpty() && original?.name != "" -> StorageProblem.NoName
            entry.name.length > MAX_NAME || entry.value.length > MAX_VALUE -> StorageProblem.TooLong
            entry !is StoredCookie -> null
            entry.name.any { it in "=;" || it.isControl() } -> StorageProblem.BadName
            entry.value.any { it == ';' || it.isControl() } -> StorageProblem.BadValue
            host != entry.domain && !host.endsWith(".${entry.domain}") -> StorageProblem.BadDomain
            entry.domain.isEmpty() -> StorageProblem.BadDomain
            !entry.path.startsWith("/") || entry.path.any { it == ';' || it.isControl() } -> StorageProblem.BadPath
            entry.sameSite == SameSite.None && !entry.isSecure -> StorageProblem.NeedsSecure
            entry.isPartitioned && !entry.isSecure -> StorageProblem.NeedsSecure
            else -> null
        }
    }

    private fun Char.isControl() = this < ' ' || this == '\u007F'

    private companion object {
        /** One with a longer name would not be in the list. */
        const val MAX_NAME = 1024
        const val MAX_VALUE = 64 * 1024
    }
}
