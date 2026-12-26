package org.iloni.fetch.core.engine

/** Where a page keeps things on the device, as far as the dev console shows it. */
enum class StorageArea { Cookies, Local, Session }

/** One thing that a page has stored. */
sealed interface StoredEntry {
    val name: String
    val value: String
}

/** An item of local or session storage. In a list a long [value] [is cut short][isCut]: [DevConsoleBridge.readStoredValue] has all of it. */
data class StoredItem(
    override val name: String,
    override val value: String,
    val isCut: Boolean = false,
) : StoredEntry

data class StoredCookie(
    override val name: String,
    override val value: String,
    /** Without a dot before it: [isHostOnly] says whether the hosts below it have the cookie too. */
    val domain: String,
    val isHostOnly: Boolean = true,
    val path: String = "/",
    val isSecure: Boolean = false,
    val isHttpOnly: Boolean = false,
    val sameSite: SameSite = SameSite.Unset,
    /** In milliseconds since the epoch; null for one that goes with the browser's session. */
    val expiresAt: Long? = null,
    /** Whether the site has it only for pages of its own, and not where it is embedded in others. It cannot be changed. */
    val isPartitioned: Boolean = false,
) : StoredEntry

enum class SameSite { Unset, None, Lax, Strict }

/** What came of reading a [StorageArea]. */
sealed interface StorageRead {
    /**
     * What the page at [host] has there. For cookies that is every one of its host and the domains above it, whatever path
     * and whether or not scripts may see them; not those it has when embedded in another site. There can be more than is
     * here: [omitted] counts what is left out, as there are too many or their names are too long.
     */
    data class Kept(
        /** The page that has it, which every change must name. Another one, or the same loaded again, has another. */
        val document: String,
        val host: String,
        val entries: List<StoredEntry>,
        val omitted: Int = 0,
    ) : StorageRead

    /** The page may not store anything. */
    data object Blocked : StorageRead

    /** There is no web page, or none that is attached. */
    data object Unavailable : StorageRead

    /** The page is too busy to say. */
    data object TimedOut : StorageRead
}

/** What came of reading one item's value. */
sealed interface StoredValueRead {
    data class Found(
        val text: CapturedText,
    ) : StoredValueRead

    /** The page has no such item any more. */
    data object Deleted : StoredValueRead

    /** The page is not there any more. */
    data object Gone : StoredValueRead

    /** The page is too busy to say, or not attached. It may answer another time. */
    data object NoAnswer : StoredValueRead
}

/** What the user has changed of an [area] in the storage of a page. */
sealed interface StorageChange {
    val area: StorageArea

    /** Adds [entry], or has it take the place of [replaces], which goes if the two are not one to the browser, as with another name. */
    data class Put(
        override val area: StorageArea,
        val entry: StoredEntry,
        val replaces: StoredEntry? = null,
    ) : StorageChange

    /** Deletes [entry] and no other one of that name. */
    data class Delete(
        override val area: StorageArea,
        val entry: StoredEntry,
    ) : StorageChange

    /** Deletes all that [DevConsoleBridge.readStorage] tells of, with what it leaves out. */
    data class Clear(
        override val area: StorageArea,
    ) : StorageChange
}

/** What came of a [StorageChange]. */
enum class StorageOutcome {
    Done,

    /** Another one has that name already, for cookies with that domain and path. It is as it was. */
    Exists,

    /** The browser does not accept it as it is, or did not let go of what was to be deleted. */
    Refused,

    /** The site has no room left for it. */
    Full,

    /** The page is not there any more, so nothing was changed. */
    Gone,

    /** The page is not attached, so nothing was changed. */
    Unavailable,

    /** The page was too busy, so nothing was changed. */
    TooBusy,

    /** There was no answer, so it is not known. */
    Unknown,
}
