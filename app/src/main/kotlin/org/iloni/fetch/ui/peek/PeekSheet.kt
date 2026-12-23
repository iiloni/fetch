package org.iloni.fetch.ui.peek

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.browser.LinkPeek
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.animateFractionAsState
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.EngineSurface
import org.iloni.fetch.core.engine.RenderBackend
import org.iloni.fetch.ui.BackPreviewSurface
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.bar.PillIconButton
import org.iloni.fetch.ui.bar.webHost
import org.iloni.fetch.ui.browser.collectState
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.drawSheetBack
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.displayUrl
import org.iloni.fetch.ui.rememberBackPreview

internal class PeekActions(
    val onClose: () -> Unit,
    /** Keeps the page as a tab. */
    val onPromote: () -> Unit,
    /** Keeps it as a tab beside the page it is over; null outside the Expanded tier. */
    val onSplit: (() -> Unit)?,
)

/**
 * A link's page in a thick glass sheet over the page it is in (spec: Link peek). The page is live: it
 * scrolls, and its links open in the sheet. Close, a tap outside, Back, a swipe down on the header or a
 * pull on a page at its top leaves nothing in the tabs or history; the buttons along the bottom keep the page, as it
 * is, in a tab. A Back gesture draws the sheet back first, and is left to others while [takesBack] is off.
 */
@Composable
internal fun PeekSheet(
    peek: LinkPeek?,
    actions: PeekActions,
    modifier: Modifier = Modifier,
    backend: RenderBackend = RenderBackend.Default,
    takesBack: Boolean = true,
) {
    val motion = FetchTheme.motion
    val spacing = FetchTheme.spacing
    val haptics = FetchTheme.haptics
    // The peek that was open, so the sheet keeps its header while it leaves.
    var last by remember { mutableStateOf(peek) }
    if (peek != null && last !== peek) last = peek
    LaunchedEffect(peek) { if (peek != null) haptics.sheetOpen() }
    val back = rememberBackPreview()
    BackStepHandler(BackStep(back, actions.onClose).takeIf { peek != null && takesBack })
    Box(modifier.fillMaxSize()) {
        if (peek != null) DismissScrim(actions.onClose, Modifier.testTag(PEEK_SCRIM_TAG))
        AnimatedVisibility(
            visible = peek != null,
            modifier = Modifier.fillMaxSize(),
            enter =
                fadeIn(motion.quick()) +
                    if (motion.reducedMotion) fadeIn() else slideInVertically(motion.sheet()) { it / 3 },
            exit =
                fadeOut(motion.quick()) +
                    if (motion.reducedMotion) fadeOut() else slideOutVertically(motion.sheet()) { it / 3 },
        ) {
            val shown = last ?: return@AnimatedVisibility
            BackPreviewSurface(back, open = peek != null)
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { drawSheetBack(back, motion) }
                    .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))
                    .padding(horizontal = spacing.sm, vertical = spacing.pillMargin),
                contentAlignment = Alignment.BottomCenter,
            ) {
                key(shown) { PeekContent(shown, isOpen = peek === shown, actions, backend) }
            }
        }
    }
}

@Composable
private fun PeekContent(
    peek: LinkPeek,
    isOpen: Boolean,
    actions: PeekActions,
    backend: RenderBackend,
) {
    val motion = FetchTheme.motion
    val spacing = FetchTheme.spacing
    val page by peek.session.collectState()
    val title = stringResource(R.string.peek_title)
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    val dismissAt = with(LocalDensity.current) { DISMISS_DISTANCE.toPx() }
    val fling = with(LocalDensity.current) { DISMISS_VELOCITY.toPx() }

    fun drag(to: Float) {
        scope.launch { offset.snapTo(to.coerceAtLeast(0f)) }
    }

    fun letGo(velocity: Float) {
        if (offset.value > dismissAt || velocity > fling) {
            actions.onClose()
        } else {
            scope.launch { offset.animateTo(0f, motion.sheet()) }
        }
    }
    // Followed by the finger itself: the animated offset is a frame behind.
    var dragged by remember { mutableFloatStateOf(0f) }
    Column(
        Modifier
            .graphicsLayer { translationY = offset.value }
            .widthIn(max = SHEET_MAX_WIDTH)
            .fillMaxWidth()
            .fillMaxHeight(SHEET_HEIGHT_FRACTION)
            .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.sheet)
            .consumeTaps()
            .testTag(PEEK_SHEET_TAG)
            .then(if (isOpen) Modifier.semantics { paneTitle = title } else Modifier.clearAndSetSemantics {}),
    ) {
        PeekHeader(
            peek = peek,
            page = page,
            onClose = actions.onClose,
            modifier =
                Modifier.draggable(
                    state =
                        rememberDraggableState { delta ->
                            dragged += delta
                            drag(dragged)
                        },
                    orientation = Orientation.Vertical,
                    enabled = isOpen,
                    onDragStarted = { dragged = offset.value },
                    onDragStopped = { velocity -> letGo(velocity) },
                ),
        )
        PeekProgress(page)
        val ground = if (peek.isPrivate) FetchTheme.colors.privateSurface else FetchTheme.colors.background
        Box(Modifier.weight(1f).fillMaxWidth().background(ground)) {
            // Once it is let go, its page is a tab's, or closed.
            if (isOpen) {
                EngineSurface(
                    session = peek.session,
                    modifier = Modifier.fillMaxSize(),
                    backend = backend,
                    onPull = { pull ->
                        drag(pull.down * PULL_SHARE)
                        false
                    },
                    onPullEnd = { released -> if (released) letGo(0f) else drag(0f) },
                )
            }
            // The engine's blank colors never show: Fetch's own ground does until the page has painted.
            val cover = animateFloatAsState(if (page.hasPainted) 0f else 1f, motion.quick(), label = "peekCover")
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = cover.value }.background(ground))
        }
        Row(
            Modifier.fillMaxWidth().padding(spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            actions.onSplit?.let { onSplit ->
                PeekButton(
                    label = stringResource(R.string.peek_split),
                    icon = FetchIcons.SplitView,
                    onClick = onSplit,
                    enabled = isOpen,
                    modifier = Modifier.weight(1f).testTag(PEEK_SPLIT_TAG),
                )
            }
            PeekButton(
                label = stringResource(R.string.peek_promote),
                icon = FetchIcons.Plus,
                onClick = actions.onPromote,
                enabled = isOpen,
                isPrimary = true,
                isPrivate = peek.isPrivate,
                modifier = Modifier.weight(1f).testTag(PEEK_PROMOTE_TAG),
            )
        }
    }
}

/** Where the preview is: its site, read from the address alone, over the page's title. */
@Composable
private fun PeekHeader(
    peek: LinkPeek,
    page: EngineSessionState,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val url = page.url.takeUnless { page.isBlank } ?: peek.url
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .padding(top = spacing.sm)
                .size(HANDLE_WIDTH, HANDLE_HEIGHT)
                .background(colors.contentMuted, FetchTheme.shapes.pill),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            // As wide as the close button, so the address stands in the middle.
            Box(Modifier.size(spacing.touchTarget), contentAlignment = Alignment.Center) {
                if (peek.isPrivate) {
                    Icon(
                        FetchIcons.Private,
                        contentDescription = stringResource(R.string.tabs_segment_private),
                        tint = colors.privateAccent,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    if (!page.isBlank) {
                        Icon(
                            imageVector = if (page.isSecure) FetchIcons.Lock else FetchIcons.LockOpen,
                            contentDescription =
                                stringResource(if (page.isSecure) R.string.bar_secure else R.string.bar_not_secure),
                            tint = colors.content,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text(
                        text = webHost(url)?.removePrefix("www.") ?: displayUrl(url),
                        style = FetchTheme.typography.label,
                        color = colors.content,
                        maxLines = 1,
                        overflow = TextOverflow.StartEllipsis,
                        modifier = Modifier.testTag(PEEK_HOST_TAG),
                    )
                }
                if (page.title.isNotBlank()) {
                    Text(
                        text = page.title,
                        style = FetchTheme.typography.caption,
                        color = colors.contentMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            PillIconButton(
                icon = FetchIcons.Close,
                label = stringResource(R.string.peek_close),
                onClick = onClose,
                shape = FetchTheme.shapes.control,
                modifier = Modifier.testTag(PEEK_CLOSE_TAG),
            )
        }
    }
}

/** A hairline under the header; it keeps its room, so the page does not move as a load ends. */
@Composable
private fun PeekProgress(page: EngineSessionState) {
    val motion = FetchTheme.motion
    val label = stringResource(R.string.peek_loading)
    val fraction by animateFractionAsState(
        if (page.isLoading) page.progress.coerceAtLeast(MIN_PROGRESS) / 100f else 1f,
        motion.quick,
        label = "peekProgress",
    )
    val opacity = animateFloatAsState(if (page.isLoading) 1f else 0f, motion.quick(), label = "peekProgressAlpha")
    Box(Modifier.fillMaxWidth().height(PROGRESS_HEIGHT)) {
        Box(
            Modifier
                .fillMaxWidth(fraction)
                .fillMaxHeight()
                .graphicsLayer { alpha = opacity.value }
                .background(FetchTheme.colors.accent)
                .then(
                    if (page.isLoading) {
                        Modifier
                            .semantics {
                                contentDescription = label
                                progressBarRangeInfo = ProgressBarRangeInfo(page.progress / 100f, 0f..1f)
                            }.testTag(PEEK_PROGRESS_TAG)
                    } else {
                        Modifier
                    },
                ),
        )
    }
}

@Composable
private fun PeekButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    isPrimary: Boolean = false,
    isPrivate: Boolean = false,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val fill =
        when {
            !isPrimary -> colors.glassFallbackTint
            isPrivate -> colors.privateAccent
            else -> colors.accent
        }
    val ink =
        when {
            !isPrimary -> colors.content
            isPrivate -> colors.onPrivateAccent
            else -> colors.onAccent
        }
    Row(
        modifier
            .heightIn(min = spacing.touchTarget)
            .clip(FetchTheme.shapes.control)
            .background(fill)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = spacing.md, vertical = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm, Alignment.CenterHorizontally),
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
        Text(
            text = label,
            style = FetchTheme.typography.label,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val SHEET_MAX_WIDTH = 720.dp
private const val SHEET_HEIGHT_FRACTION = 0.82f
private val HANDLE_WIDTH = 36.dp
private val HANDLE_HEIGHT = 4.dp
private val PROGRESS_HEIGHT = 2.dp
private const val MIN_PROGRESS = 8

/** How far down the sheet has to be let go to close, or how fast (per second). */
private val DISMISS_DISTANCE = 96.dp
private val DISMISS_VELOCITY = 900.dp

/** The sheet gives way to a pull on its page a little slower than the finger. */
private const val PULL_SHARE = 0.7f

const val PEEK_SHEET_TAG = "peek_sheet"
const val PEEK_SCRIM_TAG = "peek_scrim"
const val PEEK_HOST_TAG = "peek_host"
const val PEEK_CLOSE_TAG = "peek_close"
const val PEEK_PROMOTE_TAG = "peek_promote"
const val PEEK_SPLIT_TAG = "peek_split"
const val PEEK_PROGRESS_TAG = "peek_progress"
