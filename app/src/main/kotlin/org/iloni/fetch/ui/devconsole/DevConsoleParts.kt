package org.iloni.fetch.ui.devconsole

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryIconButton
import org.iloni.fetch.ui.library.LibraryPlaces
import org.iloni.fetch.ui.library.SearchField
import org.iloni.fetch.ui.window.keepsSidewaysDrags

// What the console's tabs are made of, each of them a list with filters over it and a foot below.

/**
 * One of several places in the console, by its [key], and the way from one to the next, as the library has it ([LibraryPlaces]).
 * A place on its way out goes on showing what it had, so with the page the console looks at all of it goes at once: what was
 * one tab's is not to be seen over another.
 */
@Composable
internal fun <K : Any, T> DevConsolePlaces(
    state: DevConsoleState,
    key: K,
    value: T,
    modifier: Modifier = Modifier,
    depth: (K) -> Int? = { null },
    content: @Composable (key: K, value: T) -> Unit,
) = key(state.turns) {
    // It slides past its ends, where nothing else cuts it off.
    LibraryPlaces(key, value, modifier.fillMaxWidth().clipToBounds(), depth, content = content)
}

/** What a tab's list is searched for. */
@Stable
internal interface ListSearch {
    var query: String

    /** Whether the field for [query] is there. */
    val isSearching: Boolean

    fun startSearch()

    fun endSearch()
}

/** Where a tab's list is scrolled to, which it keeps while another tab or one of its rows has its place. */
@Stable
internal class ListPlace {
    val list = LazyListState()

    /** Whether it stays with the newest as they come. */
    var follows by mutableStateOf(true)
}

/** A row of [chips], one of which is selected, that a search for [hint] takes the place of. */
@Composable
internal fun DevConsoleFilterRow(
    search: ListSearch,
    @StringRes hint: Int,
    chips: @Composable RowScope.() -> Unit,
) {
    val spacing = FetchTheme.spacing
    // Not when it comes back into sight, where the keyboard would come up unasked.
    var isJustOpened by remember { mutableStateOf(false) }
    LibraryPlaces(search.isSearching, Unit, Modifier.fillMaxWidth()) { isSearching, _ ->
        Row(
            Modifier.fillMaxWidth().padding(start = spacing.sm, end = spacing.xs).keepsSidewaysDrags(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isSearching) {
                SearchField(
                    query = search.query,
                    onQueryChange = { search.query = it },
                    hint = stringResource(hint),
                    modifier = Modifier.weight(1f),
                    ready = isJustOpened,
                )
                // The field has a cross of its own while there is something in it.
                LibraryIconButton(
                    FetchIcons.ChevronUp,
                    stringResource(R.string.devconsole_search_close),
                    search::endSearch,
                )
            } else {
                DevConsoleChips(Modifier.weight(1f), chips)
                LibraryIconButton(
                    FetchIcons.Search,
                    stringResource(hint),
                    {
                        isJustOpened = true
                        search.startSearch()
                    },
                )
            }
        }
    }
}

@Composable
internal fun DevConsoleChips(
    modifier: Modifier = Modifier,
    chips: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xs),
        content = chips,
    )
}

/**
 * One of several to choose from, with how many it would show if there are any. While selected it [comesIntoView], also by
 * scrolling whatever its row is in: not for a row further down a form, which would open there.
 */
@Composable
internal fun DevConsoleChip(
    label: String,
    isSelected: Boolean,
    onSelect: () -> Unit,
    count: Int = 0,
    comesIntoView: Boolean = true,
) {
    val colors = FetchTheme.colors
    val intoView = remember { BringIntoViewRequester() }
    LaunchedEffect(isSelected) { if (isSelected && comesIntoView) intoView.bringIntoView() }
    Box(
        Modifier
            .bringIntoViewRequester(intoView)
            .heightIn(min = FetchTheme.spacing.touchTarget)
            .clip(FetchTheme.shapes.control)
            .selectable(isSelected, role = Role.Tab, onClick = onSelect),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 0) stringResource(R.string.devconsole_filter_count, label, count) else label,
            style = FetchTheme.typography.caption,
            color = if (isSelected) colors.onAccent else colors.content,
            maxLines = 1,
            modifier =
                Modifier
                    .background(if (isSelected) colors.accent else colors.glassField, FetchTheme.shapes.control)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
        )
    }
}

/** The ground that a tab's list lies on. */
@Composable
internal fun ColumnScope.DevConsoleGround(content: @Composable () -> Unit) {
    Box(
        Modifier
            .weight(1f)
            .fillMaxWidth()
            .padding(horizontal = FetchTheme.spacing.sm)
            .clip(FetchTheme.shapes.pillInnerSmall)
            .background(FetchTheme.colors.background),
    ) { content() }
}

/**
 * The [shown] rows, the newest last. It stays with the newest as they come, unless the user has scrolled away from it: then a
 * button called [newest] goes there. Below them it says so if the console has ended.
 */
@Composable
internal fun <T : Any> DevConsoleList(
    state: DevConsoleState,
    place: ListPlace,
    shown: List<T>,
    key: (T) -> Any,
    newest: String,
    tag: String,
    contentType: (T) -> Any? = { null },
    row: @Composable (T) -> Unit,
) {
    val list = place.list
    DisposableEffect(place) {
        // Before it is first laid out, so that it is never seen elsewhere.
        if (place.follows) list.requestScrollToItem(shown.lastIndex.coerceAtLeast(0))
        onDispose {}
    }
    LaunchedEffect(place) {
        snapshotFlow { list.isScrollInProgress }.drop(1).collect { if (!it) place.follows = !list.canScrollForward }
    }
    LaunchedEffect(shown) {
        if (place.follows && !list.isScrollInProgress) list.requestScrollToItem(shown.lastIndex.coerceAtLeast(0))
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().testTag(tag),
            state = list,
            contentPadding = PaddingValues(vertical = FetchTheme.spacing.xs),
        ) {
            items(shown, key = key, contentType = contentType) { item ->
                row(item)
                HorizontalDivider(color = FetchTheme.colors.border.copy(alpha = LINE_ALPHA))
            }
            if (state.status == DevConsoleStatus.Ended) {
                item(key = "ended") { DevConsoleEnded(onRetry = state::retry) }
            }
        }
        val isBehind by remember(place) { derivedStateOf { !place.follows && list.canScrollForward } }
        if (isBehind) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(FetchTheme.spacing.touchTarget)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) {
                        place.follows = true
                        list.requestScrollToItem(shown.lastIndex.coerceAtLeast(0))
                    }.semantics { contentDescription = newest },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    FetchIcons.ChevronDown,
                    contentDescription = null,
                    tint = FetchTheme.colors.content,
                    modifier =
                        Modifier
                            .background(FetchTheme.colors.secondary, CircleShape)
                            .padding(FetchTheme.spacing.sm)
                            .size(20.dp),
                )
            }
        }
    }
}

/** The console's own word between a list's rows. */
@Composable
internal fun DevConsoleNote(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = FetchTheme.typography.caption,
        color = FetchTheme.colors.contentMuted,
        modifier = modifier.fillMaxWidth().padding(horizontal = FetchTheme.spacing.md, vertical = 6.dp),
    )
}

@Composable
internal fun DevConsoleEnded(onRetry: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = FetchTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.devconsole_ended),
            style = FetchTheme.typography.caption,
            color = FetchTheme.colors.content,
            modifier = Modifier.weight(1f),
        )
        DevConsoleTextButton(stringResource(R.string.devconsole_retry), onRetry)
    }
}

/** What a tab says when it has nothing to show, for each reason. */
internal data class EmptyTexts(
    @param:StringRes val noPage: Int,
    @param:StringRes val ended: Int,
    @param:StringRes val noMatch: Int,
    @param:StringRes val title: Int,
    @param:StringRes val detail: Int,
)

/** What stands in for a list with nothing in it, and what can be done about that. It [hasItems] if they are only filtered out. */
@Composable
internal fun DevConsoleEmpty(
    state: DevConsoleState,
    page: DevConsolePage,
    hasItems: Boolean,
    texts: EmptyTexts,
) {
    when {
        page.host == null -> {
            DevConsoleSays(R.string.devconsole_no_page, texts.noPage)
        }

        state.status == DevConsoleStatus.Ended -> {
            DevConsoleSays(
                R.string.devconsole_ended,
                texts.ended,
                stringResource(R.string.devconsole_retry) to state::retry,
            )
        }

        hasItems -> {
            DevConsoleSays(R.string.devconsole_no_match, texts.noMatch)
        }

        state.status == DevConsoleStatus.Attached -> {
            DevConsoleSays(texts.title, texts.detail, stringResource(R.string.devconsole_reload) to page.onReload)
        }

        else -> {
            // Mostly over before it could be read.
            var isSlow by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                delay(SLOW_MS)
                isSlow = true
            }
            if (isSlow) DevConsoleSays(R.string.devconsole_connecting, null)
        }
    }
}

@Composable
internal fun DevConsoleSays(
    @StringRes title: Int,
    @StringRes detail: Int?,
    action: Pair<String, () -> Unit>? = null,
) {
    val colors = FetchTheme.colors
    val type = FetchTheme.typography
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            // Large text or a low window can leave it too little room.
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = FetchTheme.spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(title), style = type.label, color = colors.content, textAlign = TextAlign.Center)
            detail?.let {
                Text(
                    stringResource(it),
                    style = type.caption,
                    color = colors.contentMuted,
                    textAlign = TextAlign.Center,
                )
            }
            action?.let { (label, onClick) -> DevConsoleTextButton(label, onClick) }
        }
    }
}

@Composable
internal fun DevConsoleTextButton(
    label: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .heightIn(min = FetchTheme.spacing.touchTarget)
            .clip(FetchTheme.shapes.control)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = FetchTheme.spacing.md),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = FetchTheme.typography.label, color = FetchTheme.colors.accent)
    }
}

/** How strongly a row is washed in the color of what went wrong. */
internal const val WASH = 0.08f

/** Of what a tab has: a list of a few lines with the filters and the foot around it. */
internal val ROOM_FOR_FILTERS = 180.dp
private const val LINE_ALPHA = 0.5f
private const val SLOW_MS = 400L
