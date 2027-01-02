package org.iloni.fetch.ui.summary

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.iloni.fetch.R
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.summary.PageSummaries
import org.iloni.fetch.summary.canBeSummarized
import org.iloni.fetch.ui.browser.MenuClosing
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.icons.FetchIcons

/**
 * Summarizes the page of the tab on screen, [session], and shows that with [onOpenSheet]. There is none until the
 * user has set up a provider, nor in private browsing ([isPrivate]), where a new tab has no session yet to tell.
 */
@Composable
internal fun summaryMenuItem(
    summaries: PageSummaries,
    session: EngineSession?,
    page: EngineSessionState,
    isPrivate: Boolean,
    menu: MenuClosing,
    onOpenSheet: () -> Unit,
): MenuItem? {
    val connection by summaries.connection.collectAsStateWithLifecycle()
    if (connection == null || isPrivate || page.isPrivate || session?.isPrivate == true) return null
    return MenuItem(
        label = stringResource(R.string.summary_page),
        shortLabel = stringResource(R.string.summary_short),
        icon = FetchIcons.Summary,
        onClick =
            menu.closing {
                session?.let(summaries::open)
                if (summaries.card.value != null) onOpenSheet()
            },
        enabled = session != null && page.canBeSummarized(session.isPrivate),
        tag = MENU_SUMMARIZE_TAG,
    )
}

const val MENU_SUMMARIZE_TAG = "menu_summarize"
