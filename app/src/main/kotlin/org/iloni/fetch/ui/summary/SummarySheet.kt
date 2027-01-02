package org.iloni.fetch.ui.summary

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.iloni.fetch.R
import org.iloni.fetch.ai.isPlainAddress
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.summary.PageSummaries
import org.iloni.fetch.summary.SummaryCard
import org.iloni.fetch.summary.SummaryState
import org.iloni.fetch.ui.ai.isAboutSetup
import org.iloni.fetch.ui.ai.problemText
import org.iloni.fetch.ui.ai.recipient
import org.iloni.fetch.ui.copyText
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryHeader
import org.iloni.fetch.ui.library.LibrarySheetSurface
import org.iloni.fetch.ui.translate.Note
import org.iloni.fetch.ui.updates.UpdateButton
import org.iloni.fetch.ui.updates.UpdateButtonStyle

/**
 * The card of [summaries]: a page's summary, or the way to it. It always names who makes it. What the model wrote is plain text
 * here, as untrusted as the page it read: no links, no markup, and nothing to do with it but copy it.
 */
@Composable
internal fun SummarySheet(
    summaries: PageSummaries,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val open by summaries.card.collectAsStateWithLifecycle()
    // It keeps what it shows while it leaves.
    var last by remember { mutableStateOf(open) }
    if (open != null && open != last) last = open
    LibrarySheetSurface(modifier) {
        LibraryHeader(title = stringResource(R.string.summary_title)) {}
        val card = last ?: return@LibrarySheetSurface
        val spacing = FetchTheme.spacing
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.gutter)
                .padding(bottom = spacing.lg),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            Note(
                stringResource(R.string.summary_by, card.connection.recipient(), card.connection.model),
                Modifier.testTag(SUMMARY_BY_TAG),
            )
            Content(card, summaries, onOpenSettings)
        }
    }
}

@Composable
private fun ColumnScope.Content(
    card: SummaryCard,
    summaries: PageSummaries,
    onOpenSettings: () -> Unit,
) {
    when (val state = card.state) {
        SummaryState.Notice -> {
            Status(stringResource(R.string.summary_notice, card.connection.recipient()))
            if (isPlainAddress(card.connection.address)) {
                Note(stringResource(R.string.ai_plain_warning), color = FetchTheme.colors.destructive)
            }
            UpdateButton(
                text = stringResource(R.string.summary_continue),
                onClick = summaries::acceptNotice,
                modifier = Modifier.testTag(SUMMARY_CONTINUE_TAG),
            )
        }

        SummaryState.Preparing -> {
            Status(stringResource(R.string.summary_preparing))
            Progress()
        }

        is SummaryState.Writing -> {
            Lines(state.lines)
            Progress()
        }

        is SummaryState.Done -> {
            Lines(state.lines, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            Remarks(state)
            val context = LocalContext.current
            UpdateButton(
                text = stringResource(R.string.summary_copy),
                onClick = {
                    copyText(
                        context,
                        state.lines.joinToString("\n") { "$BULLET $it" },
                        label = R.string.summary_title,
                        done = R.string.summary_copied,
                        isPrivate = false,
                    )
                },
                modifier = Modifier.testTag(SUMMARY_COPY_TAG),
                style = UpdateButtonStyle.Secondary,
                icon = FetchIcons.Copy,
            )
        }

        is SummaryState.NotThisPage -> {
            Status(stringResource(if (state.isTooShort) R.string.summary_too_short else R.string.summary_no_text))
        }

        is SummaryState.Failed -> {
            Status(problemText(state.problem, card.connection))
            if (state.problem.isAboutSetup) {
                UpdateButton(
                    text = stringResource(R.string.summary_settings),
                    onClick = onOpenSettings,
                    modifier = Modifier.testTag(SUMMARY_SETTINGS_TAG),
                )
            }
            UpdateButton(
                text = stringResource(R.string.summary_retry),
                onClick = summaries::retry,
                modifier = Modifier.testTag(SUMMARY_RETRY_TAG),
                style = UpdateButtonStyle.Secondary,
            )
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
private fun Progress() = LinearProgressIndicator(Modifier.fillMaxWidth(), color = FetchTheme.colors.accent)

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
                    text = BULLET,
                    style = FetchTheme.typography.body,
                    color = FetchTheme.colors.accent,
                    modifier = Modifier.clearAndSetSemantics {},
                )
                Text(text = line, style = FetchTheme.typography.body, color = FetchTheme.colors.content)
            }
        }
    }
}

/** What to know about the summary. */
@Composable
private fun Remarks(summary: SummaryState.Done) {
    Column(verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xs)) {
        if (summary.isPageCut) Note(stringResource(R.string.summary_cut), Modifier.testTag(SUMMARY_CUT_TAG))
        if (summary.isAnswerCut) Note(stringResource(R.string.summary_answer_cut))
        if (!summary.isArticle) Note(stringResource(R.string.summary_not_article))
        Note(stringResource(R.string.summary_caution))
    }
}

private const val BULLET = "\u2022"

const val SUMMARY_SHEET_TAG = "summary_sheet"
internal const val SUMMARY_BY_TAG = "summary_by"
internal const val SUMMARY_CONTINUE_TAG = "summary_continue"
internal const val SUMMARY_STATUS_TAG = "summary_status"
internal const val SUMMARY_TEXT_TAG = "summary_text"
internal const val SUMMARY_CUT_TAG = "summary_cut"
internal const val SUMMARY_COPY_TAG = "summary_copy"
internal const val SUMMARY_SETTINGS_TAG = "summary_settings"
internal const val SUMMARY_RETRY_TAG = "summary_retry"
