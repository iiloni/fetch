package org.iloni.fetch.ui.devconsole

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.GLASS_GROUP_INSET
import org.iloni.fetch.ui.glassGroup
import org.iloni.fetch.ui.glassPress
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryIconButton
import org.iloni.fetch.ui.library.LibraryPlaces
import org.iloni.fetch.ui.library.SearchField
import org.iloni.fetch.ui.library.dissolvingEdges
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

/** Where a tab's lists are, one for each of its filters, as two of them are there while one fades into the other. */
@Stable
internal class ListPlaces {
    private val ofFilters = HashMap<Any, ListPlace>()

    fun of(filter: Any): ListPlace = ofFilters.getOrPut(filter) { ListPlace() }

    /** Has all of them stay with the newest again. */
    fun follow() = ofFilters.values.forEach { it.follows = true }
}

/** Where a list is scrolled to, which it keeps while something else has its place. */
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
            Modifier.fillMaxWidth().padding(start = DEV_CONSOLE_FILL_INSET, end = spacing.xs).keepsSidewaysDrags(),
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

/** What a tab shows with this [filter], or what it says if that is [empty]. */
@Composable
internal fun <F : Any, T> DevConsoleItems(
    state: DevConsoleState,
    filter: F,
    shown: List<T>,
    empty: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    list: @Composable (filter: F, shown: List<T>) -> Unit,
) = DevConsolePlaces(state, filter to shown.isEmpty(), shown, modifier) { (of, isEmpty), items ->
    if (isEmpty) empty() else list(of, items)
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
        DevConsoleGroup(list, tag) {
            itemsIndexed(shown, key = {
                _,
                item,
                ->
                key(item)
            }, contentType = { _, item -> contentType(item) }) { index, item ->
                DevConsoleListRow(isFirst = index == 0) { row(item) }
            }
            if (state.status == DevConsoleStatus.Ended) {
                item(key = "ended") { DevConsoleListRow(isFirst = false) { DevConsoleEnded(onRetry = state::retry) } }
            }
        }
        val isBehind by remember(place) { derivedStateOf { !place.follows && list.canScrollForward } }
        DevConsoleNewestButton(
            isBehind = isBehind,
            label = newest,
            onClick = {
                place.follows = true
                list.requestScrollToItem(shown.lastIndex.coerceAtLeast(0))
            },
            modifier = Modifier.align(Alignment.BottomEnd).padding(horizontal = FetchTheme.spacing.sm),
        )
    }
}

/** Rows on the glass, held together by one group that is as high as they are until they have to scroll in it. */
@Composable
internal fun DevConsoleGroup(
    list: LazyListState,
    tag: String,
    rows: LazyListScope.() -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = FetchTheme.spacing.sm)
            .glassGroup()
            .padding(horizontal = GLASS_GROUP_INSET),
    ) {
        LazyColumn(
            Modifier.fillMaxWidth().dissolvingEdges(list, hasDock = false).testTag(tag),
            state = list,
            contentPadding = PaddingValues(vertical = GLASS_GROUP_INSET),
            content = rows,
        )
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
        modifier = modifier.fillMaxWidth().padding(horizontal = FetchTheme.spacing.sm, vertical = 6.dp),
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

/** The one thing to do with what is open. Material's button has a ripple whatever is around it, so this is one with its measures. */
@Composable
internal fun DevConsoleFilledButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    Box(
        modifier
            .heightIn(min = FetchTheme.spacing.touchTarget)
            .clip(FetchTheme.shapes.control)
            .background(if (enabled) colors.accent else colors.secondary)
            .clickable(
                interactionSource = null,
                indication = glassPress(colors.accentPress),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ).padding(ButtonDefaults.ContentPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = FetchTheme.typography.label,
            color = if (enabled) colors.onAccent else colors.contentMuted,
        )
    }
}

/** Of what a tab has: a list of a few lines with the filters and the foot around it. */
internal val ROOM_FOR_FILTERS = 180.dp
private const val SLOW_MS = 400L
