package org.iloni.fetch.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.iloni.fetch.core.data.settings.TranslationOfferSettings
import org.iloni.fetch.core.data.sites.siteOrigin

/**
 * The sites whose pages a translation was offered for since Fetch started, so that each is asked about in words only once, and
 * those where the user sent the offer away. In memory alone, and what private tabs add, their choices included, only until
 * private browsing ends. Main thread only.
 */
internal class TranslationOffers {
    private class Sites {
        val made = mutableSetOf<String>()
        val dismissed = mutableSetOf<String>()
    }

    private val regular = Sites()
    private var private = Sites()
    private val mutablePrivateChoices = MutableStateFlow(TranslationOfferSettings())

    /** What was chosen in private tabs, where the regular choices count too. */
    val privateChoices: StateFlow<TranslationOfferSettings> = mutablePrivateChoices.asStateFlow()

    fun wasMade(
        url: String,
        isPrivate: Boolean,
    ): Boolean = siteOrigin(url) in sites(isPrivate).made

    /** The user has seen the offer, or knows of translating there without it. */
    fun made(
        url: String,
        isPrivate: Boolean,
    ) {
        siteOrigin(url)?.let { sites(isPrivate).made += it }
    }

    fun wasDismissed(
        url: String,
        isPrivate: Boolean,
    ): Boolean = siteOrigin(url) in sites(isPrivate).dismissed

    /** The user does not want the offer on this site. */
    fun dismissed(
        url: String,
        isPrivate: Boolean,
    ) {
        siteOrigin(url)?.let { sites(isPrivate).dismissed += it }
    }

    fun changePrivate(change: (TranslationOfferSettings) -> TranslationOfferSettings) =
        mutablePrivateChoices.update(change)

    fun endPrivateBrowsing() {
        private = Sites()
        mutablePrivateChoices.value = TranslationOfferSettings()
    }

    private fun sites(isPrivate: Boolean) = if (isPrivate) private else regular
}
