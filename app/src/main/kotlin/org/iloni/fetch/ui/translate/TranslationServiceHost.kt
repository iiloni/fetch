package org.iloni.fetch.ui.translate

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.SettingsRepository
import org.iloni.fetch.core.data.settings.TranslationService
import org.iloni.fetch.ui.rememberSettingsWriter
import org.iloni.fetch.ui.settings.SettingsChoiceRow
import org.iloni.fetch.ui.settings.SettingsChoices
import org.iloni.fetch.ui.settings.SettingsDivider
import org.iloni.fetch.ui.settings.SettingsGroup

/** The choice at the top of Settings' Translation page: what translates pages, and what that means. */
@Composable
fun TranslationServiceHost(
    settings: SettingsRepository,
    modifier: Modifier = Modifier,
) {
    val current by settings.settings.collectAsStateWithLifecycle(initialValue = null)
    val writer = rememberSettingsWriter(settings)
    SettingsGroup(
        modifier = modifier,
        title = stringResource(R.string.translation_service),
        footer = stringResource(R.string.translation_service_footer),
    ) {
        SettingsChoices {
            TranslationService.entries.forEachIndexed { index, service ->
                if (index > 0) SettingsDivider()
                SettingsChoiceRow(
                    title = stringResource(service.title),
                    detail = stringResource(service.detail),
                    selected = current?.translationService == service,
                    onSelect = { writer.write { setTranslationService(service) } },
                    modifier = Modifier.testTag(translationServiceTag(service)),
                )
            }
        }
    }
}

@get:StringRes
private val TranslationService.title: Int
    get() =
        when (this) {
            TranslationService.Device -> R.string.translation_service_device
            TranslationService.Google -> R.string.translation_service_google
        }

@get:StringRes
private val TranslationService.detail: Int
    get() =
        when (this) {
            TranslationService.Device -> R.string.translation_service_device_detail
            TranslationService.Google -> R.string.translation_service_google_detail
        }

internal fun translationServiceTag(service: TranslationService): String = "translation_service_${service.name}"
