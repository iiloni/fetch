package org.iloni.fetch.ui.translate

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import org.iloni.fetch.R
import org.iloni.fetch.browser.GoogleTranslate
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.TranslationException
import org.iloni.fetch.core.engine.TranslationLanguages
import org.iloni.fetch.core.engine.languageName
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.library.LibraryHeader
import org.iloni.fetch.ui.library.LibrarySheetSurface
import org.iloni.fetch.ui.rememberBackPreview
import org.iloni.fetch.ui.updates.UpdateButton
import org.iloni.fetch.ui.updates.UpdateButtonStyle
import java.util.Locale

/**
 * Has Google translate [page], or has the way back from its copy. It says what Google learns before anything is sent, and
 * where that is more than the user may expect it offers their own device first ([onUseDevice]). Google makes out the
 * page's language by itself.
 */
@Composable
internal fun GoogleTranslateSheet(
    page: TranslatablePage,
    onDone: () -> Unit,
    onUseDevice: () -> Unit,
    modifier: Modifier = Modifier,
    takesBack: Boolean = true,
) {
    val locale = LocalConfiguration.current.locales[0]
    val translation by page.session.translation.collectAsStateWithLifecycle()
    var preferred by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(page.translator) {
        preferred =
            try {
                page.translator.preferredTargets()
            } catch (_: TranslationException) {
                emptyList()
            }
    }
    var picked by rememberSaveable(page.url) { mutableStateOf<String?>(null) }
    var picking by rememberSaveable(page.url) { mutableStateOf(false) }

    val shown = remember(page.url) { GoogleTranslate.languageOf(page.url) }
    val to =
        picked ?: shown ?: preferred?.let {
            TranslationLanguages(emptyList(), GoogleTranslate.languages, it + locale.toLanguageTag())
                .targetFor(translation.pageLanguage)
        }

    val preview = rememberBackPreview()
    BackStepHandler(BackStep(preview) { picking = false }.takeIf { takesBack && picking })

    LibrarySheetSurface(modifier) {
        if (picking) {
            LanguageList(
                title = stringResource(R.string.translate_to_title),
                languages = remember(locale) { GoogleTranslate.languages.filter { it.hasName(locale) } },
                selected = to,
                onBack = { picking = false },
                onSelect = {
                    picked = it
                    picking = false
                },
            )
        } else {
            LibraryHeader(title = stringResource(R.string.translate_page)) {}
            val spacing = FetchTheme.spacing
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = spacing.lg),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                Note(
                    stringResource(R.string.translate_google_note),
                    Modifier.padding(horizontal = spacing.gutter).testTag(TRANSLATE_GOOGLE_TAG),
                )
                LanguageRow(
                    title = R.string.translate_to,
                    language = to,
                    enabled = true,
                    onClick = { picking = true },
                    modifier = Modifier.testTag(TRANSLATE_TO_TAG),
                )
                Column(
                    Modifier.padding(horizontal = spacing.gutter),
                    verticalArrangement = Arrangement.spacedBy(spacing.md),
                ) {
                    val translate = {
                        if (to != null) {
                            page.onGoogle(to)
                            onDone()
                        }
                    }
                    if (GoogleTranslate.originalOf(page.url) != null) {
                        CopyChoices(
                            isTranslated = !GoogleTranslate.isRequest(page.url),
                            canTranslate = to != null && to != shown,
                            onTranslate = translate,
                            onOriginal = {
                                page.onGoogleOriginal()
                                onDone()
                            },
                        )
                    } else {
                        PageChoices(
                            cautions = GoogleTranslate.cautions(page.url, page.session.isPrivate),
                            canTranslate = to != null,
                            onTranslate = translate,
                            onUseDevice = onUseDevice,
                        )
                    }
                }
            }
        }
    }
}

/** For a page that Google has not been told of. */
@Composable
private fun ColumnScope.PageChoices(
    cautions: Set<GoogleTranslate.Caution>,
    canTranslate: Boolean,
    onTranslate: () -> Unit,
    onUseDevice: () -> Unit,
) {
    val isOnline = rememberConnection() != Connection.None
    cautions.forEach { Note(stringResource(it.message), Modifier.testTag(it.tag), FetchTheme.colors.content) }
    if (cautions.isNotEmpty()) {
        UpdateButton(
            text = stringResource(R.string.translate_google_device),
            onClick = onUseDevice,
            modifier = Modifier.testTag(TRANSLATE_DEVICE_TAG),
        )
    }
    UpdateButton(
        text =
            stringResource(
                if (cautions.isEmpty()) R.string.translate_google_start else R.string.translate_google_anyway,
            ),
        onClick = onTranslate,
        enabled = canTranslate && isOnline,
        style = if (cautions.isEmpty()) UpdateButtonStyle.Primary else UpdateButtonStyle.Secondary,
        modifier = Modifier.testTag(TRANSLATE_START_TAG),
    )
    if (!isOnline) Note(stringResource(R.string.translate_google_offline))
}

/** For Google's copy of a page. */
@Composable
private fun ColumnScope.CopyChoices(
    isTranslated: Boolean,
    canTranslate: Boolean,
    onTranslate: () -> Unit,
    onOriginal: () -> Unit,
) {
    val isOnline = rememberConnection() != Connection.None
    if (canTranslate) {
        UpdateButton(
            text = stringResource(R.string.translate_google_start),
            onClick = onTranslate,
            enabled = isOnline,
            modifier = Modifier.testTag(TRANSLATE_START_TAG),
        )
    } else {
        Note(
            stringResource(if (isTranslated) R.string.translate_google_done else R.string.translate_google_failed),
            Modifier.testTag(TRANSLATE_COPY_TAG),
        )
    }
    UpdateButton(
        text = stringResource(R.string.translate_original),
        onClick = onOriginal,
        enabled = isOnline,
        style = if (canTranslate) UpdateButtonStyle.Secondary else UpdateButtonStyle.Primary,
        modifier = Modifier.testTag(TRANSLATE_ORIGINAL_TAG),
    )
    if (!isOnline) Note(stringResource(R.string.translate_original_offline))
}

/** Says that Google could not be reached. The page is back by then, or on its way. */
@Composable
internal fun GoogleFailureNotice(failures: Flow<Unit>) {
    val context = LocalContext.current
    LaunchedEffect(failures) {
        failures.collect { Toast.makeText(context, R.string.translate_google_unreachable, Toast.LENGTH_LONG).show() }
    }
}

/** Whether Android knows what the language is called: a few of Google's it only has the code of. */
private fun String.hasName(locale: Locale): Boolean = !languageName(this, locale).equals(this, ignoreCase = true)

@get:StringRes
private val GoogleTranslate.Caution.message: Int
    get() =
        when (this) {
            GoogleTranslate.Caution.PrivateTab -> R.string.translate_google_private
            GoogleTranslate.Caution.LocalAddress -> R.string.translate_google_local
        }

private val GoogleTranslate.Caution.tag: String get() = translateCautionTag(this)

internal const val TRANSLATE_GOOGLE_TAG = "translate_google"
internal const val TRANSLATE_COPY_TAG = "translate_copy"
internal const val TRANSLATE_DEVICE_TAG = "translate_device"

internal fun translateCautionTag(caution: GoogleTranslate.Caution): String = "translate_caution_${caution.name}"
