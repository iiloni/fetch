package org.iloni.fetch.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.iloni.fetch.core.data.settings.TranslationOfferSettings
import org.iloni.fetch.core.data.sites.siteOrigin

/**
 * The sites whose pages a translation was offered for since Fetch started, so that each is asked about once. One where the user
 * did translate a page is asked about again. In memory alone, and what private tabs add, their choices included, only until
 * private browsing ends. Main thread only.
 */
internal class TranslationOffers {
    private val regular = mutableSetOf<String>()
    private val private = mutableSetOf<String>()
    private val mutablePrivateChoices = MutableStateFlow(TranslationOfferSettings())

    /** What was chosen in private tabs, where the regular choices count too. */
    val privateChoices: StateFlow<TranslationOfferSettings> = mutablePrivateChoices.asStateFlow()

    fun wasMade(
        url: String,
        isPrivate: Boolean,
    ): Boolean = siteOrigin(url) in sites(isPrivate)

    /** The user has seen the offer, or wants the page as it is. */
    fun made(
        url: String,
        isPrivate: Boolean,
    ) {
        siteOrigin(url)?.let { sites(isPrivate) += it }
    }

    /** A page of the site was translated: the next one is likely wanted too. */
    fun taken(
        url: String,
        isPrivate: Boolean,
    ) {
        siteOrigin(url)?.let { sites(isPrivate) -= it }
    }

    fun changePrivate(change: (TranslationOfferSettings) -> TranslationOfferSettings) =
        mutablePrivateChoices.update(change)

    fun endPrivateBrowsing() {
        private.clear()
        mutablePrivateChoices.value = TranslationOfferSettings()
    }

    private fun sites(isPrivate: Boolean) = if (isPrivate) private else regular
}
