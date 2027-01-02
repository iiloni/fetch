package org.iloni.fetch.ui.bar

import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import org.iloni.fetch.R
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.history.HistoryRepository
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.design.FetchPopover
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.design.fetchPopover
import org.iloni.fetch.core.design.rememberFetchPopover
import org.iloni.fetch.ui.FaviconPlate
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.rememberFavicon
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt

/**
 * The pages on this device that match [input], best first, kept up to date as they change.
 * Nothing typed ever leaves the device. A private tab ([isPrivate]) is offered shortcuts and
 * bookmarks, which the user saved on purpose; its lookup never so much as reads history.
 */
internal fun localSuggestions(
    input: String,
    isPrivate: Boolean,
    shortcuts: ShortcutRepository,
    bookmarks: BookmarkRepository,
    history: HistoryRepository,
    context: CoroutineContext = Dispatchers.Default,
    clock: () -> Long = System::currentTimeMillis,
): Flow<List<Suggestion>> {
    val query = SuggestionQuery.of(input) ?: return flowOf(emptyList())
    return combine(
        shortcuts.shortcuts(),
        bookmarks.bookmarks(query.lookup),
        if (isPrivate) flowOf(emptyList()) else history.entries(query.lookup, HISTORY_LOOKUP_LIMIT),
    ) { pinned, bookmarked, visited ->
        rankSuggestions(query, pinned, bookmarked, visited, nowEpochMs = clock())
    }.flowOn(context)
}

/**
 * Suggestions while the address is edited (spec: The bar), on thick glass above the editing
 * pill, as wide as it is ([anchor]). [query] is what the user typed, or null while there is
 * nothing to suggest for: not editing, or nothing typed yet. A tap opens the page ([onOpen]).
 *
 * The best match sits at the bottom, next to the field and under the thumb. The pill rides
 * above the keyboard and the panel rides on the pill; where that leaves little room (landscape)
 * the best matches stay in view and the rest scroll.
 *
 * It grows out of the pill and shrinks back into it. On its way out it keeps what it showed and
 * its place, and takes no action, as the overflow menu does.
 */
@Composable
fun AddressSuggestions(
    query: String?,
    isPrivate: Boolean,
    shortcuts: ShortcutRepository,
    bookmarks: BookmarkRepository,
    history: HistoryRepository,
    anchor: BarAnchor,
    onOpen: (url: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Keyed to the mode, so nothing a regular tab found is on screen in a private one, not even
    // on its way out.
    key(isPrivate) {
        val found = rememberSuggestions(query, isPrivate, shortcuts, bookmarks, history)
        val open = query != null && found.isNotEmpty()
        val popover = rememberFetchPopover(open)
        if (popover.isPresent) {
            val last = remember { LastSuggestions() }
            if (open) last.suggestions = found
            SuggestionPanel(last.suggestions, query, isPrivate, popover, anchor, onOpen, modifier)
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
private fun rememberSuggestions(
    query: String?,
    isPrivate: Boolean,
    shortcuts: ShortcutRepository,
    bookmarks: BookmarkRepository,
    history: HistoryRepository,
): List<Suggestion> {
    val latestQuery by rememberUpdatedState(query)
    // One flow while the screen lives, so the next query keeps the last results up until its
    // own arrive instead of closing the panel between two letters.
    val found by remember(isPrivate, shortcuts, bookmarks, history) {
        snapshotFlow { latestQuery }.flatMapLatest { typed ->
            if (typed == null) {
                flowOf(emptyList())
            } else {
                localSuggestions(typed, isPrivate, shortcuts, bookmarks, history)
            }
        }
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    return found
}

/** What the panel last showed while open. A plain holder, not state: it only follows the panel. */
private class LastSuggestions {
    var suggestions: List<Suggestion> = emptyList()
}

/** Where the pill last was while the panel was open. A plain holder too. */
private class LastPill {
    var bounds: Rect = Rect.Zero
}

@Composable
private fun SuggestionPanel(
    suggestions: List<Suggestion>,
    query: String?,
    isPrivate: Boolean,
    popover: FetchPopover,
    anchor: BarAnchor,
    onOpen: (url: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    val title = stringResource(R.string.suggestions_title)
    val insets = WindowInsets.safeDrawing
    val open = popover.isOpen
    // Where this layer sits in the root, which the anchor's bounds are measured in.
    val origin = remember { mutableStateOf(Offset.Zero) }
    val last = remember { LastPill() }
    val scroll = rememberScrollState()
    // What is typed next starts from its best match again, wherever the last list was scrolled.
    LaunchedEffect(query) { if (query != null) scroll.scrollTo(0) }
    Box(modifier.fillMaxSize().onPlaced { origin.value = it.positionInRoot() }) {
        Column(
            modifier =
                Modifier
                    .layout { measurable, constraints ->
                        // Read here, in layout, so the panel follows the pill, and the keyboard
                        // under it, without recomposing. Closing, it stays put.
                        if (open) last.bounds = anchor.bounds.translate(-origin.value)
                        val pill = last.bounds
                        val top = insets.getTop(this) + spacing.sm.roundToPx()
                        val bottom = pill.top.roundToInt() - spacing.sm.roundToPx()
                        val panel =
                            measurable.measure(
                                Constraints
                                    .fixedWidth(pill.width.roundToInt())
                                    .copy(minHeight = 0, maxHeight = (bottom - top).coerceAtLeast(0)),
                            )
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            // Without room for one row there is nothing worth showing.
                            if (bottom - top >= ROW_HEIGHT.roundToPx()) {
                                panel.place(pill.left.roundToInt(), bottom - panel.height)
                            }
                        }
                    }.fetchPopover(popover) { TransformOrigin(0.5f, 1f) }
                    .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.pill)
                    .consumeTaps()
                    .testTag(SUGGESTIONS_TAG)
                    .then(
                        if (open) {
                            Modifier.semantics {
                                paneTitle = title
                                isTraversalGroup = true
                            }
                        } else {
                            Modifier.clearAndSetSemantics {}
                        },
                    ).animateContentSize(FetchTheme.motion.quick(), Alignment.BottomStart)
                    // Scrolled from the bottom, where the best match is.
                    .verticalScroll(scroll, reverseScrolling = true)
                    .padding(spacing.pillInset),
        ) {
            for (index in suggestions.indices.reversed()) {
                val suggestion = suggestions[index]
                key(suggestion.url) {
                    SuggestionRow(
                        suggestion = suggestion,
                        isPrivate = isPrivate,
                        live = open,
                        onClick = { onOpen(suggestion.url) },
                        // Read out best first, though it is drawn last.
                        modifier = Modifier.semantics { traversalIndex = index.toFloat() },
                    )
                }
            }
        }
    }
}

/** [live] is whether it can be tapped at all; it looks the same either way. */
@Composable
private fun SuggestionRow(
    suggestion: Suggestion,
    isPrivate: Boolean,
    live: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = ROW_HEIGHT)
                .clip(FetchTheme.shapes.pillInner)
                .clickable(
                    enabled = live,
                    onClickLabel = stringResource(R.string.suggestion_open),
                    role = Role.Button,
                    onClick = onClick,
                ).padding(horizontal = spacing.md, vertical = spacing.xs)
                .testTag(SUGGESTION_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        SiteIcon(suggestion.url, suggestion.address, isPrivate)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
            Text(
                text = suggestion.title,
                style = FetchTheme.typography.body,
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (suggestion.address != suggestion.title) {
                Text(
                    text = suggestion.address,
                    style = FetchTheme.typography.caption,
                    color = colors.contentMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            painter = suggestion.source.icon(),
            contentDescription = stringResource(suggestion.source.label),
            tint = colors.contentMuted,
            modifier = Modifier.size(SOURCE_ICON_SIZE),
        )
    }
}

/**
 * The site's icon, or its initial. A private tab looks only among private browsing's icons:
 * reading a saved one marks its file as used, and would tell that the site was visited.
 */
@Composable
internal fun SiteIcon(
    url: String,
    /** As it is shown, for the initial. */
    address: String,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = SITE_ICON_SIZE,
) {
    val colors = FetchTheme.colors
    val icon = rememberFavicon(url, isPrivate)
    if (icon != null) {
        FaviconPlate(icon, size, modifier)
        return
    }
    Box(
        modifier =
            modifier
                .size(size)
                .background(if (isPrivate) colors.privateAccent else colors.accentSubtle, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text =
                address
                    .firstOrNull { it.isLetterOrDigit() }
                    ?.uppercase()
                    .orEmpty(),
            style = FetchTheme.typography.label,
            color = if (isPrivate) colors.onPrivateAccent else colors.accent,
            // Decorative: the title beside it names the site.
            modifier = Modifier.clearAndSetSemantics { testTag = SUGGESTION_MONOGRAM_TAG },
        )
    }
}

@Composable
private fun SuggestionSource.icon(): Painter =
    when (this) {
        SuggestionSource.Shortcut -> painterResource(R.drawable.ic_library_pin)
        SuggestionSource.Bookmark -> rememberVectorPainter(FetchIcons.StarFilled)
        SuggestionSource.History -> rememberVectorPainter(FetchIcons.History)
    }

@get:StringRes
private val SuggestionSource.label: Int
    get() =
        when (this) {
            SuggestionSource.Shortcut -> R.string.suggestion_shortcut
            SuggestionSource.Bookmark -> R.string.suggestion_bookmark
            SuggestionSource.History -> R.string.suggestion_history
        }

/** The latest matching visits to rank: plenty for five places, and quick on every letter. */
private const val HISTORY_LOOKUP_LIMIT = 300

private val ROW_HEIGHT = 56.dp
private val SITE_ICON_SIZE = 32.dp
private val SOURCE_ICON_SIZE = 18.dp

const val SUGGESTIONS_TAG = "address_suggestions"
const val SUGGESTION_TAG = "address_suggestion"
const val SUGGESTION_MONOGRAM_TAG = "address_suggestion_monogram"
