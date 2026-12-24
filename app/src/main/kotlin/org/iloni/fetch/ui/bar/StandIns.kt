package org.iloni.fetch.ui.bar

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.HoldTooltipState
import org.iloni.fetch.ui.icons.FetchIcons

/**
 * The media playing, as a button before the address: in the accent while it plays, plain while it is
 * paused. A tap opens its controls, whose own first button lands under the same finger. Nothing on it
 * moves, however long a page plays.
 */
@Composable
internal fun MediaButton(
    media: MediaChrome,
    actions: MediaActions,
    isPrivate: Boolean,
    enabled: Boolean,
    tooltips: HoldTooltipState?,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val accent = if (isPrivate) colors.privateAccent else colors.accent
    val state = stringResource(if (media.isPlaying) R.string.bar_media_playing else R.string.bar_media_paused)
    val toggle = stringResource(if (media.isPlaying) R.string.media_pause else R.string.media_play)
    PillIconButton(
        icon = FetchIcons.Playing,
        label = stringResource(R.string.bar_media),
        onClick = { if (enabled) actions.onOpen() },
        tint = if (media.isPlaying) accent else colors.content,
        tooltips = tooltips,
        modifier =
            modifier
                .semantics {
                    stateDescription = state
                    customActions = if (media.canToggle) listOf(action(toggle, actions.onToggle)) else emptyList()
                }.testTag(MEDIA_BUTTON_TAG),
    )
}

/** Play or pause, what is playing, which a tap shows the tab of, and stop, which ends it. */
@Composable
internal fun MediaStandIn(
    media: MediaChrome,
    actions: MediaActions,
    tooltips: HoldTooltipState?,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val onClose = { if (enabled) actions.onClose() }
    val close = stringResource(R.string.bar_media_close)
    Row(modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        PillIconButton(
            icon = if (media.isPlaying) FetchIcons.Pause else FetchIcons.Play,
            label = stringResource(if (media.isPlaying) R.string.media_pause else R.string.media_play),
            onClick = { if (enabled) actions.onToggle() },
            enabled = media.canToggle,
            tooltips = tooltips,
            modifier = Modifier.testTag(MEDIA_TOGGLE_TAG),
        )
        StandInText(
            title = media.title,
            detail = media.subtitle,
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(FetchTheme.shapes.pillInner)
                    .clickable(
                        onClickLabel = if (media.isActiveTab) close else stringResource(R.string.bar_media_show_tab),
                        role = Role.Button,
                        onClick = {
                            if (media.isActiveTab) {
                                onClose()
                            } else if (enabled) {
                                actions.onShowTab()
                            }
                        },
                    ).semantics { customActions = listOf(action(close, onClose)) }
                    .testTag(MEDIA_TITLE_TAG),
        )
        PillIconButton(
            icon = FetchIcons.Stop,
            label = stringResource(R.string.media_stop),
            onClick = { if (enabled) actions.onStop() },
            tooltips = tooltips,
            modifier = Modifier.testTag(MEDIA_STOP_TAG),
        )
    }
}

/**
 * Copy, search, share, and more in a menu, for the text selected in the page. They have their names beside
 * them where all of them fit, and otherwise when held.
 */
@Composable
internal fun SelectionStandIn(
    actions: SelectionActions,
    tooltips: HoldTooltipState?,
    enabled: Boolean,
    onMorePlace: ((LayoutCoordinates) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val pane = stringResource(R.string.selection_actions)
    val named =
        listOf(
            NamedAction(FetchIcons.Copy, stringResource(R.string.selection_copy), SELECTION_COPY_TAG, actions.onCopy),
            NamedAction(
                FetchIcons.Search,
                stringResource(R.string.selection_search),
                SELECTION_SEARCH_TAG,
                actions.onSearch,
            ),
            NamedAction(
                FetchIcons.Share,
                stringResource(R.string.selection_share),
                SELECTION_SHARE_TAG,
                actions.onShare,
            ),
        )
    val style = FetchTheme.typography.label
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val spacing = FetchTheme.spacing
    val namesWidth =
        remember(named.map { it.label }, style, density) {
            with(density) { named.sumOf { measurer.measure(it.label, style, maxLines = 1).size.width }.toDp() }
        }
    // Says once that they are there, as the text is selected by touch and out of assistive technology's sight.
    BoxWithConstraints(modifier.fillMaxSize().semantics { paneTitle = pane }) {
        val icons = (ACTION_ICON + spacing.sm + spacing.md * 2) * named.size + spacing.touchTarget
        val showsNames = maxWidth >= namesWidth + icons
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (action in named) {
                val onClick = { if (enabled) action.onClick() }
                if (showsNames) {
                    Row(
                        modifier =
                            Modifier
                                .height(spacing.touchTarget)
                                .clip(FetchTheme.shapes.pillInner)
                                .clickable(role = Role.Button, onClick = onClick)
                                .padding(horizontal = spacing.md)
                                .testTag(action.tag),
                        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        NoticeIcon(action.icon, FetchTheme.colors.content)
                        Text(action.label, style = style, color = FetchTheme.colors.content, maxLines = 1)
                    }
                } else {
                    PillIconButton(
                        icon = action.icon,
                        label = action.label,
                        onClick = onClick,
                        tooltips = tooltips,
                        modifier = Modifier.testTag(action.tag),
                    )
                }
            }
            PillIconButton(
                icon = FetchIcons.ChevronUp,
                label = stringResource(R.string.selection_more),
                onClick = { if (enabled) actions.onMore() },
                tooltips = tooltips,
                modifier =
                    Modifier
                        .then(onMorePlace?.let { Modifier.onGloballyPositioned(it) } ?: Modifier)
                        .testTag(SELECTION_MORE_TAG),
            )
        }
    }
}

private class NamedAction(
    val icon: ImageVector,
    val label: String,
    val tag: String,
    val onClick: () -> Unit,
)

/**
 * The downloads being saved, as an arrow in a ring that fills with them. A tap opens the list. It reads
 * [progress] only as it draws, so however fast the bytes come nothing is laid out for them.
 */
@Composable
internal fun DownloadsButton(
    progress: DownloadProgress,
    onClick: () -> Unit,
    isPrivate: Boolean,
    enabled: Boolean,
    tooltips: HoldTooltipState?,
    modifier: Modifier = Modifier,
    /** For the user's own button, what holding it does. */
    hold: GestureAction? = null,
    namedByHold: Boolean = hold == null,
) {
    val state = progressText(progress)
    PillIconButton(
        icon = FetchIcons.Download,
        label = stringResource(R.string.downloads_title),
        onClick = { if (enabled) onClick() },
        tooltips = tooltips,
        hold = hold,
        namedByHold = namedByHold,
        glyph = { DownloadRing(progress, isPrivate, Modifier.size(RING_SIZE)) },
        modifier = modifier.semantics { stateDescription = state },
    )
}

/** "Downloading", and how far it is once the sites have said how much is coming. */
@Composable
internal fun progressText(progress: DownloadProgress): String =
    progress.percent?.let { stringResource(R.string.bar_downloading_percent, it) }
        ?: stringResource(R.string.bar_downloading)

/** The ring: how much has arrived, or an arc going round while nobody knows how much there is. */
@Composable
internal fun DownloadRing(
    progress: DownloadProgress,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val accent = if (isPrivate) colors.privateAccent else colors.accent
    val motion = FetchTheme.motion
    val unknown by remember(progress) { derivedStateOf { progress.fraction == null } }
    val turn =
        if (unknown && !motion.reducedMotion) {
            rememberInfiniteTransition(label = "ring").animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec = infiniteRepeatable(tween(RING_TURN_MS, easing = LinearEasing)),
                label = "ringTurn",
            )
        } else {
            null
        }
    val arrow = rememberVectorPainter(FetchIcons.ArrowDown)
    Canvas(modifier) {
        val stroke = size.minDimension * RING_STROKE
        val diameter = size.minDimension - stroke
        val topLeft = Offset((size.width - diameter) / 2, (size.height - diameter) / 2)
        val ring = Size(diameter, diameter)
        drawArc(colors.content.copy(alpha = RING_TRACK_ALPHA), 0f, 360f, false, topLeft, ring, style = Stroke(stroke))
        val fraction = progress.fraction
        drawArc(
            color = accent,
            startAngle = -90f + (turn?.value ?: 0f),
            sweepAngle = 360f * (fraction?.coerceAtLeast(RING_LEAST) ?: RING_UNKNOWN),
            useCenter = false,
            topLeft = topLeft,
            size = ring,
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
        val inside = size * RING_ARROW
        translate((size.width - inside.width) / 2, (size.height - inside.height) / 2) {
            with(arrow) { draw(inside, colorFilter = ColorFilter.tint(colors.content)) }
        }
    }
}

/** A download that just started or ended: one button, for its file once it is whole or the list. */
@Composable
internal fun DownloadStandIn(
    notice: AddressStandIn.Download,
    progress: DownloadProgress?,
    isPrivate: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val dismiss = stringResource(R.string.bar_download_dismiss)
    val open =
        stringResource(if (notice.opensFile) R.string.bar_download_open_file else R.string.bar_download_show_list)
    Row(
        modifier =
            modifier
                .fillMaxSize()
                // On its way out for the next one it is not read out again.
                .then(if (enabled) Modifier else Modifier.clearAndSetSemantics {})
                .clip(FetchTheme.shapes.pillInner)
                .clickable(enabled, onClickLabel = open, role = Role.Button, onClick = notice.onClick)
                .semantics {
                    contentDescription = notice.said
                    // Said once, as it comes; how far it is stays with the ring.
                    liveRegion = LiveRegionMode.Polite
                    customActions = listOf(action(dismiss, notice.onDismiss))
                }.testTag(DOWNLOAD_NOTICE_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(spacing.touchTarget), contentAlignment = Alignment.Center) {
            when (notice.stage) {
                AddressStandIn.Download.Stage.Started -> {
                    if (progress != null) {
                        DownloadRing(progress, isPrivate, Modifier.size(RING_SIZE))
                    } else {
                        NoticeIcon(FetchIcons.Download, colors.content)
                    }
                }

                AddressStandIn.Download.Stage.Completed -> {
                    NoticeIcon(FetchIcons.Check, if (isPrivate) colors.privateAccent else colors.accent)
                }

                AddressStandIn.Download.Stage.Failed -> {
                    NoticeIcon(FetchIcons.Alert, colors.content)
                }
            }
        }
        StandInText(notice.title, notice.detail, Modifier.weight(1f), inOneLine = notice.said)
        if (notice.opensFile) {
            Text(
                text = stringResource(R.string.bar_download_open),
                style = FetchTheme.typography.label,
                color = if (isPrivate) colors.onPrivateAccent else colors.onAccent,
                maxLines = 1,
                modifier =
                    Modifier
                        .padding(end = spacing.sm)
                        .background(if (isPrivate) colors.privateAccent else colors.accent, FetchTheme.shapes.pillInner)
                        .padding(horizontal = spacing.md, vertical = spacing.xs),
            )
        }
    }
}

@Composable
private fun NoticeIcon(
    icon: ImageVector,
    tint: Color,
) = Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(ACTION_ICON))

/**
 * A line of text and a smaller one under it, where the text is small enough for two on the bar, and
 * otherwise the one line [inOneLine].
 */
@Composable
internal fun StandInText(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    inOneLine: String = title,
) {
    val two = detail.isNotEmpty() && LocalDensity.current.fontScale <= TWO_LINES_FONT_SCALE
    val spacing = FetchTheme.spacing
    // Thin glass only carries primary text over any page (ADR 0002).
    val color = FetchTheme.colors.content
    Column(modifier.padding(horizontal = spacing.sm), verticalArrangement = Arrangement.Center) {
        Text(
            text = if (two) title else inOneLine,
            style = FetchTheme.typography.label,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (two) {
            Text(
                text = detail,
                style = FetchTheme.typography.caption,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun action(
    label: String,
    onPerform: () -> Unit,
) = CustomAccessibilityAction(label) {
    onPerform()
    true
}

/** Past this, two lines no longer fit the bar's height. */
private const val TWO_LINES_FONT_SCALE = 1.3f

private val ACTION_ICON = 22.dp
private val RING_SIZE = 24.dp

/** The ring's stroke and the arrow in it, as shares of its size. */
private const val RING_STROKE = 0.1f
private const val RING_ARROW = 0.62f
private const val RING_TRACK_ALPHA = 0.25f

/** What shows of the ring before anything has arrived, and while nobody knows how much is coming. */
private const val RING_LEAST = 0.03f
private const val RING_UNKNOWN = 0.25f
private const val RING_TURN_MS = 1_400

const val SELECTION_COPY_TAG = "bar_selection_copy"
const val SELECTION_SEARCH_TAG = "bar_selection_search"
const val SELECTION_SHARE_TAG = "bar_selection_share"
const val SELECTION_MORE_TAG = "bar_selection_more"
const val DOWNLOADS_BUTTON_TAG = "bar_downloads"
const val DOWNLOAD_NOTICE_TAG = "bar_download_notice"
const val MEDIA_BUTTON_TAG = "bar_media"
const val MEDIA_TOGGLE_TAG = "bar_media_toggle"
const val MEDIA_TITLE_TAG = "bar_media_title"
const val MEDIA_STOP_TAG = "bar_media_stop"
