package org.iloni.fetch.ui.translate

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.SettingsRepository
import org.iloni.fetch.core.data.settings.TranslationOfferSettings
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryIconRow
import org.iloni.fetch.ui.library.displayUrl
import org.iloni.fetch.ui.library.rememberLibraryWriter
import org.iloni.fetch.ui.settings.SettingsDivider
import org.iloni.fetch.ui.settings.SettingsGroup
import org.iloni.fetch.ui.settings.SettingsSwitchRow

/** The end of Settings' Translation page: whether translations are offered, and what they never are for, each to be undone. */
@Composable
fun TranslationOfferPage(
    settings: SettingsRepository,
    modifier: Modifier = Modifier,
) {
    val stored by settings.settings.collectAsStateWithLifecycle(initialValue = null)
    val offers = stored?.translationOffers ?: return
    val write = rememberLibraryWriter()

    fun change(change: (TranslationOfferSettings) -> TranslationOfferSettings) =
        write { settings.changeTranslationOffers(change) }
    SettingsGroup(modifier = modifier, title = stringResource(R.string.translate_offers)) {
        SettingsSwitchRow(
            title = stringResource(R.string.translate_offers_switch),
            detail = stringResource(R.string.translate_offers_detail),
            checked = offers.enabled,
            onCheckedChange = { enabled -> change { it.copy(enabled = enabled) } },
            modifier = Modifier.testTag(OFFERS_SWITCH_TAG),
        )
    }
    if (offers.neverLanguages.isEmpty() && offers.neverSites.isEmpty()) return
    val languages = offers.neverLanguages.toList().byName(LocalConfiguration.current.locales[0])
    val sites = offers.neverSites.sortedBy(::displayUrl)
    SettingsGroup(
        title = stringResource(R.string.translate_offers_never),
        footer = stringResource(R.string.translate_offers_never_footer),
    ) {
        languages.forEachIndexed { index, (language, name) ->
            key(language) {
                if (index > 0) SettingsDivider()
                NeverRow(
                    icon = FetchIcons.Translate,
                    name = name,
                    kind = stringResource(R.string.translate_offers_language),
                    onRemove = { change { it.copy(neverLanguages = it.neverLanguages - language) } },
                    modifier = Modifier.testTag(neverOfferedTag(language)),
                )
            }
        }
        sites.forEachIndexed { index, origin ->
            key(origin) {
                if (index > 0 || languages.isNotEmpty()) SettingsDivider()
                NeverRow(
                    icon = FetchIcons.Site,
                    name = displayUrl(origin),
                    kind = stringResource(R.string.translate_offers_site),
                    onRemove = { change { it.copy(neverSites = it.neverSites - origin) } },
                    modifier = Modifier.testTag(neverOfferedTag(origin)),
                )
            }
        }
    }
}

@Composable
private fun NeverRow(
    icon: ImageVector,
    name: String,
    kind: String,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.translate_offers_again)
    LibraryIconRow(
        icon = icon,
        title = name,
        subtitle = kind,
        onClick = onRemove,
        modifier = modifier.semantics { onClick(label = label, action = null) },
        trailing = {
            Icon(
                imageVector = FetchIcons.Close,
                contentDescription = null,
                tint = FetchTheme.colors.contentMuted,
                modifier = Modifier.padding(horizontal = FetchTheme.spacing.md).size(ICON_SIZE),
            )
        },
    )
}

private val ICON_SIZE = 20.dp

internal const val OFFERS_SWITCH_TAG = "translate_offers_switch"

internal fun neverOfferedTag(what: String): String = "translate_never_$what"
