package org.iloni.fetch.ui.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineHistoryPage
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.HistoryDirection
import org.iloni.fetch.ui.bar.SiteIcon
import org.iloni.fetch.ui.bar.rememberLast
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.displayUrl
import org.iloni.fetch.ui.library.dissolvingEdges
import org.iloni.fetch.ui.peek.LastPlace
import org.iloni.fetch.ui.peek.PeekMenuFrame

/** The button that leads this way. */
internal val HistoryDirection.button: BarAction
    get() =
        when (this) {
            HistoryDirection.Back -> BarAction.Back
            HistoryDirection.Forward -> BarAction.Forward
        }

/** Which of the tab's pages [HistoryMenu] has, once the engine has told of them. */
@Stable
internal class HistoryMenuState(
    private val scope: CoroutineScope,
) {
    class Shown(
        val direction: HistoryDirection,
        val session: EngineSession,
        /** The page it was opened on, from which its pages are so many steps away. */
        val url: String,
        val pages: List<EngineHistoryPage>,
        /** Where Back leads from the first of them, which is not in the tab's own history. */
        val pageBefore: TabModel?,
        /** Whether that is another tab's, for which this one closes. */
        val closesTab: Boolean,
    )

    var shown: Shown? by mutableStateOf(null)
        private set

    private var opening: Job? = null

    fun open(
        session: EngineSession,
        direction: HistoryDirection,
        pageBefore: TabModel?,
        closesTab: Boolean,
    ) {
        opening?.cancel()
        opening =
            scope.launch {
                val url = session.state.value.url
                val pages = session.historyPages(direction)
                if (pages.isEmpty() && pageBefore == null) return@launch
                shown = Shown(direction, session, url, pages, pageBefore, closesTab)
            }
    }

    fun close() {
        opening?.cancel()
        shown = null
    }

    /** Closes it unless it is about the page at [url] in [session], the one on screen: its pages are others then. */
    fun keepFor(
        session: EngineSession?,
        url: String,
    ) {
        if (shown?.let { it.session !== session || it.url != url } == true) shown = null
    }
}

@Composable
internal fun rememberHistoryMenuState(): HistoryMenuState {
    val scope = rememberCoroutineScope()
    return remember { HistoryMenuState(scope) }
}

/**
 * What holding Back or Forward opens, over that button: the tab's pages in that direction, the nearest first, and last
 * the page it was opened from. [anchor] is where a button is, in the pixels of what holds this.
 */
@Composable
internal fun HistoryMenu(
    state: HistoryMenuState,
    isPrivate: Boolean,
    anchor: (BarAction) -> Rect,
    onPage: (EngineHistoryPage) -> Unit,
    onPageBefore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val open = state.shown != null
    // What it had, and where, for its way out.
    val shown = rememberLast(state.shown) ?: return
    val place = remember { LastPlace() }
    PeekMenuFrame(
        open = open,
        anchor = { place.of(anchor(shown.direction.button)) },
        onDismiss = state::close,
        title =
            stringResource(
                when (shown.direction) {
                    HistoryDirection.Back -> R.string.tab_history_back
                    HistoryDirection.Forward -> R.string.tab_history_forward
                },
            ),
        isOverPage = true,
        modifier = modifier,
    ) {
        val scroll = rememberScrollState()
        Column(
            Modifier
                .heightIn(max = MAX_HEIGHT)
                .dissolvingEdges(scroll)
                .verticalScroll(scroll)
                .padding(vertical = FetchTheme.spacing.xs),
        ) {
            for (page in shown.pages) {
                HistoryMenuRow(page.url, page.title, isPrivate, live = open, onClick = {
                    state.close()
                    onPage(page)
                })
            }
            shown.pageBefore?.let { before ->
                HistoryMenuRow(
                    before.url,
                    before.title,
                    isPrivate,
                    live = open,
                    detail = stringResource(R.string.tab_history_closes_tab).takeIf { shown.closesTab },
                    onClick = {
                        state.close()
                        onPageBefore()
                    },
                )
            }
        }
    }
}

@Composable
private fun HistoryMenuRow(
    url: String,
    title: String,
    isPrivate: Boolean,
    live: Boolean,
    onClick: () -> Unit,
    detail: String? = null,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val isBlank = url.isEmpty() || url == EngineSessionState.ABOUT_BLANK
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = spacing.touchTarget)
                .clip(FetchTheme.shapes.control)
                .clickable(enabled = live, role = Role.Button, onClick = onClick)
                .padding(horizontal = spacing.lg, vertical = spacing.xs)
                .testTag(HISTORY_MENU_ROW_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        if (isBlank) {
            Box(Modifier.size(ICON_SIZE), contentAlignment = Alignment.Center) {
                Icon(FetchIcons.Plus, contentDescription = null, tint = colors.content, modifier = Modifier.size(20.dp))
            }
        } else {
            SiteIcon(url, displayUrl(url), isPrivate, size = ICON_SIZE)
        }
        Column(Modifier.weight(1f)) {
            Text(
                text =
                    when {
                        isBlank -> stringResource(R.string.menu_new_tab)
                        else -> title.ifBlank { displayUrl(url) }
                    },
                style = FetchTheme.typography.label,
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) {
                Text(detail, style = FetchTheme.typography.caption, color = colors.contentMuted, maxLines = 1)
            }
        }
    }
}

private val ICON_SIZE = 24.dp

/** Six rows and a half, which shows that there are more. */
private val MAX_HEIGHT = 316.dp

const val HISTORY_MENU_ROW_TAG = "history_menu_row"
