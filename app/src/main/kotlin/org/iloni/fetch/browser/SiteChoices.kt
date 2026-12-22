package org.iloni.fetch.browser

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The sites with a choice, by origin, as regular and as private tabs see them. */
internal data class SiteChoiceMaps(
    val regular: Map<String, Boolean> = emptyMap(),
    val private: Map<String, Boolean> = emptyMap(),
) {
    fun of(isPrivate: Boolean): Map<String, Boolean> = if (isPrivate) private else regular
}

/**
 * One kind of per-site choice, such as desktop pages or the camera. A site without one follows
 * whatever the choice departs from. Regular tabs' are kept in Room through [save]; private tabs'
 * in memory until private browsing ends. A change shows in [sites] at once, before Room reports it
 * back ([onStored]), so nothing that reads it ever waits on Room. Main thread only.
 */
internal class SiteChoices(
    /** Whether private tabs start from the regular choices, or know nothing of them. */
    private val privateFollowsRegular: Boolean,
    /** Queues a write, in order with every other site choice. */
    private val write: (suspend () -> Unit) -> Unit,
    private val save: suspend (origin: String, choice: Boolean?) -> Unit,
    /** A choice could not be saved, and has been taken back. */
    private val onSaveFailed: (Throwable) -> Unit,
) {
    private var stored = emptyMap<String, Boolean>()

    /** Changes on their way to Room, null for a choice taken back. */
    private val unsaved = mutableMapOf<String, Boolean?>()

    /** Private tabs' own choices; null for a site that has none there, whatever the regular one is. */
    private val privateOwn = mutableMapOf<String, Boolean?>()

    private val mutableSites = MutableStateFlow(SiteChoiceMaps())
    val sites: StateFlow<SiteChoiceMaps> = mutableSites.asStateFlow()

    fun of(
        origin: String?,
        isPrivate: Boolean,
    ): Boolean? = sites.value.of(isPrivate)[origin]

    /** Makes [choice] the site's, or with null leaves it without one. */
    fun set(
        origin: String,
        isPrivate: Boolean,
        choice: Boolean?,
    ) {
        if (isPrivate) {
            if (choice == inherited(origin, isPrivate = true)) privateOwn -= origin else privateOwn[origin] = choice
            publish()
            return
        }
        if (sites.value.regular[origin] == choice) return
        unsaved[origin] = choice
        publish()
        write {
            try {
                save(origin, choice)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (unsaved[origin] == choice) unsaved -= origin
                publish()
                onSaveFailed(e)
            }
        }
    }

    /**
     * Remembers that the user wants [wanted] for the site, where [otherwise] is what a site without
     * a choice gets: wanting that leaves the site without one, so it follows along again.
     */
    fun remember(
        origin: String,
        isPrivate: Boolean,
        wanted: Boolean,
        otherwise: Boolean,
    ) {
        val departsFromRegular = inherited(origin, isPrivate) != null
        set(origin, isPrivate, wanted.takeIf { departsFromRegular || it != otherwise })
    }

    /** Forgets what was chosen for the site; a private tab goes back to what it started from. */
    fun reset(
        origin: String,
        isPrivate: Boolean,
    ) = set(origin, isPrivate, inherited(origin, isPrivate))

    /** Room reported the stored choices: they replace the copy here, but for changes still being written. */
    fun onStored(choices: Map<String, Boolean>) {
        stored = choices
        unsaved.entries.removeAll { (origin, choice) -> choices[origin] == choice }
        publish()
    }

    /** The last private tab closed. */
    fun endPrivateBrowsing() {
        privateOwn.clear()
        publish()
    }

    /** The choice the site starts from, before any of its own: the regular one, in private browsing. */
    fun inherited(
        origin: String,
        isPrivate: Boolean,
    ): Boolean? = if (isPrivate && privateFollowsRegular) sites.value.regular[origin] else null

    private fun publish() {
        val regular = stored.with(unsaved)
        val base = if (privateFollowsRegular) regular else emptyMap()
        mutableSites.value = SiteChoiceMaps(regular, base.with(privateOwn))
    }
}

private fun Map<String, Boolean>.with(changes: Map<String, Boolean?>): Map<String, Boolean> {
    if (changes.isEmpty()) return this
    val merged = toMutableMap()
    changes.forEach { (origin, choice) -> if (choice == null) merged -= origin else merged[origin] = choice }
    return merged
}
