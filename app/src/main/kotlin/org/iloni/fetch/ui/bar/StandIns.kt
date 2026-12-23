package org.iloni.fetch.ui.bar

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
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
    modifier: Modifier = Modifier,
) {
    val close = stringResource(R.string.bar_media_close)
    Row(modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        PillIconButton(
            icon = if (media.isPlaying) FetchIcons.Pause else FetchIcons.Play,
            label = stringResource(if (media.isPlaying) R.string.media_pause else R.string.media_play),
            onClick = actions.onToggle,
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
                        onClick = if (media.isActiveTab) actions.onClose else actions.onShowTab,
                    ).semantics { customActions = listOf(action(close, actions.onClose)) }
                    .testTag(MEDIA_TITLE_TAG),
        )
        PillIconButton(
            icon = FetchIcons.Stop,
            label = stringResource(R.string.media_stop),
            onClick = actions.onStop,
            tooltips = tooltips,
            modifier = Modifier.testTag(MEDIA_STOP_TAG),
        )
    }
}

/** A line of text and a smaller one under it, where the text is small enough for two on the bar. */
@Composable
internal fun StandInText(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    // Thin glass only carries primary text over any page (ADR 0002).
    val color = FetchTheme.colors.content
    Column(modifier.padding(horizontal = spacing.sm), verticalArrangement = Arrangement.Center) {
        Text(
            text = title,
            style = FetchTheme.typography.label,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (detail.isNotEmpty() && LocalDensity.current.fontScale <= TWO_LINES_FONT_SCALE) {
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

const val MEDIA_BUTTON_TAG = "bar_media"
const val MEDIA_TOGGLE_TAG = "bar_media_toggle"
const val MEDIA_TITLE_TAG = "bar_media_title"
const val MEDIA_STOP_TAG = "bar_media_stop"
