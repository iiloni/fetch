package org.iloni.fetch.ui.translate

import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.iloni.fetch.R
import org.iloni.fetch.browser.GoogleTranslate
import org.iloni.fetch.browser.TranslationOffers
import org.iloni.fetch.core.data.settings.TranslationOfferSettings
import org.iloni.fetch.core.data.sites.siteOrigin
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.PageTranslation.Stage
import org.iloni.fetch.core.engine.isSameLanguage
import org.iloni.fetch.ui.bar.rememberLast
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.displayUrl
import org.iloni.fetch.ui.peek.LastPlace
import org.iloni.fetch.ui.peek.PeekMenu

/** A page in a [language] the user does not read, on the site of [origin]. */
@Immutable
internal data class TranslationOffer(
    val language: String,
    val origin: String,
    /** It has been made in words, now or on an earlier page of the site: the icon is enough. */
    val isSmall: Boolean,
    val onTake: () -> Unit,
    /** It was sent away. */
    val onDismiss: () -> Unit,
)

/**
 * The offer to translate the page at [url] of [session], for as long as that is in another language. It is made in words for a
 * few seconds of being [in sight][isInSight], and longer for whoever has asked Android for more, or explores by touch; then it is
 * [small][TranslationOffer.isSmall], as it is from the start on a site where it was made before ([offers]). While its menu is
 * open ([isHeld]) the time stands still. It is never made in one of the device's languages, whichever of them is the first.
 */
@Composable
internal fun rememberTranslationOffer(
    offers: TranslationOffers,
    session: EngineSession?,
    url: String?,
    isPrivate: Boolean,
    settings: TranslationOfferSettings?,
    isInSight: Boolean,
    isHeld: Boolean,
): TranslationOffer? {
    if (session == null) return null
    // Of this session from the first frame, never still the last one's.
    val translation by key(session) { session.translation.collectAsStateWithLifecycle() }
    val privateChoices by offers.privateChoices.collectAsStateWithLifecycle()
    val origin = remember(url) { url?.let(::siteOrigin) }
    val language = translation.certainLanguage
    var isSmall by remember(offers, session, language, origin, isPrivate) {
        mutableStateOf(origin != null && offers.wasMade(origin, isPrivate))
    }
    var isDismissed by remember(offers, session, language, origin, isPrivate) {
        mutableStateOf(origin != null && offers.wasDismissed(origin, isPrivate))
    }
    val locales = LocalConfiguration.current.locales
    val isForeign =
        remember(language, locales) {
            language != null && (0 until locales.size()).none { isSameLanguage(locales[it].toLanguageTag(), language) }
        }
    val choices = listOfNotNull(settings, privateChoices.takeIf { isPrivate })
    val stands =
        settings?.enabled == true && isForeign && !isDismissed && !translation.isOn && translation.problem == null &&
            choices.none { it.excludes(language, origin) }

    val timeouts = LocalAccessibilityManager.current
    val context = LocalContext.current
    LaunchedEffect(offers, session, language, origin, isPrivate, stands, isSmall, isInSight, isHeld) {
        if (!stands || isSmall || !isInSight || isHeld || origin == null) return@LaunchedEffect
        val explores = context.getSystemService<AccessibilityManager>()?.isTouchExplorationEnabled == true
        val least = if (explores) OFFER_EXPLORING_MS else OFFER_MS
        // A page that is gone sooner, as one that only sends on to another, has not asked.
        delay(OFFER_SEEN_MS)
        offers.made(origin, isPrivate)
        val whole =
            timeouts?.calculateRecommendedTimeoutMillis(
                least,
                containsIcons = true,
                containsText = true,
                containsControls = true,
            ) ?: least
        delay(whole - OFFER_SEEN_MS)
        isSmall = true
    }
    if (!stands || language == null || origin == null) return null
    return TranslationOffer(
        language = language,
        origin = origin,
        isSmall = isSmall,
        onTake = {
            offers.made(origin, isPrivate)
            isSmall = true
        },
        onDismiss = {
            offers.dismissed(origin, isPrivate)
            isDismissed = true
        },
    )
}

/** A page that is shown translated from a [language], which is null in Google's copy of one. */
@Immutable
internal data class TranslatedPage(
    val language: String?,
    /** The user would rather not have its pill. */
    val onHide: () -> Unit,
)

/**
 * The page at [url] of [session] while it is shown translated, on the device or as Google's copy, whoever asked for that. It has no time of its own:
 * it lasts until the original is back, or the user hides it for this page.
 */
@Composable
internal fun rememberTranslatedPage(
    session: EngineSession?,
    url: String?,
): TranslatedPage? {
    if (session == null) return null
    val translation by key(session) { session.translation.collectAsStateWithLifecycle() }
    val isCopy = remember(url) { url != null && GoogleTranslate.originalOf(url) != null }
    val isTranslated = isCopy || translation.stage == Stage.Translated
    var isHidden by remember(session, url, isTranslated) { mutableStateOf(false) }
    if (url == null || !isTranslated || isHidden) return null
    return TranslatedPage(translation.pair?.from.takeIf { !isCopy }) { isHidden = true }
}

private fun TranslationOfferSettings.excludes(
    language: String?,
    origin: String?,
): Boolean = origin in neverSites || (language != null && neverLanguages.any { isSameLanguage(it, language) })

/** The rows of [TranslationOfferMenu]: what the offer is never to be made for again. */
@Composable
internal fun translationOfferItems(
    offer: TranslationOffer,
    onChange: ((TranslationOfferSettings) -> TranslationOfferSettings) -> Unit,
): List<MenuItem> =
    listOf(
        MenuItem(
            label = stringResource(R.string.translate_offer_never_language, languageLabel(offer.language)),
            icon = FetchIcons.Translate,
            onClick = { onChange { it.copy(neverLanguages = it.neverLanguages + offer.language) } },
            tag = OFFER_NEVER_LANGUAGE_TAG,
        ),
        MenuItem(
            label = stringResource(R.string.translate_offer_never_site, displayUrl(offer.origin)),
            icon = FetchIcons.Site,
            onClick = { onChange { it.copy(neverSites = it.neverSites + offer.origin) } },
            tag = OFFER_NEVER_SITE_TAG,
        ),
    )

/** What the offer's button for more opens, over its pill at the [anchor], in the pixels of what holds this. */
@Composable
internal fun TranslationOfferMenu(
    open: Boolean,
    url: String,
    items: List<MenuItem>,
    anchor: () -> Rect,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // What it had, for its way out: the offer is over by then.
    val (lastUrl, lastItems) = rememberLast((url to items).takeIf { open }) ?: return
    val place = remember { LastPlace() }
    PeekMenu(
        open = open,
        url = lastUrl,
        items =
            lastItems.map {
                it.copy(
                    onClick = {
                        onDismiss()
                        it.onClick()
                    },
                )
            },
        anchor = { place.of(anchor()) },
        onDismiss = onDismiss,
        modifier = modifier,
        title = stringResource(R.string.translate_offer_more),
        isOverPage = true,
    )
}

/** How long a translation is offered in words. */
internal const val OFFER_MS = 10_000L

/** The same with a screen reader, which has to find its way there first. */
internal const val OFFER_EXPLORING_MS = 30_000L

/** After this the user has seen it. */
internal const val OFFER_SEEN_MS = 3_000L

internal const val OFFER_NEVER_LANGUAGE_TAG = "translate_offer_never_language"
internal const val OFFER_NEVER_SITE_TAG = "translate_offer_never_site"
