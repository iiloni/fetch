package org.iloni.fetch.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.ButtonHold
import org.iloni.fetch.core.data.settings.CompactBarStyle
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.data.settings.holds
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.actions.icon
import org.iloni.fetch.ui.actions.isDirectional
import org.iloni.fetch.ui.actions.label
import org.iloni.fetch.ui.actions.title
import org.iloni.fetch.ui.bar.barForm
import org.iloni.fetch.ui.bar.barInset
import org.iloni.fetch.ui.bar.fieldGap
import org.iloni.fetch.ui.bar.hasButtonsOutsideField
import org.iloni.fetch.ui.bar.isCard
import org.iloni.fetch.ui.bar.roomForButtons
import org.iloni.fetch.ui.bar.roomForLowerButtons
import org.iloni.fetch.ui.icons.FetchIcons
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * The toolbar editor (spec: Buttons on the bar): a live preview of the bar in either tier, that
 * tier's layout, and the bar's buttons over a tray of the other actions, moved
 * between the two by holding and dragging, or by a tap, which on the bar also offers what holding the
 * button does ([HoldCard]). Only a device that [foldsBetweenTiers] has both to
 * choose from, starting with the [tier] the window has; any other has the bar of its own.
 */
@Composable
internal fun BarEditorPage(
    settings: BrowserSettings,
    actions: SettingsActions,
    tier: LayoutTier,
    foldsBetweenTiers: Boolean,
    scroll: ScrollState,
) {
    var chosen by rememberSaveable { mutableStateOf(tier) }
    val edited = if (foldsBetweenTiers) chosen else tier
    val form = settings.barForm(edited)
    val state = remember(form) { BarEditorState(form) }
    val stored = settings.barButtons(form)
    val haptics = FetchTheme.haptics
    val direction = LocalLayoutDirection.current
    val previewWidth = barPreviewWidth(edited, form, isWindowTier = edited == tier)
    state.stored = stored
    // What is there already may stay, such as buttons put there in a wider window.
    state.capacity =
        with(FetchTheme.spacing) {
            BarCapacity(
                beside =
                    roomForButtons(form, previewWidth)
                        .coerceAtLeast(stored.besideAddress)
                        .coerceAtMost(form.capacity),
                below =
                    roomForLowerButtons(form, previewWidth)
                        .coerceAtLeast(stored.below.orEmpty().size)
                        .coerceAtMost(form.lowerCapacity),
            )
        }
    SideEffect {
        state.haptics = haptics
        state.direction = direction
        state.onChange = { actions.onBarButtons(form, it) }
    }
    val buttons = state.buttons
    // What was let go stays until the repository has it too. If the write fails, it never does.
    LaunchedEffect(state, buttons, stored, state.isWriting) {
        if (!state.isWriting) return@LaunchedEffect
        if (buttons != stored) delay(WRITE_WAIT_MS)
        state.settled(buttons)
    }
    // Composed only while a button is held, so it comes before Settings' own Back.
    if (state.held != null) BackHandler { state.cancel() }
    ScrollWhileHeld(state, scroll)

    Column(verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xl)) {
        Column(verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.md)) {
            if (foldsBetweenTiers) {
                SegmentedControl(
                    options = listOf(LayoutTier.Compact, LayoutTier.Expanded),
                    selected = edited,
                    label = {
                        stringResource(
                            if (it == LayoutTier.Expanded) R.string.bar_editor_unfolded else R.string.bar_editor_phone,
                        )
                    },
                    onSelect = { chosen = it },
                    optionTag = ::barEditorTierTag,
                )
            }
            BarPreview(edited, settings, buttons, previewWidth)
        }
        if (edited == LayoutTier.Expanded) {
            LayoutChoices(
                options = ExpandedBarStyle.entries,
                selected = settings.expandedBarStyle,
                details = listOf(R.string.bar_editor_layout_one_detail, R.string.bar_editor_layout_two_detail),
                onSelect = actions.onExpandedBarStyle,
                tag = ::barStyleTag,
            )
        } else {
            LayoutChoices(
                options = CompactBarStyle.entries,
                selected = settings.compactBarStyle,
                details = listOf(R.string.bar_editor_phone_one_detail, R.string.bar_editor_phone_two_detail),
                onSelect = actions.onCompactBarStyle,
                tag = ::barStyleTag,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.sm)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = FetchTheme.spacing.lg)) {
                Text(
                    text = stringResource(R.string.bar_editor_on_bar),
                    style = FetchTheme.typography.label,
                    color = FetchTheme.colors.contentMuted,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.bar_editor_count, buttons.size, state.capacity.total),
                    style = FetchTheme.typography.label,
                    color =
                        with(FetchTheme.colors) {
                            if (state.notice == BarNotice.Full || state.notice == BarNotice.RowFull) {
                                destructive
                            } else {
                                contentMuted
                            }
                        },
                    modifier = Modifier.testTag(BAR_EDITOR_COUNT_TAG),
                )
            }
            BarBoard(state) { button -> HoldCard(button, settings.gestures, actions.onGestures) }
        }
        SettingsGroup {
            SettingsActionRow(
                title = stringResource(R.string.bar_editor_reset),
                onClick = state::reset,
                enabled = buttons != form.defaultButtons,
                destructive = true,
                modifier = Modifier.testTag(BAR_EDITOR_RESET_TAG),
            )
        }
    }
}

/** How the bar being edited is laid out: the [options] are one row and two, whose [details] differ by tier. */
@Composable
private fun <T> LayoutChoices(
    options: List<T>,
    selected: T,
    details: List<Int>,
    onSelect: (T) -> Unit,
    tag: (T) -> String,
) {
    SettingsGroup(title = stringResource(R.string.bar_editor_layout)) {
        SettingsChoices {
            options.forEachIndexed { index, style ->
                if (index > 0) SettingsDivider()
                SettingsChoiceRow(
                    title = stringResource(LAYOUT_NAMES[index]),
                    detail = stringResource(details[index]),
                    selected = style == selected,
                    onSelect = { onSelect(style) },
                    modifier = Modifier.testTag(tag(style)),
                )
            }
        }
    }
}

/**
 * The bar as a board to arrange its buttons on, over the tray of the others, laid out by [barEditorPlan].
 * Between them is the [card] of the button that was tapped.
 */
@Composable
private fun BarBoard(
    state: BarEditorState,
    card: @Composable (BarAction) -> Unit,
) {
    val spacing = FetchTheme.spacing
    val typography = FetchTheme.typography
    val hintHeight = maxOf(spacing.pillHeight, typography.bodySmall.lines(2) + spacing.lg)
    val headingHeight = typography.label.lines(1) + spacing.sm
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val sizes =
            with(density) {
                BarEditorSizes(
                    width = maxWidth.toPx(),
                    button = spacing.touchTarget.toPx(),
                    inset = spacing.barInset(state.form).toPx(),
                    hasField = state.form.isCard,
                    fieldGap = if (state.form.hasButtonsOutsideField) spacing.fieldGap.toPx() else null,
                    lowerInset = spacing.pillInset.toPx(),
                    addressMin = ADDRESS_MIN.toPx(),
                    between = (hintHeight + headingHeight).toPx(),
                    // Larger text has fewer names to a row, rather than names broken inside a word.
                    trayCellMin = (TRAY_CELL_MIN * fontScale.coerceAtLeast(1f)).toPx(),
                    trayCellHeight = (spacing.touchTarget + typography.caption.lines(2) + spacing.md).toPx(),
                )
            }
        // Folded, rotated or resized: the finger is no longer where the button is.
        LaunchedEffect(state, sizes) { state.cancel() }
        state.sizes = sizes
        // Laid out anew it is simply there, so what is on its way starts over with the sizes.
        key(state, sizes) { BarBoardContent(state, sizes, hintHeight, headingHeight, card) }
    }
}

@Composable
private fun BarBoardContent(
    state: BarEditorState,
    sizes: BarEditorSizes,
    hintHeight: Dp,
    headingHeight: Dp,
    card: @Composable (BarAction) -> Unit,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val motion = FetchTheme.motion
    val density = LocalDensity.current
    val plan = barEditorPlan(state.buttons, sizes, state.cardRoom)
    val isHeld = state.held != null
    // The page keeps its length under a finger that is dragging, so that it does not scroll away.
    val lifted = remember(isHeld) { plan.height }
    val height by animateFloatAsState(
        if (isHeld) maxOf(lifted, plan.height) else plan.height,
        motion.bar(),
        label = "editorHeight",
    )
    val barHeight by animateFloatAsState(plan.barHeight, motion.bar(), label = "editorBar")
    val cardRoom by animateFloatAsState(state.cardRoom, motion.bar(), label = "editorCard")
    val address by animateRectAsState(plan.address, motion.bar(), label = "editorAddress")

    val field by animateRectAsState(plan.field ?: plan.address, motion.bar(), label = "editorField")

    // As on the bar: a card is rounder, around the address's field.
    val shape = if (plan.field == null) FetchTheme.shapes.pill else FetchTheme.shapes.dockedSheet

    Box(
        Modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val tall = height.roundToInt().coerceAtLeast(0)
                val placeable = measurable.measure(constraints.copy(minHeight = tall, maxHeight = tall))
                layout(placeable.width, tall) { placeable.place(0, 0) }
            }.onGloballyPositioned(state::onPlaced)
            .barEditorDrag(state)
            .testTag(BAR_EDITOR_TAG),
    ) {
        // The bar.
        Box(
            Modifier
                .fillMaxWidth()
                .layout { measurable, constraints ->
                    val tall = barHeight.roundToInt().coerceAtLeast(0)
                    val placeable = measurable.measure(constraints.copy(minHeight = tall, maxHeight = tall))
                    layout(placeable.width, tall) { placeable.place(0, 0) }
                }.clip(shape)
                .background(colors.surface)
                .border(HAIRLINE, colors.border, shape),
        )
        if (plan.field != null) {
            Box(
                with(density) {
                    Modifier
                        .offset { IntOffset(field.left.roundToInt(), field.top.roundToInt()) }
                        .size(field.width.toDp(), field.height.toDp())
                        .background(colors.glassField, FetchTheme.shapes.pill)
                },
            )
        }
        Box(
            Modifier
                .offset { IntOffset(address.left.roundToInt(), address.top.roundToInt()) }
                .layout { measurable, _ ->
                    val wide = address.width.roundToInt().coerceAtLeast(0)
                    val tall = address.height.roundToInt().coerceAtLeast(0)
                    val placeable =
                        measurable.measure(Constraints.fixed(wide, tall))
                    layout(wide, tall) { placeable.place(0, 0) }
                },
        ) { AddressBlock(outlined = plan.field == null) }
        // Under it, what a tap or a full bar has to say, then the tray's heading.
        Column(Modifier.fillMaxWidth().offset { IntOffset(0, barHeight.roundToInt()) }) {
            BarHint(state, Modifier.fillMaxWidth().height(hintHeight))
            Text(
                text = stringResource(R.string.bar_editor_tray),
                style = FetchTheme.typography.label,
                color = colors.contentMuted,
                modifier =
                    Modifier
                        .offset { IntOffset(0, cardRoom.roundToInt()) }
                        .height(headingHeight)
                        .padding(horizontal = spacing.lg)
                        .semantics { heading() },
            )
        }
        HoldCardPlace(state, top = { barHeight.roundToInt() + hintHeight.roundToPx() }, card)
        val cell = with(density) { plan.trayCellWidth.toDp() }
        val cellHeight = with(density) { sizes.trayCellHeight.toDp() }
        for (action in BarAction.entries) {
            key(action) { BarTile(state, action, plan, cell, cellHeight) }
        }
    }
}

/** One action: an icon on the bar, or with its name in the tray, going to its place on the bar spring. */
@Composable
private fun BarTile(
    state: BarEditorState,
    action: BarAction,
    plan: BarEditorPlan,
    cellWidth: Dp,
    cellHeight: Dp,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val motion = FetchTheme.motion
    val slot = plan.centerOf(action) ?: return
    val onBar = action in plan.onBar
    val isHeld = state.held == action
    val isSelected = state.selected == action && onBar
    val tile = remember { state.tile(action, slot) }
    val position = tile.position
    LaunchedEffect(position, slot, isHeld) {
        if (isHeld) return@LaunchedEffect
        if (motion.reducedMotion) position.snapTo(slot) else position.animateTo(slot, motion.bar())
    }
    val lift by animateFloatAsState(if (isHeld) 1f else 0f, motion.quick(), label = "tileLift")
    val named by animateFloatAsState(if (onBar) 0f else 1f, motion.quick(), label = "tileName")
    val plate by animateColorAsState(
        when {
            isHeld -> colors.surfaceElevated
            isSelected -> colors.accentSubtle
            onBar -> colors.secondary.copy(alpha = 0f)
            else -> colors.secondary
        },
        motion.quick(),
        label = "tilePlate",
    )
    val muted = !onBar && state.isFull && !isHeld
    val width = if (onBar) spacing.touchTarget else cellWidth
    val name = stringResource(action.title)
    val shape = FetchTheme.shapes.pillInner
    Box(
        Modifier
            .zIndex(
                if (isHeld) {
                    2f
                } else if (lift > 0f) {
                    1f
                } else {
                    0f
                },
            ).offset {
                val at = if (isHeld) state.heldAt ?: position.value else position.value
                IntOffset(
                    (at.x - width.toPx() / 2).roundToInt(),
                    (at.y - spacing.touchTarget.toPx() / 2).roundToInt(),
                )
            }.size(width, if (onBar) spacing.touchTarget else cellHeight)
            .then(if (isHeld || lift > 0f) Modifier else Modifier.clip(shape))
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(if (onBar) R.string.bar_editor_more else R.string.bar_editor_add),
            ) { if (onBar) state.select(action) else state.add(action) }
            .tileSemantics(state, action, name, onBar, isSelected)
            .testTag(barEditorTileTag(action)),
    ) {
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .size(spacing.touchTarget)
                .graphicsLayer {
                    scaleX = 1f + LIFT_SCALE * lift
                    scaleY = scaleX
                    shadowElevation = LIFT_SHADOW.toPx() * lift
                    this.shape = shape
                }.background(plate, shape),
            contentAlignment = Alignment.Center,
        ) {
            val rtl = action.isDirectional && LocalLayoutDirection.current == LayoutDirection.Rtl
            val tint = if (muted) colors.contentMuted else colors.content
            if (action == BarAction.Tabs) {
                TabCountIcon(tint)
            } else {
                Icon(
                    imageVector = action.icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.graphicsLayer { if (rtl) scaleX = -1f },
                )
            }
        }
        Text(
            text = name,
            style = FetchTheme.typography.caption,
            color = if (muted) colors.contentMuted else colors.content,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = spacing.touchTarget + spacing.xs)
                    .requiredWidth(cellWidth - spacing.sm)
                    .graphicsLayer { alpha = named }
                    .clearAndSetSemantics {},
        )
    }
}

/** What a tile says of itself, and everything a drag does as actions of its own. */
@Composable
private fun Modifier.tileSemantics(
    state: BarEditorState,
    action: BarAction,
    name: String,
    onBar: Boolean,
    isSelected: Boolean,
): Modifier {
    if (!onBar) return semantics { contentDescription = name }
    val buttons = state.buttons
    val lower = buttons.below
    val (row, where) =
        when {
            lower == null -> buttons.all to R.string.bar_editor_place
            action in lower -> lower to R.string.bar_editor_place_lower
            else -> buttons.before + buttons.after to R.string.bar_editor_place_beside
        }
    val place = stringResource(where, row.indexOf(action) + 1, row.size)
    val earlier = stringResource(R.string.bar_editor_earlier)
    val later = stringResource(R.string.bar_editor_later)
    val remove = stringResource(R.string.bar_editor_remove)
    return semantics {
        contentDescription = name
        stateDescription = place
        selected = isSelected
        customActions =
            buildList {
                if (state.moved(action, -1) != null) {
                    add(CustomAccessibilityAction(earlier) { state.move(action, -1) })
                }
                if (state.moved(action, 1) != null) {
                    add(CustomAccessibilityAction(later) { state.move(action, 1) })
                }
                if (state.canRemove(action)) {
                    add(
                        CustomAccessibilityAction(remove) {
                            state.remove(action)
                            true
                        },
                    )
                }
            }
    }
}

/** Under the bar: how it works, that it is full, or what can be done with the button that was tapped. */
@Composable
private fun BarHint(
    state: BarEditorState,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val motion = FetchTheme.motion
    val selected = state.selected
    AnimatedContent(
        targetState = selected,
        transitionSpec = { fadeIn(motion.quick()) togetherWith fadeOut(motion.quick()) },
        contentAlignment = Alignment.CenterStart,
        label = "editorHint",
        modifier = modifier,
    ) { action ->
        Row(
            modifier = Modifier.fillMaxSize().padding(start = spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (action == null) {
                Text(
                    text =
                        stringResource(
                            when (state.notice) {
                                BarNotice.Full -> R.string.bar_editor_full
                                BarNotice.RowFull -> R.string.bar_editor_row_full
                                BarNotice.MenuStays -> R.string.bar_editor_menu_stays
                                BarNotice.RowStays -> R.string.bar_editor_row_stays
                                null -> R.string.bar_editor_hint
                            },
                        ),
                    style = FetchTheme.typography.bodySmall,
                    color = if (state.notice != null) colors.destructive else colors.contentMuted,
                    modifier =
                        Modifier
                            .padding(end = spacing.lg)
                            .semantics { if (state.notice != null) liveRegion = LiveRegionMode.Polite }
                            .testTag(BAR_EDITOR_HINT_TAG),
                )
            } else {
                Text(
                    text = stringResource(action.title),
                    style = FetchTheme.typography.label,
                    color = colors.content,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                HintButton(
                    FetchIcons.ArrowBack,
                    stringResource(R.string.bar_editor_earlier),
                    directional = true,
                    enabled = state.moved(action, -1) != null,
                    onClick = { state.move(action, -1) },
                    modifier = Modifier.testTag(BAR_EDITOR_EARLIER_TAG),
                )
                HintButton(
                    FetchIcons.ArrowForward,
                    stringResource(R.string.bar_editor_later),
                    directional = true,
                    enabled = state.moved(action, 1) != null,
                    onClick = { state.move(action, 1) },
                    modifier = Modifier.testTag(BAR_EDITOR_LATER_TAG),
                )
                HintButton(
                    FetchIcons.Close,
                    stringResource(R.string.bar_editor_remove),
                    enabled = state.canRemove(action),
                    onClick = { state.remove(action) },
                    modifier = Modifier.testTag(BAR_EDITOR_REMOVE_TAG),
                )
            }
        }
    }
}

/** Where the [card] of the button that was tapped is, fading as it comes and goes, and brought into view. */
@Composable
private fun HoldCardPlace(
    state: BarEditorState,
    top: Density.() -> Int,
    card: @Composable (BarAction) -> Unit,
) {
    val motion = FetchTheme.motion
    val spacing = FetchTheme.spacing
    AnimatedContent(
        targetState = state.selected,
        transitionSpec = { fadeIn(motion.quick()) togetherWith fadeOut(motion.quick()) using null },
        label = "editorHold",
        modifier = Modifier.fillMaxWidth().offset { IntOffset(0, top()) },
    ) { button ->
        if (button == null) return@AnimatedContent
        val view = remember { BringIntoViewRequester() }
        val isShown = button == state.selected
        val clearance = with(LocalDensity.current) { CARD_CLEARANCE.toPx() }
        Box(
            Modifier
                .bringIntoViewRequester(view)
                // One on its way out no longer says how tall the card is.
                .onSizeChanged { if (isShown) state.cardHeight = it.height.toFloat() }
                .padding(bottom = spacing.lg),
        ) { card(button) }
        // Clear of the dock too, and no further: a short screen still shows the bar above it.
        LaunchedEffect(view, isShown) {
            if (isShown) {
                withFrameNanos {}
                view.bringIntoView(Rect(0f, 0f, 1f, state.cardHeight + clearance))
            }
        }
    }
}

/**
 * What holding [button] does, to choose as in the gesture settings. The tab count's and the menu's are the
 * very same settings as there. One button for every form of the bar, so it is not the layout's.
 */
@Composable
private fun HoldCard(
    button: BarAction,
    gestures: BarGestures,
    onChange: (change: (BarGestures) -> BarGestures) -> Unit,
) {
    SettingsGroup {
        when (button) {
            BarAction.Tabs -> {
                TabCountHoldRow(gestures, onChange, title = R.string.bar_editor_hold, tag = BAR_EDITOR_HOLD_TAG)
            }

            BarAction.Menu -> {
                MenuHoldRow(gestures, onChange, title = R.string.bar_editor_hold, tag = BAR_EDITOR_HOLD_TAG)
            }

            else -> {
                val hold = gestures.buttonHold(button)
                val holds = button.holds
                GestureRow(
                    title = R.string.bar_editor_hold,
                    options = holds.ifEmpty { listOf(ButtonHold.Off) },
                    selected = hold,
                    label = { it.label },
                    tag = BAR_EDITOR_HOLD_TAG,
                    detail =
                        when {
                            holds.isEmpty() -> R.string.bar_editor_hold_none
                            hold == ButtonHold.Off -> R.string.bar_editor_hold_off
                            else -> null
                        },
                    enabled = holds.isNotEmpty(),
                ) { choice -> onChange { it.withButtonHold(button, choice) } }
            }
        }
    }
}

@Composable
private fun HintButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    directional: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = FetchTheme.colors
    val rtl = directional && LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        modifier =
            modifier
                .size(FetchTheme.spacing.touchTarget)
                .clip(FetchTheme.shapes.pillInner)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) colors.content else colors.contentMuted.copy(alpha = DISABLED_ALPHA),
            modifier = Modifier.graphicsLayer { if (rtl) scaleX = -1f },
        )
    }
}

/** Where the address is on the bar. It stays, and the buttons go around it. [outlined] where no field shows it. */
@Composable
private fun AddressBlock(outlined: Boolean) {
    val colors = FetchTheme.colors
    Row(
        Modifier
            .fillMaxSize()
            .then(
                if (outlined) Modifier.border(HAIRLINE, colors.border, FetchTheme.shapes.pillInner) else Modifier,
            ).padding(horizontal = FetchTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.bar_editor_address),
            style = FetchTheme.typography.bodySmall,
            color = colors.contentMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The tab count as the bar draws it, over the same tabs as the preview. */
@Composable
private fun TabCountIcon(tint: Color) {
    Box(
        Modifier.size(COUNT_SIZE).border(COUNT_STROKE, tint, FetchTheme.shapes.pillBadge).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(text = SAMPLE_TAB_COUNT.toString(), style = FetchTheme.typography.caption, color = tint)
    }
}

/** Scrolls the page while a button is held near one of its ends and going that way. */
@Composable
private fun ScrollWhileHeld(
    state: BarEditorState,
    scroll: ScrollState,
) {
    val density = LocalDensity.current
    val windowHeight = LocalWindowInfo.current.containerSize.height

    /** How hard the finger pulls at an end of the page, from -1 at its top to 1 at its bottom. */
    fun pull(): Float =
        with(density) {
            val y = state.finger?.y ?: return 0f
            val top = SCROLL_ZONE_TOP.toPx()
            val bottom = SCROLL_ZONE_BOTTOM.toPx()
            when {
                state.drift < -SCROLL_SLOP.toPx() -> -((top - y) / top).coerceIn(0f, 1f)
                state.drift > SCROLL_SLOP.toPx() -> ((y - (windowHeight - bottom)) / bottom).coerceIn(0f, 1f)
                else -> 0f
            }
        }
    // Which way, not only whether: it can turn about without a moment of neither.
    val pulls by remember(state, density, windowHeight) { derivedStateOf { sign(pull()) } }
    LaunchedEffect(state, scroll, pulls) {
        if (pulls == 0f) return@LaunchedEffect
        val speed = with(density) { SCROLL_SPEED.toPx() }
        var last = withFrameNanos { it }
        while (if (pulls > 0f) scroll.canScrollForward else scroll.canScrollBackward) {
            val now = withFrameNanos { it }
            scroll.scrollBy(pull() * speed * (now - last) / NANOS_PER_SECOND)
            last = now
        }
    }
}

/** How tall [count] lines of the style are, at the user's font size. */
@Composable
private fun TextStyle.lines(count: Int): Dp = with(LocalDensity.current) { lineHeight.toDp() * count }

internal const val BAR_EDITOR_TAG = "bar_editor"
internal const val BAR_EDITOR_COUNT_TAG = "bar_editor_count"
internal const val BAR_EDITOR_HINT_TAG = "bar_editor_hint"
internal const val BAR_EDITOR_EARLIER_TAG = "bar_editor_earlier"
internal const val BAR_EDITOR_LATER_TAG = "bar_editor_later"
internal const val BAR_EDITOR_REMOVE_TAG = "bar_editor_remove"
internal const val BAR_EDITOR_HOLD_TAG = "bar_editor_hold"
internal const val BAR_EDITOR_RESET_TAG = "bar_editor_reset"
internal const val BAR_EDITOR_PREVIEW_TAG = "bar_editor_preview"

internal fun barEditorTileTag(action: BarAction) = "bar_editor_tile_${action.id}"

internal fun barEditorTierTag(tier: LayoutTier) = "bar_editor_tier_${tier.name}"

internal fun barStyleTag(style: ExpandedBarStyle) = "bar_editor_style_${style.name}"

internal fun barStyleTag(style: CompactBarStyle) = "bar_editor_phone_style_${style.name}"

private val LAYOUT_NAMES = listOf(R.string.bar_editor_layout_one, R.string.bar_editor_layout_two)
private val HAIRLINE = 1.dp
private val ADDRESS_MIN = 112.dp
private val TRAY_CELL_MIN = 84.dp
private val COUNT_SIZE = 20.dp
private val COUNT_STROKE = 1.5.dp

private const val LIFT_SCALE = 0.12f
private val LIFT_SHADOW = 12.dp
private const val DISABLED_ALPHA = 0.5f

/** How long a bar that was let go waits for the repository before it falls back to the stored one. */
private const val WRITE_WAIT_MS = 1_000L

/** Near the top is the title's pill, and near the bottom the dock, which take their part of these. */
private val SCROLL_ZONE_TOP = 120.dp
private val SCROLL_ZONE_BOTTOM = 160.dp

/** What the dock takes of the screen's end, with a little air. */
private val CARD_CLEARANCE = 112.dp
private val SCROLL_SLOP = 24.dp
private val SCROLL_SPEED = 720.dp
private const val NANOS_PER_SECOND = 1_000_000_000f
