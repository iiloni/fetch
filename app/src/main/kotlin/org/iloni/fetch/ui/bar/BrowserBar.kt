package org.iloni.fetch.ui.bar

import android.content.ClipboardManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.icons.FetchIcons

/** What the bar shows about the page under it. */
@Immutable
data class PageChrome(
    val label: AddressLabel = AddressLabel.Empty,
    /** Shown as a lock (secure) or an open lock; nothing for pages that are not on the web. */
    val security: PageSecurity = PageSecurity.None,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    /** The title for the tab strip; the host or "New tab" when the page has none. */
    val tabTitle: String = "",
)

/** A tab as the Expanded tier's strip shows it. */
@Immutable
data class TabStripItem(
    val id: String,
    /** The page's title or host; empty for a new tab. */
    val title: String,
    val isActive: Boolean,
)

enum class PageSecurity { None, Secure, NotSecure }

/** What the Find in page pill shows: the query as typed and the page's answer to it. */
@Immutable
data class FindChrome(
    val query: TextFieldValue = TextFieldValue(),
    /** The selected match, from 1; 0 when there is none. */
    val currentMatch: Int = 0,
    val totalMatches: Int = 0,
    /** The page has not answered the query yet; the counts are the last answer's. */
    val searching: Boolean = false,
)

/** Callbacks from the bar; the screen decides what each does. */
@Immutable
data class BarActions(
    val onStartEditing: () -> Unit = {},
    val onEditorChange: (TextFieldValue) -> Unit = {},
    val onSubmit: () -> Unit = {},
    val onExpand: () -> Unit = {},
    val onTabs: () -> Unit = {},
    val onNewTab: () -> Unit = {},
    val onSelectTab: (String) -> Unit = {},
    val onMenu: () -> Unit = {},
    /** A swipe on the pill moved [delta] tabs: 1 for the next, -1 for the previous. */
    val onSwipeToTab: (delta: Int) -> Unit = {},
    /** A swipe up on the pill: the tab switcher. */
    val onSwipeUp: () -> Unit = {},
    val onFindQueryChange: (TextFieldValue) -> Unit = {},
    val onFindNext: () -> Unit = {},
    val onFindPrevious: () -> Unit = {},
    val onFindClose: () -> Unit = {},
)

/**
 * The bar in either tier (spec: The bar, Responsive tiers). One glass pill morphs between
 * Browsing, the collapsed mini-pill, Editing and Find in page on the bar spring; in the
 * Expanded tier it is the detached URL pill on the [side] of the row, and the tab strip fills
 * the rest.
 *
 * [tabCount] is the open tabs of the set showing; [isPrivate] marks the private set on the
 * count and the strip. [tabs] fill the Expanded tier's strip. In the Compact tier the browsing
 * and collapsed pill take swipes: sideways to the tab before or after the active one, where
 * [hasPreviousTab] and [hasNextTab] say there is one, and up to the tab switcher. [find] is
 * what the Find in page pill shows.
 *
 * [hidden] takes the whole bar off screen regardless of state, e.g. while the page has the
 * keyboard or is in fullscreen.
 */
@Composable
fun BrowserBar(
    tier: LayoutTier,
    mode: BarMode,
    strategy: CollapseStrategy,
    side: UrlPillSide,
    page: PageChrome,
    editor: TextFieldValue,
    actions: BarActions,
    modifier: Modifier = Modifier,
    tabCount: Int = 1,
    isPrivate: Boolean = false,
    tabs: List<TabStripItem> = emptyList(),
    hidden: Boolean = false,
    find: FindChrome = FindChrome(),
    hasPreviousTab: Boolean = false,
    hasNextTab: Boolean = false,
) {
    val spacing = FetchTheme.spacing
    val motion = FetchTheme.motion
    val placement = pillPlacement(tier, mode, strategy, side)
    val offScreen = placement.hidden || hidden
    val bias by animateFloatAsState(placement.bias, motion.bar(), label = "pillBias")
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val hideOffset by animateDpAsState(
        if (offScreen) spacing.pillHeight + spacing.pillMargin * 2 + bottomInset else 0.dp,
        motion.pane(),
        label = "pillHide",
    )
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = spacing.gutter, vertical = spacing.pillMargin),
    ) {
        val expanded = tier == LayoutTier.Expanded
        val urlPillWidth = (maxWidth * URL_PILL_FRACTION).coerceIn(URL_PILL_MIN, URL_PILL_MAX).coerceAtMost(maxWidth)
        val editorWidth = minOf(maxWidth, EDITOR_MAX)
        if (expanded) {
            AnimatedVisibility(
                visible = mode == BarMode.Browsing && !offScreen,
                modifier =
                    Modifier
                        .align(
                            if (side ==
                                UrlPillSide.Right
                            ) {
                                AbsoluteAlignment.BottomLeft
                            } else {
                                AbsoluteAlignment.BottomRight
                            },
                        ).width((maxWidth - urlPillWidth - spacing.md).coerceAtLeast(0.dp)),
                enter = fadeIn(motion.quick()) + slideInVertically(motion.bar()) { it / 2 },
                exit = fadeOut(motion.quick()) + slideOutVertically(motion.bar()) { it / 2 },
            ) {
                TabStrip(
                    tabs = tabs.ifEmpty { listOf(TabStripItem(id = "", title = page.tabTitle, isActive = true)) },
                    isPrivate = isPrivate,
                    onSelect = actions.onSelectTab,
                    onNewTab = actions.onNewTab,
                )
            }
        }

        val content =
            when {
                mode == BarMode.Editing -> PillContent.Editing
                mode == BarMode.FindInPage -> PillContent.Find
                placement.mini -> PillContent.Mini
                else -> PillContent.Full
            }
        val glass = FetchTheme.glass
        val shape = FetchTheme.shapes.pill
        val expandLabel = stringResource(R.string.bar_expand)
        // Sideways swipes are the Compact tier's; the Expanded tier switches tabs in its strip.
        val swipes =
            rememberPillSwipeState(hasPreviousTab, hasNextTab, sideways = !expanded) { swipe ->
                when (swipe) {
                    PillSwipe.NextTab -> actions.onSwipeToTab(1)
                    PillSwipe.PreviousTab -> actions.onSwipeToTab(-1)
                    PillSwipe.TabSwitcher -> actions.onSwipeUp()
                    PillSwipe.None -> Unit
                }
            }
        val swipeable = !offScreen && (content == PillContent.Full || content == PillContent.Mini)
        // The swipes reached without the gesture, on the element TalkBack focuses.
        val tabActions = tabSwipeActions(enabled = swipeable && !expanded, hasPreviousTab, hasNextTab, actions)
        Box(
            modifier =
                Modifier
                    .align(BiasAbsoluteAlignment(bias, 1f))
                    .offset { IntOffset(0, hideOffset.roundToPx()) }
                    // Before the drag's translation, so the finger is measured on a still element.
                    .pillSwipes(swipes, enabled = swipeable)
                    .graphicsLayer {
                        translationX = swipes.offsetX
                        translationY = swipes.offsetY
                    }
                    // The mini-pill is drawn smaller than a touch target; its tap area is not.
                    .heightIn(min = spacing.touchTarget)
                    .then(
                        if (content == PillContent.Mini) {
                            Modifier
                                .clickable(
                                    onClickLabel = expandLabel,
                                    role = Role.Button,
                                    onClick = actions.onExpand,
                                ).semantics { customActions = tabActions }
                        } else {
                            Modifier
                        },
                    ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            AnimatedContent(
                targetState = content,
                modifier =
                    Modifier
                        .then(
                            // Editing and Find show muted text (a placeholder, no matches),
                            // which thin glass only carries over Fetch's own background (ADR 0002).
                            if (content == PillContent.Editing || content == PillContent.Find) {
                                Modifier.fetchGlassThick(glass, shape)
                            } else {
                                Modifier.fetchGlass(glass, shape)
                            },
                        ).testTag(BAR_TAG),
                transitionSpec = {
                    (fadeIn(motion.quick()) togetherWith fadeOut(motion.quick()))
                        .using(SizeTransform(clip = true) { _, _ -> motion.bar() })
                },
                contentAlignment = Alignment.Center,
                label = "pill",
            ) { target ->
                val width =
                    when {
                        !expanded -> Modifier.widthIn(max = COMPACT_PILL_MAX).fillMaxWidth()
                        target == PillContent.Editing || target == PillContent.Find -> Modifier.width(editorWidth)
                        else -> Modifier.width(urlPillWidth)
                    }
                when (target) {
                    PillContent.Full -> {
                        BrowsingPill(page, tabCount.takeUnless { expanded }, isPrivate, actions, tabActions, width)
                    }

                    PillContent.Mini -> {
                        MiniPill(page)
                    }

                    PillContent.Editing -> {
                        EditingPill(editor, actions, width)
                    }

                    PillContent.Find -> {
                        FindPill(find, actions, width)
                    }
                }
            }
        }
    }
}

private enum class PillContent { Full, Mini, Editing, Find }

/** "Next tab" and "Previous tab" for assistive technology, where there is such a tab. */
@Composable
private fun tabSwipeActions(
    enabled: Boolean,
    hasPrevious: Boolean,
    hasNext: Boolean,
    actions: BarActions,
): List<CustomAccessibilityAction> {
    if (!enabled) return emptyList()
    val next = stringResource(R.string.bar_next_tab)
    val previous = stringResource(R.string.bar_previous_tab)
    return buildList {
        if (hasNext) {
            add(
                CustomAccessibilityAction(next) {
                    actions.onSwipeToTab(1)
                    true
                },
            )
        }
        if (hasPrevious) {
            add(
                CustomAccessibilityAction(previous) {
                    actions.onSwipeToTab(-1)
                    true
                },
            )
        }
    }
}

private const val URL_PILL_FRACTION = 0.4f
private val URL_PILL_MIN = 320.dp
private val URL_PILL_MAX = 440.dp
private val COMPACT_PILL_MAX = 560.dp
private val EDITOR_MAX = 640.dp
private val MINI_PILL_HEIGHT = 36.dp

@Composable
private fun BrowsingPill(
    page: PageChrome,
    /** Null in the Expanded tier, whose tab strip shows the tabs. */
    tabCount: Int?,
    isPrivate: Boolean,
    actions: BarActions,
    tabActions: List<CustomAccessibilityAction>,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    Box(modifier.height(spacing.pillHeight)) {
        Row(
            modifier = Modifier.fillMaxSize().padding(spacing.pillInset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AddressButton(
                page,
                actions.onStartEditing,
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .semantics { customActions = tabActions },
            )
            if (tabCount != null) TabCountButton(tabCount, isPrivate, actions.onTabs)
            PillIconButton(
                icon = FetchIcons.More,
                label = stringResource(R.string.bar_menu),
                onClick = actions.onMenu,
                modifier = Modifier.testTag(MENU_BUTTON_TAG),
            )
        }
        LoadProgress(page, Modifier.align(Alignment.BottomStart))
    }
}

@Composable
private fun AddressButton(
    page: PageChrome,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    Row(
        modifier =
            modifier
                .clip(FetchTheme.shapes.pillInner)
                .clickable(
                    onClickLabel = stringResource(R.string.bar_edit_address),
                    role = Role.Button,
                    onClick = onClick,
                ).padding(horizontal = FetchTheme.spacing.md)
                .testTag(ADDRESS_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FetchTheme.spacing.sm),
    ) {
        PageGlyph(page, Modifier.size(18.dp))
        val label = page.label
        if (label == AddressLabel.Empty) {
            // Muted text on thin glass is legible over Fetch's own background, the only thing
            // behind the placeholder: it shows on the new tab page, never over a web page.
            Text(
                text = stringResource(R.string.address_placeholder),
                style = FetchTheme.typography.address,
                color = colors.contentMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Text(
                text = label.text(),
                style = FetchTheme.typography.address,
                color = colors.content,
                maxLines = 1,
                overflow = label.overflow,
            )
        }
    }
}

@Composable
private fun MiniPill(
    page: PageChrome,
    modifier: Modifier = Modifier,
) {
    Box(modifier.height(MINI_PILL_HEIGHT).widthIn(min = 96.dp, max = 240.dp)) {
        Row(
            modifier = Modifier.fillMaxHeight().padding(horizontal = 14.dp).testTag(MINI_PILL_TAG),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PageGlyph(page, Modifier.size(14.dp))
            val label = page.label
            Text(
                text = if (label == AddressLabel.Empty) stringResource(R.string.tab_untitled) else label.text(),
                style = FetchTheme.typography.label,
                color = FetchTheme.colors.content,
                maxLines = 1,
                overflow = label.overflow,
            )
        }
        LoadProgress(page, Modifier.align(Alignment.BottomStart))
    }
}

@Composable
private fun EditingPill(
    value: TextFieldValue,
    actions: BarActions,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focusRequester) {
        focusRequester.requestFocus()
        keyboard?.show()
    }
    val context = LocalContext.current
    val clipboard: ClipboardManager? = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    // Only the clip's description is read here, which never shows the system's paste notice.
    val canPaste =
        value.text.isEmpty() &&
            clipboard?.primaryClipDescription?.hasMimeType("text/*") == true
    val addressLabel = stringResource(R.string.address_field)
    Row(
        modifier = modifier.height(spacing.pillHeight).padding(spacing.pillInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = FetchIcons.Search,
            contentDescription = null,
            tint = colors.content,
            modifier = Modifier.padding(start = spacing.md).size(20.dp),
        )
        BasicTextField(
            value = value,
            onValueChange = actions.onEditorChange,
            modifier =
                Modifier
                    .weight(1f)
                    .padding(horizontal = spacing.md)
                    .focusRequester(focusRequester)
                    .semantics { contentDescription = addressLabel }
                    .testTag(ADDRESS_FIELD_TAG),
            textStyle = FetchTheme.typography.addressInput.copy(color = colors.content),
            keyboardOptions =
                KeyboardOptions(
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
            keyboardActions = KeyboardActions(onGo = { actions.onSubmit() }),
            singleLine = true,
            cursorBrush = SolidColor(colors.accent),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.text.isEmpty()) {
                        Text(
                            text = stringResource(R.string.address_placeholder),
                            style = FetchTheme.typography.addressInput,
                            color = colors.contentMuted,
                            maxLines = 1,
                        )
                    }
                    field()
                }
            },
        )
        when {
            value.text.isNotEmpty() -> {
                PillIconButton(
                    icon = FetchIcons.Close,
                    label = stringResource(R.string.address_clear),
                    onClick = { actions.onEditorChange(TextFieldValue()) },
                )
                GoButton(actions.onSubmit)
            }

            canPaste -> {
                PillIconButton(
                    icon = FetchIcons.Paste,
                    label = stringResource(R.string.address_paste),
                    onClick = {
                        val text =
                            clipboard.primaryClip
                                ?.takeIf { it.itemCount > 0 }
                                ?.getItemAt(0)
                                ?.coerceToText(context)
                                ?.toString()
                                ?.trim()
                                .orEmpty()
                        actions.onEditorChange(TextFieldValue(text, TextRange(text.length)))
                    },
                )
            }
        }
    }
}

/**
 * Find in page (spec: The bar): the query, the match count and previous / next, in place of
 * the address. The page is searched as the query is typed; the keyboard's action moves on.
 */
@Composable
private fun FindPill(
    find: FindChrome,
    actions: BarActions,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focusRequester) {
        focusRequester.requestFocus()
        keyboard?.show()
    }
    val fieldLabel = stringResource(R.string.find_field)
    val hasQuery = find.query.text.isNotEmpty()
    // Stepping waits for the page's answer: the counts until then describe another query.
    val hasMatches = find.totalMatches > 0 && !find.searching
    Row(
        modifier = modifier.height(spacing.pillHeight).padding(spacing.pillInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = find.query,
            onValueChange = actions.onFindQueryChange,
            modifier =
                Modifier
                    .weight(1f)
                    .padding(horizontal = spacing.md)
                    .focusRequester(focusRequester)
                    .semantics { contentDescription = fieldLabel }
                    .testTag(FIND_FIELD_TAG),
            textStyle = FetchTheme.typography.addressInput.copy(color = colors.content),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { actions.onFindNext() }),
            singleLine = true,
            cursorBrush = SolidColor(colors.accent),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (!hasQuery) {
                        Text(
                            text = stringResource(R.string.find_placeholder),
                            style = FetchTheme.typography.addressInput,
                            color = colors.contentMuted,
                            maxLines = 1,
                        )
                    }
                    field()
                }
            },
        )
        if (hasQuery) {
            val count =
                if (find.totalMatches > 0) {
                    stringResource(R.string.find_matches, find.currentMatch, find.totalMatches)
                } else {
                    stringResource(R.string.find_no_matches)
                }
            Text(
                text = stringResource(R.string.find_count, find.currentMatch, find.totalMatches),
                style = FetchTheme.typography.label,
                // Muted while there is nothing to step to, including while the page searches.
                color = if (hasMatches) colors.content else colors.contentMuted,
                maxLines = 1,
                modifier =
                    Modifier
                        .padding(end = spacing.xs)
                        .semantics {
                            contentDescription = count
                            // Announced once the page answers, never a count left from another query.
                            if (!find.searching) liveRegion = LiveRegionMode.Polite
                        }.testTag(FIND_COUNT_TAG),
            )
        }
        PillIconButton(
            icon = FetchIcons.ChevronUp,
            label = stringResource(R.string.find_previous),
            onClick = actions.onFindPrevious,
            enabled = hasMatches,
            modifier = Modifier.testTag(FIND_PREVIOUS_TAG),
        )
        PillIconButton(
            icon = FetchIcons.ChevronDown,
            label = stringResource(R.string.find_next),
            onClick = actions.onFindNext,
            enabled = hasMatches,
            modifier = Modifier.testTag(FIND_NEXT_TAG),
        )
        PillIconButton(
            icon = FetchIcons.Close,
            label = stringResource(R.string.find_close),
            onClick = actions.onFindClose,
            modifier = Modifier.testTag(FIND_CLOSE_TAG),
        )
    }
}

@Composable
private fun GoButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    Box(
        modifier =
            modifier
                .size(FetchTheme.spacing.touchTarget)
                .clip(FetchTheme.shapes.pillInner)
                .background(colors.accent)
                .clickable(onClickLabel = null, role = Role.Button, onClick = onClick)
                .testTag(GO_BUTTON_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = FetchIcons.ArrowForward,
            contentDescription = stringResource(R.string.address_go),
            tint = colors.onAccent,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** The open tabs; in private mode a filled iris badge, so the mode is never missed. */
@Composable
private fun TabCountButton(
    count: Int,
    isPrivate: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val label =
        if (isPrivate) {
            pluralStringResource(R.plurals.bar_private_tab_count, count, count)
        } else {
            pluralStringResource(R.plurals.bar_tab_count, count, count)
        }
    Box(
        modifier =
            modifier
                .size(FetchTheme.spacing.touchTarget)
                .clip(FetchTheme.shapes.pillInner)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label }
                .testTag(TAB_COUNT_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .size(22.dp)
                    .then(
                        if (isPrivate) {
                            Modifier
                                .clip(FetchTheme.shapes.control)
                                .background(colors.privateAccent)
                                .testTag(PRIVATE_INDICATOR_TAG)
                        } else {
                            Modifier.border(1.75.dp, colors.content, FetchTheme.shapes.control)
                        },
                    ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = count.toString(),
                style = FetchTheme.typography.caption,
                color = if (isPrivate) colors.onPrivateAccent else colors.content,
            )
        }
    }
}

@Composable
internal fun PillIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        modifier =
            modifier
                .size(FetchTheme.spacing.touchTarget)
                .clip(FetchTheme.shapes.pillInner)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                // Inactive controls dim; WCAG exempts them from the contrast minimums.
                .alpha(if (enabled) 1f else DISABLED_ALPHA),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = FetchTheme.colors.content,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun PageGlyph(
    page: PageChrome,
    modifier: Modifier = Modifier,
) {
    val (icon, label) =
        when {
            page.label is AddressLabel.Search -> FetchIcons.Search to null
            page.security == PageSecurity.Secure -> FetchIcons.Lock to stringResource(R.string.bar_secure)
            page.security == PageSecurity.NotSecure -> FetchIcons.LockOpen to stringResource(R.string.bar_not_secure)
            page.label == AddressLabel.Empty -> FetchIcons.Search to null
            else -> return
        }
    Icon(imageVector = icon, contentDescription = label, tint = FetchTheme.colors.content, modifier = modifier)
}

/** A hairline of progress along the pill's bottom edge, clipped by its curve. */
@Composable
private fun LoadProgress(
    page: PageChrome,
    modifier: Modifier = Modifier,
) {
    val motion = FetchTheme.motion
    // A load shows a sliver at once, so a slow first byte still reads as progress.
    val fraction by animateFloatAsState(
        if (page.isLoading) page.progress.coerceAtLeast(MIN_VISIBLE_PROGRESS) / 100f else 1f,
        motion.quick(),
        label = "progress",
    )
    val alpha by animateFloatAsState(if (page.isLoading) 1f else 0f, motion.quick(), label = "progressAlpha")
    if (!page.isLoading && alpha == 0f) return
    Box(
        modifier =
            modifier
                .fillMaxWidth(fraction)
                .height(PROGRESS_HEIGHT)
                .alpha(alpha)
                .background(FetchTheme.colors.accent)
                .then(
                    if (page.isLoading) {
                        Modifier
                            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(page.progress / 100f, 0f..1f) }
                            .testTag(PROGRESS_TAG)
                    } else {
                        Modifier
                    },
                ),
    )
}

private const val MIN_VISIBLE_PROGRESS = 5
private const val DISABLED_ALPHA = 0.45f
private val PROGRESS_HEIGHT: Dp = 2.dp

/**
 * The Expanded tier's tab strip: the open tabs of the set showing, the active one raised,
 * scrolled to keep it in view, and the new tab control. A private set starts with the
 * private badge.
 */
@Composable
private fun TabStrip(
    tabs: List<TabStripItem>,
    isPrivate: Boolean,
    onSelect: (String) -> Unit,
    onNewTab: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val list = rememberLazyListState()
    val activeIndex = tabs.indexOfFirst { it.isActive }
    LaunchedEffect(activeIndex, tabs.size) {
        if (activeIndex >= 0) list.animateScrollToItem(activeIndex)
    }
    Row(
        modifier =
            modifier
                .height(spacing.pillHeight)
                .fetchGlass(FetchTheme.glass, FetchTheme.shapes.pill)
                .testTag(TAB_STRIP_TAG)
                .padding(spacing.pillInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isPrivate) {
            val label = stringResource(R.string.tabs_private_title)
            Box(
                modifier =
                    Modifier
                        .padding(horizontal = spacing.xs)
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(colors.privateAccent)
                        .semantics { contentDescription = label }
                        .testTag(PRIVATE_INDICATOR_TAG),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = FetchIcons.Private,
                    contentDescription = null,
                    tint = colors.onPrivateAccent,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        LazyRow(
            state = list,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(tabs, key = { index, tab -> tab.id.ifEmpty { "tab$index" } }) { _, tab ->
                TabChip(tab, isPrivate, onSelect)
            }
        }
        PillIconButton(icon = FetchIcons.Plus, label = stringResource(R.string.tab_new), onClick = onNewTab)
    }
}

@Composable
private fun TabChip(
    tab: TabStripItem,
    isPrivate: Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val shape = FetchTheme.shapes.pillInner
    val title = tab.title.ifEmpty { stringResource(R.string.tab_untitled) }
    Row(
        modifier =
            modifier
                .widthIn(min = 96.dp, max = 240.dp)
                .fillMaxHeight()
                .clip(shape)
                .then(
                    if (tab.isActive) {
                        // Nearly opaque, so the title keeps full contrast over any page.
                        Modifier
                            .background(colors.glassFallbackTint)
                            .border(1.dp, colors.glassBorder, shape)
                    } else {
                        Modifier
                    },
                ).clickable(role = Role.Tab) { onSelect(tab.id) }
                .padding(horizontal = 14.dp)
                .semantics { selected = tab.isActive }
                .testTag(TAB_CHIP_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (tab.isActive) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (isPrivate) colors.privateAccent else colors.accent),
            )
        }
        Text(
            text = title,
            style = FetchTheme.typography.tabTitle,
            color = colors.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A host too long for the pill loses its start, never its end: the end names who owns the
 * site, so `login.bank.example.evil.test` cannot show as `login.bank.example…`.
 */
private val AddressLabel.overflow: TextOverflow
    get() = if (this is AddressLabel.Host) TextOverflow.StartEllipsis else TextOverflow.Ellipsis

private fun AddressLabel.text(): String =
    when (this) {
        AddressLabel.Empty -> ""
        is AddressLabel.Host -> host
        is AddressLabel.Search -> query
        is AddressLabel.Raw -> text
    }

const val BAR_TAG = "bar"
const val ADDRESS_TAG = "bar_address"
const val MINI_PILL_TAG = "bar_mini"
const val ADDRESS_FIELD_TAG = "address_field"
const val GO_BUTTON_TAG = "address_go"
const val TAB_COUNT_TAG = "bar_tabs"
const val MENU_BUTTON_TAG = "bar_menu"
const val PROGRESS_TAG = "bar_progress"
const val TAB_STRIP_TAG = "tab_strip"
const val TAB_CHIP_TAG = "tab_chip"
const val PRIVATE_INDICATOR_TAG = "private_indicator"
const val FIND_FIELD_TAG = "find_field"
const val FIND_COUNT_TAG = "find_count"
const val FIND_PREVIOUS_TAG = "find_previous"
const val FIND_NEXT_TAG = "find_next"
const val FIND_CLOSE_TAG = "find_close"
