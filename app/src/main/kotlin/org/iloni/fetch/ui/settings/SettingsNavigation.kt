package org.iloni.fetch.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.core.design.fetchGlassSource
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.icons.FetchIcons

/**
 * Where each page's row of a [SettingsPageList] sits, so its selection can slide between them and
 * a finger held on the dock's selector can be followed onto them. Positions are in the list's own
 * coordinates, which an animation scaling the list in leaves alone.
 */
@Stable
internal class PageRowBounds {
    private var list: LayoutCoordinates? = null
    private val rows = HashMap<SettingsPage, LayoutCoordinates>()

    /** Each page's row in the list. */
    val bounds = mutableStateMapOf<SettingsPage, Rect>()

    fun onList(coordinates: LayoutCoordinates) {
        list = coordinates
        rows.forEach { (page, row) -> measure(page, row) }
    }

    fun onRow(
        page: SettingsPage,
        coordinates: LayoutCoordinates,
    ) {
        rows[page] = coordinates
        measure(page, coordinates)
    }

    /**
     * The page under [window], a point in the window, for a finger sliding up from the selector.
     * Rows take the finger anywhere across the list and a little around it, and the nearest row
     * wins, so the gesture needs no fingertip precision. Null away from the list.
     */
    fun pageAt(
        window: Offset,
        slop: Float,
    ): SettingsPage? {
        val list = list?.takeIf { it.isAttached } ?: return null
        val point = list.windowToLocal(window)
        val size = list.size
        if (point.x < -slop || point.x > size.width + slop) return null
        if (point.y < -slop * 2 || point.y > size.height + slop / 2) return null
        return bounds.minByOrNull { (_, rect) -> kotlin.math.abs(point.y - rect.center.y) }?.key
    }

    private fun measure(
        page: SettingsPage,
        row: LayoutCoordinates,
    ) {
        val list = list ?: return
        if (!list.isAttached || !row.isAttached) return
        val rect = list.localBoundingBoxOf(row, clipBounds = false)
        if (bounds[page] != rect) bounds[page] = rect
    }
}

/**
 * Settings' pages under their headings, a row each, with the selection sliding to [shown]: the
 * open page, or the one a held finger is over. Used by the phone's picker and the wide column.
 */
@Composable
internal fun SettingsPageList(
    current: SettingsPage,
    onSelect: (SettingsPage) -> Unit,
    rows: PageRowBounds,
    modifier: Modifier = Modifier,
    shown: SettingsPage = current,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val shape = FetchTheme.shapes.pillInner
    val selection = rememberSelectionSlide(rows.bounds[shown])
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .drawBehind {
                    val rect = selection.rect ?: return@drawBehind
                    val radius = shape.topStart.toPx(rect.size, this)
                    drawRoundRect(
                        color = colors.secondary,
                        topLeft = Offset(rect.left, selection.top.value),
                        size = Size(rect.width, selection.height.value),
                        cornerRadius = CornerRadius(radius),
                    )
                }.onGloballyPositioned(rows::onList)
                .selectableGroup(),
    ) {
        SettingsPage.bySection.forEachIndexed { index, (section, pages) ->
            Text(
                text = stringResource(section.label),
                style = FetchTheme.typography.caption,
                color = colors.contentMuted,
                modifier =
                    Modifier
                        .padding(
                            start = spacing.lg,
                            end = spacing.lg,
                            top = if (index == 0) spacing.sm else spacing.md,
                            bottom = spacing.xs,
                        ).semantics { heading() },
            )
            pages.forEach { page ->
                PageRow(
                    page = page,
                    selected = page == current,
                    highlighted = page == shown,
                    hovered = page == shown && shown != current,
                    onClick = { onSelect(page) },
                    modifier = Modifier.onGloballyPositioned { rows.onRow(page, it) },
                )
            }
        }
    }
}

/** Where the selection is drawn: it jumps to its first row, then slides. */
@Stable
private class SelectionSlide {
    val top = Animatable(0f)
    val height = Animatable(0f)
    var rect: Rect? by mutableStateOf(null)
}

@Composable
private fun rememberSelectionSlide(target: Rect?): SelectionSlide {
    val slide = remember { SelectionSlide() }
    val spec = FetchTheme.motion.quick<Float>()
    LaunchedEffect(target) {
        if (target == null) return@LaunchedEffect
        if (slide.rect == null) {
            slide.top.snapTo(target.top)
            slide.height.snapTo(target.height)
        } else {
            launch { slide.top.animateTo(target.top, spec) }
            launch { slide.height.animateTo(target.height, spec) }
        }
        slide.rect = target
    }
    return slide
}

@Composable
private fun PageRow(
    page: SettingsPage,
    selected: Boolean,
    highlighted: Boolean,
    hovered: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val motion = FetchTheme.motion
    val tint by animateColorAsState(
        if (highlighted) colors.content else colors.contentMuted,
        motion.quick(),
        label = "pageRowTint",
    )
    val scale by animateFloatAsState(if (hovered) HOVER_SCALE else 1f, motion.quick(), label = "pageRowScale")
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = spacing.touchTarget)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.clip(FetchTheme.shapes.pillInner)
                .selectable(selected = selected, role = Role.Tab, onClick = onClick)
                .padding(horizontal = spacing.lg)
                .testTag(settingsPageTag(page)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Icon(imageVector = page.icon, contentDescription = null, tint = tint, modifier = Modifier.size(ICON_SIZE))
        Text(
            text = stringResource(page.label),
            style = FetchTheme.typography.label,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * What the phone's bar becomes in Settings, in the URL pill's place and glass: Back at its start,
 * and the open [page]'s name, which opens the picker of pages above it. Holding the name (or
 * sliding off it) opens the picker under the finger: [onHold] then, [onHoldMove] as the finger
 * moves and [onHoldEnd] where it lets go (null if the gesture was cancelled), all in window
 * coordinates.
 */
@Composable
internal fun SettingsDock(
    page: SettingsPage,
    pickerOpen: Boolean,
    onBack: () -> Unit,
    onTogglePicker: () -> Unit,
    onHold: () -> Unit,
    onHoldMove: (Offset) -> Unit,
    onHoldEnd: (Offset?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val motion = FetchTheme.motion
    val selectorBackground by animateColorAsState(
        if (pickerOpen) colors.secondary else colors.secondary.copy(alpha = 0f),
        motion.quick(),
        label = "selectorBackground",
    )
    val chevronTurn by animateFloatAsState(if (pickerOpen) 180f else 0f, motion.quick(), label = "selectorChevron")
    val selector = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val hold by rememberUpdatedState(onHold)
    val move by rememberUpdatedState(onHoldMove)
    val end by rememberUpdatedState(onHoldEnd)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(spacing.pillHeight)
                .fetchGlass(FetchTheme.glass, FetchTheme.shapes.pill)
                .padding(spacing.pillInset)
                .testTag(SETTINGS_DOCK_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        BackButton(onBack = onBack, modifier = Modifier.size(spacing.touchTarget))
        Row(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(FetchTheme.shapes.pillInner)
                    .background(selectorBackground)
                    .onGloballyPositioned { selector[0] = it }
                    .clickable(
                        role = Role.Button,
                        onClickLabel =
                            stringResource(
                                if (pickerOpen) R.string.settings_pages_hide else R.string.settings_pages_show,
                            ),
                        onClick = onTogglePicker,
                    )
                    // After the click, so it sees a held finger's release first and keeps it from
                    // also counting as a tap.
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture

                            fun window(position: Offset) =
                                selector[0]?.takeIf { it.isAttached }?.localToWindow(position)
                            hold()
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == held.id }
                                if (change == null) {
                                    end(null)
                                    return@awaitEachGesture
                                }
                                if (change.changedToUp()) {
                                    change.consume()
                                    end(window(change.position))
                                    return@awaitEachGesture
                                }
                                if (change.positionChanged()) {
                                    change.consume()
                                    window(change.position)?.let(move)
                                }
                            }
                        }
                    }.padding(horizontal = spacing.md)
                    .testTag(SETTINGS_PAGE_SELECTOR_TAG),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            AnimatedContent(
                targetState = page,
                transitionSpec = { fadeIn(motion.quick()) togetherWith fadeOut(motion.quick()) },
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
                label = "selectorPage",
            ) { shown ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.md),
                ) {
                    Icon(
                        imageVector = shown.icon,
                        contentDescription = null,
                        tint = colors.contentMuted,
                        modifier = Modifier.size(ICON_SIZE),
                    )
                    Text(
                        text = stringResource(shown.label),
                        style = FetchTheme.typography.address,
                        color = colors.content,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                imageVector = FetchIcons.ChevronUp,
                contentDescription = null,
                tint = colors.contentMuted,
                modifier = Modifier.size(ICON_SIZE).graphicsLayer { rotationZ = chevronTurn },
            )
        }
    }
}

/**
 * The phone's picker of pages: a card of thick glass floating over the dock, as Catch's and
 * Bounce's do. [hovered] is the page a finger held on the dock is over.
 */
@Composable
internal fun SettingsPicker(
    current: SettingsPage,
    hovered: SettingsPage?,
    rows: PageRowBounds,
    onSelect: (SettingsPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .fetchGlassThick(FetchTheme.glass, RoundedCornerShape(FetchTheme.shapes.radii.pill))
                .testTag(SETTINGS_PICKER_TAG),
    ) {
        SettingsPageList(
            current = current,
            shown = hovered ?: current,
            onSelect = onSelect,
            rows = rows,
            modifier =
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(spacing.pillInset),
        )
    }
}

/**
 * The wide screen's column of pages beside the open one: a floating Back pill naming Settings,
 * then the pages under their headings, whose last one scrolls clear of the [bottomReserve] that glass
 * covers.
 */
@Composable
internal fun SettingsNavColumn(
    current: SettingsPage,
    onSelect: (SettingsPage) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    bottomReserve: Dp = 0.dp,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val rows = remember { PageRowBounds() }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(spacing.lg)) {
        Row(
            modifier =
                Modifier
                    .heightIn(min = spacing.pillHeight)
                    .fetchGlass(FetchTheme.glass, FetchTheme.shapes.pill)
                    .clickable(role = Role.Button, onClick = onBack)
                    .padding(start = spacing.pillInset, end = spacing.xl)
                    .testTag(SETTINGS_BACK_TAG),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            BackIcon(Modifier.size(spacing.touchTarget))
            Text(
                text = stringResource(R.string.settings_title),
                style = FetchTheme.typography.title,
                color = colors.content,
            )
        }
        SettingsPageList(
            current = current,
            onSelect = onSelect,
            rows = rows,
            modifier =
                Modifier
                    .weight(1f, fill = false)
                    // In a short window it scrolls under the glass at the bottom of the screen.
                    .fetchGlassSource(FetchTheme.glass)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = bottomReserve),
        )
    }
}

@Composable
private fun BackButton(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .clip(FetchTheme.shapes.pillInner)
                .clickable(role = Role.Button, onClick = onBack)
                .testTag(SETTINGS_BACK_TAG),
        contentAlignment = Alignment.Center,
    ) {
        BackIcon()
    }
}

/** Back's arrow, pointing toward the start in either reading direction. */
@Composable
private fun BackIcon(modifier: Modifier = Modifier) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(modifier, contentAlignment = Alignment.Center) {
        Icon(
            imageVector = FetchIcons.ArrowBack,
            contentDescription = stringResource(R.string.settings_back),
            tint = FetchTheme.colors.content,
            modifier = Modifier.graphicsLayer { if (rtl) scaleX = -1f },
        )
    }
}

/** How far a page's row grows while a held finger is over it. */
private const val HOVER_SCALE = 1.03f

private val ICON_SIZE: Dp = 20.dp
