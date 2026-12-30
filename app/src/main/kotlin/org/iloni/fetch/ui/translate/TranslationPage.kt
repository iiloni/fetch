package org.iloni.fetch.ui.translate

import android.widget.Toast
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.DownloadedLanguage
import org.iloni.fetch.core.engine.PageTranslator
import org.iloni.fetch.core.engine.TranslationException
import org.iloni.fetch.core.engine.TranslationProblem
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryIconRow
import org.iloni.fetch.ui.library.rememberLibraryWriter
import org.iloni.fetch.ui.prompts.ActionEmphasis
import org.iloni.fetch.ui.prompts.PromptAction
import org.iloni.fetch.ui.prompts.PromptDialog
import org.iloni.fetch.ui.settings.SettingsActionRow
import org.iloni.fetch.ui.settings.SettingsDivider
import org.iloni.fetch.ui.settings.SettingsGroup
import java.util.Locale

/** Settings' Translation page: the languages [translator] has downloaded with the room they take, each to be deleted. */
@Composable
fun TranslationPageHost(
    translator: PageTranslator,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptics = FetchTheme.haptics
    val locale = LocalConfiguration.current.locales[0]
    val write = rememberLibraryWriter()
    var reads by remember { mutableIntStateOf(0) }
    var languages by remember { mutableStateOf<List<DownloadedLanguage>?>(null) }
    var problem by remember { mutableStateOf<TranslationProblem?>(null) }
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(translator, reads) {
        try {
            languages = translator.downloaded().inOrder(locale)
            problem = null
        } catch (error: TranslationException) {
            languages = null
            problem = error.problem
        }
    }
    SettingsGroup(
        modifier = modifier,
        title = stringResource(R.string.translation_languages),
        footer = stringResource(R.string.translation_languages_footer),
    ) {
        val known = languages
        val failure = problem
        when {
            failure == TranslationProblem.Unsupported -> {
                Note(stringResource(failure.message))
            }

            failure != null -> {
                SettingsActionRow(
                    title = stringResource(R.string.translate_retry),
                    detail = stringResource(failure.message),
                    onClick = {
                        problem = null
                        reads++
                    },
                    modifier = Modifier.testTag(TRANSLATION_RETRY_TAG),
                )
            }

            known == null -> {
                Note(stringResource(R.string.translation_reading))
            }

            known.isEmpty() -> {
                Note(stringResource(R.string.translation_none))
            }

            else -> {
                known.forEachIndexed { index, it ->
                    key(it.language) {
                        if (index > 0) SettingsDivider()
                        DownloadedRow(it, onDelete = { asking = it.language })
                    }
                }
            }
        }
    }
    languages?.firstOrNull { it.language == asking }?.let { chosen ->
        val name = languageLabel(chosen.language)
        val failed = stringResource(R.string.translation_delete_failed, name)
        DeleteLanguageDialog(
            name = name,
            bytes = chosen.bytes,
            onDismiss = { asking = null },
            onConfirm = {
                asking = null
                haptics.confirm()
                write {
                    try {
                        translator.delete(chosen.language)
                    } catch (_: TranslationException) {
                        Toast.makeText(context, failed, Toast.LENGTH_SHORT).show()
                    }
                    reads++
                }
            },
        )
    }
}

/** By name, as the sheet has them. */
private fun List<DownloadedLanguage>.inOrder(locale: Locale): List<DownloadedLanguage> {
    val order = map { it.language }.byName(locale).map { it.first }
    return sortedBy { order.indexOf(it.language) }
}

@Composable
private fun DownloadedRow(
    language: DownloadedLanguage,
    onDelete: () -> Unit,
) {
    val deleteLabel = stringResource(R.string.translation_delete)
    LibraryIconRow(
        icon = FetchIcons.Translate,
        title = languageLabel(language.language),
        subtitle = sizeLabel(language.bytes),
        onClick = onDelete,
        modifier =
            Modifier
                .semantics { onClick(label = deleteLabel, action = null) }
                .testTag(downloadedLanguageTag(language.language)),
        trailing = {
            Icon(
                imageVector = FetchIcons.Delete,
                contentDescription = null,
                tint = FetchTheme.colors.contentMuted,
                modifier = Modifier.padding(horizontal = FetchTheme.spacing.md).size(ICON_SIZE),
            )
        },
    )
}

@Composable
private fun DeleteLanguageDialog(
    name: String,
    bytes: Long,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    PromptDialog(
        title = stringResource(R.string.translation_delete_title, name),
        body = stringResource(R.string.translation_delete_body, sizeLabel(bytes)),
        onDismissRequest = onDismiss,
        actions = {
            PromptAction(stringResource(R.string.prompt_cancel), onClick = onDismiss)
            PromptAction(
                text = stringResource(R.string.translation_delete),
                onClick = onConfirm,
                emphasis = ActionEmphasis.Destructive,
                modifier = Modifier.testTag(TRANSLATION_CONFIRM_TAG),
            )
        },
    )
}

@Composable
private fun Note(text: String) {
    Text(
        text = text,
        style = FetchTheme.typography.body,
        color = FetchTheme.colors.contentMuted,
        modifier = Modifier.padding(FetchTheme.spacing.lg).testTag(TRANSLATION_NOTE_TAG),
    )
}

private val ICON_SIZE = 20.dp

internal const val TRANSLATION_NOTE_TAG = "translation_note"
internal const val TRANSLATION_RETRY_TAG = "translation_retry"
internal const val TRANSLATION_CONFIRM_TAG = "translation_confirm"

internal fun downloadedLanguageTag(language: String): String = "translation_language_$language"
