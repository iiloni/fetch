package org.iloni.fetch.core.data.shortcuts

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** A site pinned to the new tab page. */
data class PinnedShortcut(
    val id: Long,
    val title: String,
    val url: String,
    val position: Int,
)

/**
 * The new tab page's pinned shortcuts. Data is local-only in v1; callers depend on this
 * interface so a sync-backed implementation can replace [RoomShortcutRepository] later
 * without touching them (spec: Data).
 */
interface ShortcutRepository {
    /** Shortcuts in display order, updated as they change. */
    fun shortcuts(): Flow<List<PinnedShortcut>>

    /** Pins [url] after the existing shortcuts and returns its id. */
    suspend fun pin(
        title: String,
        url: String,
    ): Long

    /** Changes the shortcut [id] where it is. One that has been unpinned stays so. */
    suspend fun update(
        id: Long,
        title: String,
        url: String,
    )

    /**
     * Puts the shortcuts in the order of [ids], all at once ([inOrder]): one pinned or unpinned
     * since [ids] was read is neither lost nor brought back.
     */
    suspend fun reorder(ids: List<Long>)

    suspend fun unpin(id: Long)

    /** The URLs currently pinned, for marking pinned pages in lists. */
    fun pinnedUrls(): Flow<Set<String>> = shortcuts().map { shortcuts -> shortcuts.mapTo(HashSet()) { it.url } }

    /**
     * Pins [url] if it is not pinned yet, or unpins every shortcut to it: the "Pin to new tab"
     * toggle for a page or bookmark.
     */
    suspend fun setPinned(
        title: String,
        url: String,
        pinned: Boolean,
    )
}

/**
 * These shortcuts in the order of [ids], as [ShortcutRepository.reorder] would leave them: the ones
 * it names trade places among themselves, and any other keeps its own. Ids of no shortcut are ignored.
 */
fun List<PinnedShortcut>.inOrder(ids: List<Long>): List<PinnedShortcut> = inOrder(ids) { it.id }

internal fun <T : Any> List<T>.inOrder(
    ids: List<Long>,
    idOf: (T) -> Long,
): List<T> {
    val byId = associateBy(idOf)
    val named = ids.distinct().mapNotNull(byId::get)
    val isNamed = named.mapTo(HashSet(), idOf)
    val next = named.iterator()
    return map { if (idOf(it) in isNamed) next.next() else it }
}
