package org.iloni.fetch.ui.summary

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.text.format.DateFormat
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.summary.PageSummaries
import org.iloni.fetch.summary.SummaryCard
import org.iloni.fetch.summary.SummaryDetails
import org.iloni.fetch.summary.SummaryMethod
import org.iloni.fetch.summary.SummaryProblem
import org.iloni.fetch.summary.SummaryState
import org.iloni.fetch.ui.BackPreviewSurface
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.drawSheetBack
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryHeader
import org.iloni.fetch.ui.library.LibraryIconButton
import org.iloni.fetch.ui.library.LibrarySheetSurface
import org.iloni.fetch.ui.rememberBackPreview
import org.iloni.fetch.ui.updates.UpdateButton
import org.iloni.fetch.ui.updates.UpdateButtonStyle
import java.time.Duration
import java.time.Instant
import java.util.Date
import java.util.Locale

/**
 * The page's summary in a glass sheet over it (FET-98, a prototype). A tap outside, its button or Back
 * closes it, which stops a summary under way. Everything a page or the model wrote is plain text here:
 * no links, no markup and nothing to act on but copying it.
 */
@Composable
internal fun SummarySheet(
    summaries: PageSummaries,
    modifier: Modifier = Modifier,
    hidden: Boolean = false,
) {
    val open by summaries.card.collectAsStateWithLifecycle()
    val card = open.takeUnless { hidden }
    val motion = FetchTheme.motion
    val spacing = FetchTheme.spacing
    val haptics = FetchTheme.haptics
    // The card that was open, so it keeps its content while it leaves.
    var last by remember { mutableStateOf(card) }
    if (card != null && last != card) last = card
    LaunchedEffect(card != null) { if (card != null) haptics.sheetOpen() }
    val back = rememberBackPreview()
    BackStepHandler(BackStep(back, summaries::close).takeIf { card != null })
    Box(modifier.fillMaxSize()) {
        if (card != null) DismissScrim(summaries::close, Modifier.testTag(SUMMARY_SCRIM_TAG))
        AnimatedVisibility(
            visible = card != null,
            modifier = Modifier.fillMaxSize(),
            enter =
                fadeIn(motion.quick()) +
                    if (motion.reducedMotion) fadeIn() else slideInVertically(motion.sheet()) { it / 3 },
            exit =
                fadeOut(motion.quick()) +
                    if (motion.reducedMotion) fadeOut() else slideOutVertically(motion.sheet()) { it / 3 },
        ) {
            val shown = last ?: return@AnimatedVisibility
            BackPreviewSurface(back, open = card != null)
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { drawSheetBack(back, motion) }
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = spacing.sm, vertical = spacing.pillMargin),
                contentAlignment = Alignment.BottomCenter,
            ) {
                val title = stringResource(R.string.summary_title)
                SummaryContent(
                    card = shown,
                    methods = summaries.methods,
                    actions =
                        SummaryActions(
                            onClose = summaries::close,
                            onMethod = summaries::choose,
                            onAcceptNotice = summaries::acceptNotice,
                            onDownload = summaries::acceptDownload,
                            onRetry = summaries::retry,
                        ),
                    modifier =
                        Modifier
                            .widthIn(max = SHEET_MAX_WIDTH)
                            .fillMaxWidth()
                            .fillMaxHeight(SHEET_HEIGHT_FRACTION)
                            .wrapContentHeight(Alignment.Bottom)
                            .consumeTaps()
                            .testTag(SUMMARY_SHEET_TAG)
                            .then(
                                if (card != null) {
                                    Modifier.semantics { paneTitle = title }
                                } else {
                                    Modifier.clearAndSetSemantics {}
                                },
                            ),
                )
            }
        }
    }
}

internal class SummaryActions(
    val onClose: () -> Unit,
    val onMethod: (SummaryMethod) -> Unit,
    val onAcceptNotice: () -> Unit,
    val onDownload: () -> Unit,
    val onRetry: () -> Unit,
)

@Composable
internal fun SummaryContent(
    card: SummaryCard,
    methods: List<SummaryMethod>,
    actions: SummaryActions,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    val context = LocalContext.current
    LibrarySheetSurface(modifier) {
        LibraryHeader(title = stringResource(R.string.summary_title)) {
            LibraryIconButton(
                icon = FetchIcons.Close,
                contentDescription = stringResource(R.string.summary_close),
                onClick = actions.onClose,
                modifier = Modifier.testTag(SUMMARY_CLOSE_TAG),
            )
        }
        Column(
            Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.gutter)
                .padding(bottom = spacing.lg),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            if (methods.size > 1) MethodChoice(card.method, methods, actions.onMethod)
            when (val state = card.state) {
                SummaryState.Preparing -> {
                    Status(stringResource(R.string.summary_preparing))
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = FetchTheme.colors.accent)
                }

                SummaryState.Notice -> {
                    Status(stringResource(R.string.summary_notice))
                    UpdateButton(
                        text = stringResource(R.string.summary_continue),
                        onClick = actions.onAcceptNotice,
                        modifier = Modifier.testTag(SUMMARY_CONTINUE_TAG),
                    )
                }

                SummaryState.NeedsDownload -> {
                    Status(stringResource(R.string.summary_download))
                    UpdateButton(
                        text = stringResource(R.string.summary_download_start),
                        onClick = actions.onDownload,
                        modifier = Modifier.testTag(SUMMARY_DOWNLOAD_TAG),
                    )
                }

                is SummaryState.Downloading -> {
                    Downloading(state)
                    UpdateButton(
                        text = stringResource(R.string.summary_cancel),
                        onClick = actions.onClose,
                        style = UpdateButtonStyle.Secondary,
                    )
                }

                is SummaryState.Writing -> {
                    Lines(state.lines)
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = FetchTheme.colors.accent)
                }

                is SummaryState.Done -> {
                    Lines(state.lines, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    Remarks(state.details)
                    UpdateButton(
                        text = stringResource(R.string.summary_copy),
                        onClick = { copySummary(context, state.lines) },
                        modifier = Modifier.testTag(SUMMARY_COPY_TAG),
                        style = UpdateButtonStyle.Secondary,
                        icon = FetchIcons.Copy,
                    )
                }

                is SummaryState.Stopped -> {
                    Status(problemText(state))
                    if (state.detail != null && state.problem != SummaryProblem.Language) Caption(state.detail)
                    if (state.problem !in FINAL) {
                        UpdateButton(
                            text = stringResource(R.string.summary_retry),
                            onClick = actions.onRetry,
                            style = UpdateButtonStyle.Secondary,
                        )
                    }
                }
            }
        }
    }
}

/** Two ways to the same model, side by side while this is a prototype. */
@Composable
private fun MethodChoice(
    chosen: SummaryMethod,
    methods: List<SummaryMethod>,
    onChoose: (SummaryMethod) -> Unit,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
        for (method in methods) {
            Box(
                Modifier
                    .weight(1f)
                    .clip(FetchTheme.shapes.control)
                    .selectable(selected = method == chosen, role = Role.RadioButton) { onChoose(method) }
                    .padding(vertical = spacing.md)
                    .testTag("$SUMMARY_METHOD_TAG${method.name}"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(method.label),
                    style = FetchTheme.typography.label,
                    color = if (method == chosen) colors.accent else colors.contentMuted,
                )
            }
        }
    }
}

@Composable
private fun Status(text: String) {
    Text(
        text = text,
        style = FetchTheme.typography.body,
        color = FetchTheme.colors.content,
        modifier = Modifier.testTag(SUMMARY_STATUS_TAG).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun Caption(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = FetchTheme.typography.caption,
        color = FetchTheme.colors.contentMuted,
        modifier = modifier,
    )
}

@Composable
private fun Lines(
    lines: List<String>,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    Column(modifier.testTag(SUMMARY_TEXT_TAG), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        for (line in lines) {
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                Text(
                    text = "•",
                    style = FetchTheme.typography.body,
                    color = FetchTheme.colors.accent,
                    modifier = Modifier.clearAndSetSemantics {},
                )
                Text(text = line, style = FetchTheme.typography.body, color = FetchTheme.colors.content)
            }
        }
    }
}

@Composable
private fun Downloading(state: SummaryState.Downloading) {
    val context = LocalContext.current
    val progress = state.progress
    val total = progress?.totalBytes
    val text =
        when {
            progress == null -> {
                stringResource(R.string.summary_downloading)
            }

            total == null -> {
                stringResource(
                    R.string.summary_downloading_size,
                    Formatter.formatShortFileSize(context, progress.bytes),
                )
            }

            else -> {
                stringResource(
                    R.string.summary_downloading_of,
                    Formatter.formatShortFileSize(context, progress.bytes),
                    Formatter.formatShortFileSize(context, total),
                )
            }
        }
    Column(verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.md)) {
        // Not a live region: it changes many times a second.
        Text(
            text = text,
            style = FetchTheme.typography.body,
            color = FetchTheme.colors.content,
            modifier = Modifier.testTag(SUMMARY_STATUS_TAG),
        )
        if (progress == null || total == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = FetchTheme.colors.accent)
        } else {
            LinearProgressIndicator(
                progress = { (progress.bytes.toFloat() / total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = FetchTheme.colors.accent,
            )
        }
    }
}

/** What to know about the summary, then the prototype's figures. */
@Composable
private fun Remarks(details: SummaryDetails) {
    Column(verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xs)) {
        if (details.isCut) Caption(stringResource(R.string.summary_cut), Modifier.testTag(SUMMARY_CUT_TAG))
        if (!details.isArticle) Caption(stringResource(R.string.summary_not_article))
        Caption(stringResource(R.string.summary_caution))
        Caption(
            listOf(
                pluralStringResource(R.plurals.summary_words, details.wordsRead, details.wordsRead),
                stringResource(if (details.isCut) R.string.summary_part else R.string.summary_whole),
                stringResource(R.string.summary_first_text, details.firstText.inSeconds()),
                stringResource(R.string.summary_total, details.total.inSeconds()),
                details.model ?: stringResource(R.string.summary_model_unknown),
            ).joinToString(" · "),
            Modifier.testTag(SUMMARY_DETAILS_TAG),
        )
    }
}

@Composable
private fun problemText(state: SummaryState.Stopped): String {
    val context = LocalContext.current
    val time = state.retryAt?.let { retryTime(context, it) }
    return when (state.problem) {
        SummaryProblem.NoText -> {
            stringResource(R.string.summary_no_text)
        }

        SummaryProblem.TooShort -> {
            stringResource(R.string.summary_too_short)
        }

        SummaryProblem.Language -> {
            stringResource(R.string.summary_language, languageName(state.detail.orEmpty()))
        }

        SummaryProblem.Unavailable -> {
            stringResource(R.string.summary_unavailable)
        }

        SummaryProblem.Busy -> {
            if (time == null) {
                stringResource(R.string.summary_busy)
            } else {
                stringResource(R.string.summary_busy_until, time)
            }
        }

        SummaryProblem.LimitReached -> {
            if (time == null) {
                stringResource(R.string.summary_limit_unknown)
            } else {
                stringResource(R.string.summary_limit, time)
            }
        }

        SummaryProblem.TooLong -> {
            stringResource(R.string.summary_too_long)
        }

        SummaryProblem.InBackground -> {
            stringResource(R.string.summary_background)
        }

        SummaryProblem.NoSpace -> {
            stringResource(R.string.summary_no_space)
        }

        SummaryProblem.NeedsUpdate -> {
            stringResource(R.string.summary_needs_update)
        }

        SummaryProblem.Failed -> {
            stringResource(R.string.summary_failed)
        }
    }
}

/** The clock time, after the date when that is another day. */
private fun retryTime(
    context: Context,
    at: Instant,
): String {
    val date = Date.from(at)
    val time = DateFormat.getTimeFormat(context).format(date)
    if (Duration.between(Instant.now(), at) < Duration.ofHours(12)) return time
    return "${DateFormat.getMediumDateFormat(context).format(date)}, $time"
}

/** The page chose the tag, so one Android has no name for shows as nothing longer than a tag. */
private fun languageName(tag: String): String =
    Locale
        .forLanguageTag(tag)
        .displayLanguage
        .ifEmpty { tag }
        .take(MAX_LANGUAGE_NAME)

private fun Duration.inSeconds(): String = String.format(Locale.getDefault(), "%.1f", toMillis() / 1000.0)

private val SummaryMethod.label: Int
    get() =
        when (this) {
            SummaryMethod.Summarization -> R.string.summary_method_summarization
            SummaryMethod.Prompt -> R.string.summary_method_prompt
        }

private fun copySummary(
    context: Context,
    lines: List<String>,
) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    val text = lines.joinToString("\n") { "• $it" }
    clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.summary_clip_label), text))
    // From Android 13 on, the system says so itself.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.summary_copied, Toast.LENGTH_SHORT).show()
    }
}

/** Problems that asking again does nothing about. */
private val FINAL = setOf(SummaryProblem.TooShort, SummaryProblem.Language, SummaryProblem.TooLong)

private val SHEET_MAX_WIDTH = 640.dp
private const val SHEET_HEIGHT_FRACTION = 0.7f
private const val MAX_LANGUAGE_NAME = 40

internal const val SUMMARY_SHEET_TAG = "summary_sheet"
internal const val SUMMARY_SCRIM_TAG = "summary_scrim"
internal const val SUMMARY_CLOSE_TAG = "summary_close"
internal const val SUMMARY_CONTINUE_TAG = "summary_continue"
internal const val SUMMARY_DOWNLOAD_TAG = "summary_download"
internal const val SUMMARY_COPY_TAG = "summary_copy"
internal const val SUMMARY_STATUS_TAG = "summary_status"
internal const val SUMMARY_TEXT_TAG = "summary_text"
internal const val SUMMARY_CUT_TAG = "summary_cut"
internal const val SUMMARY_DETAILS_TAG = "summary_details"
internal const val SUMMARY_METHOD_TAG = "summary_method_"
