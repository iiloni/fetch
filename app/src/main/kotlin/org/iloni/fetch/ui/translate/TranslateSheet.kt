package org.iloni.fetch.ui.translate

import android.text.format.Formatter
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import org.iloni.fetch.R
import org.iloni.fetch.browser.GoogleTranslate
import org.iloni.fetch.core.data.settings.TranslationService
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.LanguagePair
import org.iloni.fetch.core.engine.PageTranslation
import org.iloni.fetch.core.engine.PageTranslation.Stage
import org.iloni.fetch.core.engine.PageTranslator
import org.iloni.fetch.core.engine.TranslationException
import org.iloni.fetch.core.engine.TranslationLanguages
import org.iloni.fetch.core.engine.TranslationProblem
import org.iloni.fetch.core.engine.languageName
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryHeader
import org.iloni.fetch.ui.library.LibraryIconButton
import org.iloni.fetch.ui.library.LibrarySheetSurface
import org.iloni.fetch.ui.library.LibraryTitle
import org.iloni.fetch.ui.rememberBackPreview
import org.iloni.fetch.ui.settings.SettingsChoiceRow
import org.iloni.fetch.ui.updates.UpdateButton
import org.iloni.fetch.ui.updates.UpdateButtonStyle
import java.text.Collator
import java.util.Locale

/** The page the active tab shows, for its translation. */
class TranslatablePage(
    val session: EngineSession,
    val translator: PageTranslator,
    /** A choice of languages is for the page at this address. */
    val url: String,
    /** The user took an offer of it: on the device it starts by itself, unless there is something to download, which has to be said first. */
    val isTakenUp: Boolean = false,
    /** The user would rather have the page as it was. */
    val onOriginal: () -> Unit = {},
    /** What the user has chosen in Settings to translate pages. */
    val service: TranslationService = TranslationService.Device,
    /** Sends the page's address to Google, for its copy in this language. */
    val onGoogle: (language: String) -> Unit = {},
    /** Back from Google's copy to the page. */
    val onGoogleOriginal: () -> Unit = {},
)

/** What there is to choose from: null of both while it is being asked for. */
private data class Languages(
    val known: TranslationLanguages? = null,
    val problem: TranslationProblem? = null,
)

private enum class Picking { From, To }

/**
 * Translates [page] with what the user has chosen for that, unless it is translated already: then this has the way back from
 * whatever did it. [onDone], [takesBack]: see [DeviceTranslateSheet].
 */
@Composable
internal fun TranslateSheet(
    page: TranslatablePage,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    takesBack: Boolean = true,
) {
    // For this page only, where the user would rather not send it to Google.
    var onDevice by rememberSaveable(page.url) { mutableStateOf(false) }
    val isTranslatedHere = rememberIsTranslated(page.session)
    val asksGoogle = page.service == TranslationService.Google && !onDevice && !isTranslatedHere
    if (asksGoogle || GoogleTranslate.originalOf(page.url) != null) {
        GoogleTranslateSheet(page, onDone, onUseDevice = { onDevice = true }, modifier, takesBack)
    } else {
        DeviceTranslateSheet(page, onDone, modifier, takesBack)
    }
}

/**
 * Translates [page] in place, or shows how that is going, with the way back to the original. It starts out from the
 * page's language to the user's, both to be changed, and says what has to be downloaded before anything is. Once the page
 * is translated it is out of the way ([onDone]). In a list of languages it takes Back while [takesBack].
 */
@Composable
private fun DeviceTranslateSheet(
    page: TranslatablePage,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    takesBack: Boolean = true,
) {
    val session = page.session
    val translation by session.translation.collectAsStateWithLifecycle()
    var tries by remember { mutableIntStateOf(0) }
    var languages by remember { mutableStateOf(Languages()) }
    LaunchedEffect(page.translator, tries) {
        languages = Languages()
        languages =
            try {
                Languages(known = page.translator.languages())
            } catch (error: TranslationException) {
                Languages(problem = error.problem)
            }
    }
    var pickedFrom by rememberSaveable(page.url) { mutableStateOf<String?>(null) }
    var pickedTo by rememberSaveable(page.url) { mutableStateOf<String?>(null) }
    var picking by rememberSaveable(page.url) { mutableStateOf<Picking?>(null) }

    val known = languages.known
    val from = pickedFrom ?: translation.pair?.from ?: known?.sourceFor(translation.pageLanguage)
    val to = pickedTo ?: translation.pair?.to ?: known?.targetFor(from ?: translation.pageLanguage)
    val pair = if (from != null && to != null && from != to) LanguagePair(from, to) else null
    val size = rememberDownloadSize(page.translator, pair.takeIf { known != null }, translation)

    var startsItself by rememberSaveable(page.url, page.isTakenUp) { mutableStateOf(page.isTakenUp) }
    LaunchedEffect(startsItself, pair, size, translation.isOn) {
        if (!startsItself || pair == null || size.isAsking) return@LaunchedEffect
        startsItself = false
        if (size.bytes == 0L && !translation.isOn) session.translate(pair)
    }

    val haptics = FetchTheme.haptics
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(session) {
        var worked = false
        session.translation.collect {
            if (worked && it.stage == Stage.Translated) {
                haptics.confirm()
                done()
            }
            worked = it.isWorking
        }
    }

    val preview = rememberBackPreview()
    BackStepHandler(BackStep(preview) { picking = null }.takeIf { takesBack && picking != null })

    LibrarySheetSurface(modifier) {
        val side = picking
        if (side != null && known != null) {
            LanguageList(
                title =
                    stringResource(
                        if (side ==
                            Picking.From
                        ) {
                            R.string.translate_from_title
                        } else {
                            R.string.translate_to_title
                        },
                    ),
                languages = if (side == Picking.From) known.from else known.to,
                selected = if (side == Picking.From) from else to,
                onBack = { picking = null },
                onSelect = {
                    if (side == Picking.From) pickedFrom = it else pickedTo = it
                    picking = null
                },
            )
        } else {
            LibraryHeader(title = stringResource(R.string.translate_page)) {}
            TranslateContent(
                translation = translation,
                languages = languages,
                from = from,
                to = to,
                pair = pair,
                size = size,
                onPick = {
                    startsItself = false
                    picking = it
                },
                onRetry = { tries++ },
                onTranslate = session::translate,
                onOriginal = {
                    page.onOriginal()
                    session.showOriginal()
                    if (translation.stage == Stage.Translated) onDone()
                },
            )
        }
    }
}

@Composable
private fun TranslateContent(
    translation: PageTranslation,
    languages: Languages,
    from: String?,
    to: String?,
    pair: LanguagePair?,
    size: DownloadSize,
    onPick: (Picking) -> Unit,
    onRetry: () -> Unit,
    onTranslate: (LanguagePair) -> Unit,
    onOriginal: () -> Unit,
) {
    val spacing = FetchTheme.spacing
    val problem = languages.problem
    val text = Modifier.padding(horizontal = spacing.gutter)
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = spacing.lg),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Note(stringResource(R.string.translate_on_device), text)
        if (problem != null) {
            Problem(problem, text)
            if (problem != TranslationProblem.Unsupported) {
                UpdateButton(
                    text = stringResource(R.string.translate_retry),
                    onClick = onRetry,
                    modifier = text.testTag(TRANSLATE_RETRY_TAG),
                )
            }
        } else {
            val connection = rememberConnection()
            val canPick = languages.known != null && !translation.isWorking
            Column {
                LanguageRow(
                    title = R.string.translate_from,
                    language = from,
                    enabled = canPick,
                    onClick = { onPick(Picking.From) },
                    modifier = Modifier.testTag(TRANSLATE_FROM_TAG),
                )
                LanguageRow(
                    title = R.string.translate_to,
                    language = to,
                    enabled = canPick,
                    onClick = { onPick(Picking.To) },
                    modifier = Modifier.testTag(TRANSLATE_TO_TAG),
                )
            }
            Column(text, verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                when {
                    languages.known == null && !translation.isOn -> {
                        Note(stringResource(R.string.translate_loading))
                    }

                    translation.isWorking -> {
                        Working(translation.stage, size, connection, onCancel = onOriginal)
                    }

                    else -> {
                        val pageLanguage = translation.pageLanguage
                        if (from == null && pageLanguage != null) {
                            Note(stringResource(R.string.translate_unknown_language, languageLabel(pageLanguage)))
                        }
                        translation.problem?.let { Problem(it) }
                        Choices(translation, pair, size, connection, onTranslate, onOriginal)
                    }
                }
            }
        }
    }
}

/** What there is to do with the page as it is. */
@Composable
private fun ColumnScope.Choices(
    translation: PageTranslation,
    pair: LanguagePair?,
    size: DownloadSize,
    connection: Connection,
    onTranslate: (LanguagePair) -> Unit,
    onOriginal: () -> Unit,
) {
    val isTranslated = translation.stage == Stage.Translated
    // A translated page is loaded again for either, and without a connection it would be lost.
    val canLoad = !isTranslated || connection != Connection.None
    if (isTranslated && pair == translation.pair) {
        Note(stringResource(R.string.translate_done))
    } else {
        val bytes = size.bytes ?: 0
        when {
            pair != null && size.isAsking -> {
                Note(stringResource(R.string.translate_checking))
            }

            bytes > 0 -> {
                Note(
                    stringResource(
                        if (connection ==
                            Connection.Metered
                        ) {
                            R.string.translate_download_metered
                        } else {
                            R.string.translate_download
                        },
                        sizeLabel(bytes),
                    ),
                    Modifier.testTag(TRANSLATE_SIZE_TAG),
                )
            }
        }
        UpdateButton(
            text = stringResource(if (bytes > 0) R.string.translate_download_start else R.string.translate_start),
            onClick = { pair?.let(onTranslate) },
            // Never without having said what it downloads.
            enabled = pair != null && !size.isAsking && canLoad,
            modifier = Modifier.testTag(TRANSLATE_START_TAG),
        )
    }
    if (isTranslated) {
        UpdateButton(
            text = stringResource(R.string.translate_original),
            onClick = onOriginal,
            enabled = canLoad,
            style = if (pair == translation.pair) UpdateButtonStyle.Primary else UpdateButtonStyle.Secondary,
            modifier = Modifier.testTag(TRANSLATE_ORIGINAL_TAG),
        )
        Note(
            stringResource(
                if (canLoad) R.string.translate_original_note else R.string.translate_original_offline,
            ),
        )
    }
}

@Composable
private fun ColumnScope.Working(
    stage: Stage,
    size: DownloadSize,
    connection: Connection,
    onCancel: () -> Unit,
) {
    val bytes = size.bytes ?: 0
    Note(
        when {
            stage == Stage.Translating -> stringResource(R.string.translate_working)
            bytes > 0 -> stringResource(R.string.translate_downloading, sizeLabel(bytes))
            else -> stringResource(R.string.translate_preparing)
        },
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    LinearProgressIndicator(
        modifier = Modifier.fillMaxWidth().testTag(TRANSLATE_PROGRESS_TAG),
        color = FetchTheme.colors.accent,
        trackColor = FetchTheme.colors.secondary,
    )
    UpdateButton(
        text = stringResource(R.string.prompt_cancel),
        onClick = onCancel,
        // It loads the page again too.
        enabled = connection != Connection.None,
        style = UpdateButtonStyle.Secondary,
        modifier = Modifier.testTag(TRANSLATE_CANCEL_TAG),
    )
}

@Composable
internal fun LanguageRow(
    @StringRes title: Int,
    language: String?,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = ROW_MIN_HEIGHT)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = spacing.gutter, vertical = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
            Note(stringResource(title))
            Text(
                text = language?.let { languageLabel(it) } ?: stringResource(R.string.translate_choose),
                style = FetchTheme.typography.body,
                color = if (enabled) FetchTheme.colors.content else FetchTheme.colors.contentMuted,
            )
        }
        if (enabled) {
            Icon(
                imageVector = FetchIcons.ChevronDown,
                contentDescription = null,
                tint = FetchTheme.colors.contentMuted,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** Every language by name, open at the [selected] one. */
@Composable
internal fun ColumnScope.LanguageList(
    title: String,
    languages: List<String>,
    selected: String?,
    onBack: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val named = remember(languages, locale) { languages.byName(locale) }
    val state = rememberLazyListState((named.indexOfFirst { it.first == selected } - 1).coerceAtLeast(0))
    Row(verticalAlignment = Alignment.CenterVertically) {
        LibraryIconButton(
            icon = FetchIcons.ArrowBack,
            contentDescription = stringResource(R.string.translate_back),
            onClick = onBack,
            points = true,
        )
        LibraryTitle(title)
    }
    LazyColumn(Modifier.fillMaxWidth().selectableGroup().testTag(TRANSLATE_LIST_TAG), state) {
        items(named, key = { it.first }) { (language, name) ->
            SettingsChoiceRow(
                title = name,
                selected = language == selected,
                onSelect = { onSelect(language) },
                modifier = Modifier.testTag(translateLanguageTag(language)),
            )
        }
    }
}

@Composable
internal fun Note(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = FetchTheme.colors.contentMuted,
) {
    Text(text = text, style = FetchTheme.typography.bodySmall, color = color, modifier = modifier)
}

@Composable
private fun Problem(
    problem: TranslationProblem,
    modifier: Modifier = Modifier,
) = Note(
    stringResource(problem.message),
    modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(TRANSLATE_PROBLEM_TAG),
    FetchTheme.colors.destructive,
)

/** Says that the translation of the page of [session] failed, where its sheet was closed meanwhile. */
@Composable
internal fun TranslationFailureNotice(
    session: EngineSession?,
    sheetOpen: Boolean,
) {
    val context = LocalContext.current
    val isOpen by rememberUpdatedState(sheetOpen)
    LaunchedEffect(session) {
        // The first is not news: it is as it was when the tab was last shown.
        session?.translation?.map { it.problem }?.distinctUntilChanged()?.drop(1)?.filterNotNull()?.collect {
            if (!isOpen) Toast.makeText(context, it.message, Toast.LENGTH_LONG).show()
        }
    }
}

/** Whether the page of [session] is translated, or being so. */
@Composable
internal fun rememberIsTranslated(session: EngineSession?): Boolean {
    if (session == null) return false
    val translation by session.translation.collectAsStateWithLifecycle()
    return translation.isOn
}

/** How much a pair has yet to download; null where that could not be told. */
private data class DownloadSize(
    val pair: LanguagePair? = null,
    val bytes: Long? = null,
    val isAsking: Boolean = false,
)

@Composable
private fun rememberDownloadSize(
    translator: PageTranslator,
    pair: LanguagePair?,
    translation: PageTranslation,
): DownloadSize {
    var size by remember { mutableStateOf(DownloadSize()) }
    val isWorking = translation.isWorking
    // Asked again after a translation, which has downloaded it, or part of it if it failed or was called off.
    LaunchedEffect(translator, pair, translation.problem, isWorking) {
        // Meanwhile it is what there was to download.
        if (isWorking && size.pair == pair) return@LaunchedEffect
        size =
            DownloadSize(
                pair,
                try {
                    pair?.let { translator.downloadSize(it) }
                } catch (_: TranslationException) {
                    null
                },
            )
    }
    // Until this pair's own is there, never the last one's.
    return size.takeIf { it.pair == pair } ?: DownloadSize(pair, isAsking = true)
}

@get:StringRes
internal val TranslationProblem.message: Int
    get() =
        when (this) {
            TranslationProblem.Unsupported -> R.string.translate_problem_unsupported
            TranslationProblem.NoLanguages -> R.string.translate_problem_languages
            TranslationProblem.Download -> R.string.translate_problem_download
            TranslationProblem.Page -> R.string.translate_problem_page
            TranslationProblem.Failed -> R.string.translate_problem_failed
        }

@Composable
internal fun languageLabel(language: String): String = languageName(language, LocalConfiguration.current.locales[0])

@Composable
internal fun sizeLabel(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

/** Each with its name, in the order of a dictionary of [locale]. */
internal fun List<String>.byName(locale: Locale): List<Pair<String, String>> {
    val collator = Collator.getInstance(locale)
    return map { it to languageName(it, locale) }.sortedWith {
        one,
        other,
        ->
        collator.compare(one.second, other.second)
    }
}

private val ROW_MIN_HEIGHT = 56.dp

internal const val TRANSLATE_FROM_TAG = "translate_from"
internal const val TRANSLATE_TO_TAG = "translate_to"
internal const val TRANSLATE_START_TAG = "translate_start"
internal const val TRANSLATE_CANCEL_TAG = "translate_cancel"
internal const val TRANSLATE_ORIGINAL_TAG = "translate_original"
internal const val TRANSLATE_RETRY_TAG = "translate_retry"
internal const val TRANSLATE_PROBLEM_TAG = "translate_problem"
internal const val TRANSLATE_PROGRESS_TAG = "translate_progress"
internal const val TRANSLATE_SIZE_TAG = "translate_size"
internal const val TRANSLATE_LIST_TAG = "translate_list"

internal fun translateLanguageTag(language: String): String = "translate_language_$language"
