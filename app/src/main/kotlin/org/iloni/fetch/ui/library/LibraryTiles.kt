package org.iloni.fetch.ui.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LocalFetchGlassBlurEnabled
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.window.keepsSidewaysDrags

/**
 * A library sheet around a list: its [header], then the [body], which runs on behind the [dock] at the
 * sheet's foot, where the thumb is. The body keeps clear of both by the padding it is given. Without a
 * dock it has the sheet to its foot.
 */
@Composable
internal fun LibraryListSheet(
    header: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dock: (@Composable () -> Unit)? = null,
    body: @Composable (contentPadding: PaddingValues) -> Unit,
) {
    val spacing = FetchTheme.spacing
    LibrarySheetSurface(modifier = modifier) {
        // The dock is read before the list, which may be endless.
        Box(Modifier.semantics { inOrder(-2f) }) { header() }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            val foot = if (dock != null) DOCK_RESERVE else spacing.sm
            CompositionLocalProvider(LocalBringIntoViewSpec provides rememberClearOf(foot)) {
                body(PaddingValues(start = spacing.sm, end = spacing.sm, bottom = foot))
            }
            if (dock != null) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .semantics { inOrder(-1f) }
                        .padding(spacing.sm),
                ) {
                    // What it would blur is the page behind the sheet, not the rows under it.
                    CompositionLocalProvider(LocalFetchGlassBlurEnabled provides false) { dock() }
                }
            }
        }
    }
}

/** Scrolls a row that gets the focus into view above the [foot] of the list, not behind the dock there. */
@Composable
private fun rememberClearOf(foot: Dp): BringIntoViewSpec {
    val covered = with(LocalDensity.current) { foot.toPx() }
    return remember(covered) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(
                offset: Float,
                size: Float,
                containerSize: Float,
            ): Float = super.calculateScrollDistance(offset, size, (containerSize - covered).coerceAtLeast(size))
        }
    }
}

private fun SemanticsPropertyReceiver.inOrder(index: Float) {
    isTraversalGroup = true
    traversalIndex = index
}

/**
 * A sheet's search on glass of its own, with a way [onBack] inside it while there is one, and beside it
 * the sheet's main [action], which steps aside while something is searched for.
 */
@Composable
internal fun LibraryDock(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    /** Opens with the keyboard up for a search. */
    searchReady: Boolean = false,
    action: (@Composable () -> Unit)? = null,
) {
    val spacing = FetchTheme.spacing
    val motion = FetchTheme.motion
    // Still what it did on its way out.
    val lastBack = remember { arrayOf(onBack) }
    if (onBack != null) lastBack[0] = onBack
    Row(modifier.fillMaxWidth().testTag(LIBRARY_DOCK_TAG), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = spacing.pillHeight)
                    .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.pill)
                    .padding(spacing.pillInset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(
                visible = onBack != null,
                enter = motion.unfoldIn(Alignment.Start),
                exit = motion.foldOut(Alignment.Start),
            ) {
                LibraryIconButton(
                    icon = FetchIcons.ArrowBack,
                    contentDescription = stringResource(R.string.library_back),
                    onClick = { lastBack[0]?.invoke() },
                    points = true,
                )
            }
            SearchField(
                query = query,
                onQueryChange = onQueryChange,
                hint = stringResource(R.string.library_search_hint),
                modifier = Modifier.weight(1f),
                ready = searchReady,
            )
        }
        if (action != null) {
            AnimatedVisibility(
                visible = query.isEmpty(),
                enter = motion.unfoldIn(Alignment.End),
                exit = motion.foldOut(Alignment.End),
            ) {
                Box(Modifier.padding(start = spacing.sm)) { action() }
            }
        }
    }
}

/** The one thing a sheet is there to add, in the accent, as New tab is in the tab switcher's dock. */
@Composable
internal fun LibraryAddButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .size(FetchTheme.spacing.pillHeight)
                .clip(FetchTheme.shapes.pill)
                .background(FetchTheme.colors.accent)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = FetchIcons.Plus, contentDescription = null, tint = FetchTheme.colors.onAccent)
    }
}

/** Which corners of a tile are its group's own, and rounder than those between tiles. */
@Immutable
internal data class TileCorners(
    val topStart: Boolean,
    val topEnd: Boolean,
    val bottomEnd: Boolean,
    val bottomStart: Boolean,
) {
    companion object {
        /** A tile on its own, as one lifted out of its group is. */
        val All = TileCorners(topStart = true, topEnd = true, bottomEnd = true, bottomStart = true)

        /** Those of tile [index] of [count], filled in rows of [columns], the last of which it may span. */
        fun of(
            index: Int,
            count: Int,
            columns: Int = 1,
        ): TileCorners {
            val column = index % columns
            val atStart = column == 0
            val atEnd = column == columns - 1 || index == count - 1
            val firstRow = index < columns
            val lastRow = index / columns == (count - 1) / columns
            return TileCorners(
                topStart = firstRow && atStart,
                topEnd = firstRow && atEnd,
                bottomEnd = lastRow && atEnd,
                bottomStart = lastRow && atStart,
            )
        }
    }
}

/**
 * The ground of one row in a group of them: the app's background, let into the sheet's glass. A tile that
 * comes to stand at an end of its group, as another goes, rounds off there. Rows are swiped sideways themselves, so
 * a window is pushed to the side from around them.
 */
@Composable
internal fun Modifier.libraryTile(corners: TileCorners): Modifier {
    val color = FetchTheme.colors.background
    val shape = remember { TileShape(corners) }
    // Only while it turns: most rows never do.
    if (!shape.isAt(corners)) {
        val spec = FetchTheme.motion.quick<Float>()
        LaunchedEffect(corners) { shape.turnTo(corners, spec) }
    }
    val outer = FetchTheme.shapes.radii.card
    return graphicsLayer {
        this.shape = shape.outline(outer.toPx(), TILE_INNER_RADIUS.toPx())
        clip = true
    }.background(color).keepsSidewaysDrags()
}

@Stable
private class TileShape(
    corners: TileCorners,
) {
    private var from = corners
    private var to = corners
    private var settled by mutableStateOf(corners)
    private val progress = Animatable(1f)

    fun isAt(corners: TileCorners) = settled == corners && to == corners

    suspend fun turnTo(
        corners: TileCorners,
        spec: AnimationSpec<Float>,
    ) {
        progress.snapTo(0f)
        from = to
        to = corners
        progress.animateTo(1f, spec)
        settled = corners
    }

    /** Read while drawing, so a row turning its corners is not composed again. */
    fun outline(
        outer: Float,
        inner: Float,
    ): RoundedCornerShape {
        val at = progress.value

        fun radius(corner: (TileCorners) -> Boolean) =
            lerp(if (corner(from)) outer else inner, if (corner(to)) outer else inner, at)
        return RoundedCornerShape(
            topStart = radius(TileCorners::topStart),
            topEnd = radius(TileCorners::topEnd),
            bottomEnd = radius(TileCorners::bottomEnd),
            bottomStart = radius(TileCorners::bottomStart),
        )
    }
}

/**
 * Has a list dissolve into the glass rather than end in a line, at its top by as far as it has scrolled
 * from there and at its foot by as far as it has yet to go, so at either end it is all there. It is gone
 * soon after it goes under the dock, as that glass lets a little through.
 */
private fun Modifier.dissolvingEdges(
    hasDock: Boolean,
    fromStart: () -> Int,
    toEnd: () -> Int,
): Modifier =
    drawWithContent {
        fun fade(
            from: Float,
            to: Float,
            colors: List<Color>,
            until: Float = to,
        ) = drawRect(
            brush = Brush.verticalGradient(colors, from, to),
            topLeft = Offset(0f, from),
            size = Size(size.width, until - from),
            blendMode = BlendMode.DstIn,
        )
        // Not an offscreen graphicsLayer: Android keeps that one and redraws only what changed in it, which
        // now and then left a deleted row out of the first frame of its fade.
        drawContext.canvas.withSaveLayer(size.toRect(), layer) {
            this@drawWithContent.drawContent()
            val top = minOf(fromStart().toFloat(), EDGE.toPx())
            if (top > 0f) fade(0f, top, listOf(Color.Transparent, Color.Black))
            val bottom = minOf(toEnd().toFloat(), EDGE.toPx())
            val dock = if (hasDock) DOCK_RESERVE.toPx() else 0f
            if (hasDock || bottom > 0f) {
                val start = size.height - dock - bottom
                fade(
                    start,
                    size.height - dock * BEHIND_DOCK,
                    listOf(Color.Black, Color.Transparent),
                    until = size.height,
                )
            }
        }
    }

internal fun Modifier.dissolvingEdges(
    state: LazyListState,
    hasDock: Boolean,
): Modifier =
    dissolvingEdges(
        hasDock = hasDock,
        fromStart = { if (state.firstVisibleItemIndex > 0) Int.MAX_VALUE else state.firstVisibleItemScrollOffset },
        toEnd = {
            state.layoutInfo
                .run {
                    val last = visibleItemsInfo.lastOrNull()
                    when {
                        last == null -> 0
                        last.index < totalItemsCount - 1 -> Int.MAX_VALUE
                        else -> last.offset + last.size + afterContentPadding - viewportEndOffset
                    }
                }.coerceAtLeast(0)
        },
    )

internal fun Modifier.dissolvingEdges(
    state: LazyGridState,
    hasDock: Boolean,
): Modifier =
    dissolvingEdges(
        hasDock = hasDock,
        fromStart = { if (state.firstVisibleItemIndex > 0) Int.MAX_VALUE else state.firstVisibleItemScrollOffset },
        toEnd = {
            state.layoutInfo
                .run {
                    val last = visibleItemsInfo.lastOrNull()
                    when {
                        last == null -> 0
                        last.index < totalItemsCount - 1 -> Int.MAX_VALUE
                        else -> last.offset.y + last.size.height + afterContentPadding - viewportEndOffset
                    }
                }.coerceAtLeast(0)
        },
    )

internal fun Modifier.dissolvingEdges(state: ScrollState): Modifier =
    dissolvingEdges(
        hasDock = false,
        fromStart = { state.value },
        toEnd = { state.maxValue - state.value },
    )

private val layer = Paint()

/** How much of the room kept for the dock has nothing of the list left in it. */
private const val BEHIND_DOCK = 0.8f

/** A title gets a second line where large text would leave little of it on one. */
@Composable
internal fun tileTitleLines(): Int = if (LocalDensity.current.fontScale >= LARGE_TEXT) 2 else 1

/** What a list keeps clear at its foot for the dock: the pill and the gaps around it. */
internal val DOCK_RESERVE = 72.dp

/** Where a sheet's title and path start, in line with what is on its tiles. */
internal val SHEET_TEXT_INSET = 20.dp

/** Between the tiles of a group. */
internal val TILE_GAP = 2.dp

private val TILE_INNER_RADIUS: Dp = 5.dp

private val EDGE = 20.dp
private const val LARGE_TEXT = 1.3f

internal const val LIBRARY_DOCK_TAG = "library_dock"
