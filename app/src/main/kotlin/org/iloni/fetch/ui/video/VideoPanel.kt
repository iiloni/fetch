package org.iloni.fetch.ui.video

import android.os.SystemClock
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.engine.PageVideo
import org.iloni.fetch.core.engine.VideoCommand
import org.iloni.fetch.ui.bar.PillIconButton
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.icons.VideoIcons
import java.text.NumberFormat

/** What the controls do beyond themselves. Without [onPictureInPicture], the device has none. */
internal class VideoActions(
    val onCommand: (VideoCommand) -> Unit,
    val onPictureInPicture: (() -> Unit)?,
    val onLeave: () -> Unit,
)

/** Skip and play in the middle of the room there is, and below them where the video is and all else. */
@Composable
internal fun VideoPanel(
    state: VideoControlsState,
    video: PageVideo,
    actions: VideoActions,
    modifier: Modifier = Modifier,
) {
    // As on any player, and as time does on them all: from left to right, whichever way the language reads.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(FetchTheme.colors.scrim)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(FetchTheme.spacing.pillMargin),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Transport(video, actions.onCommand) }
            Column(
                Modifier
                    .widthIn(max = PANEL_WIDTH)
                    .fillMaxWidth()
                    .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.dialog)
                    .consumeTaps()
                    .padding(FetchTheme.spacing.sm),
            ) {
                TimeRow(state, video, actions.onCommand)
                if (state.choosesSpeed) {
                    SpeedRow(
                        speed = video.speed,
                        onPick = { speed ->
                            actions.onCommand(VideoCommand.SetSpeed(speed))
                            state.chooseSpeed(false)
                        },
                    )
                } else {
                    ButtonRow(state, video, actions)
                }
            }
        }
    }
}

@Composable
private fun Transport(
    video: PageVideo,
    onCommand: (VideoCommand) -> Unit,
) {
    val haptics = FetchTheme.haptics
    val skip = { by: Long ->
        haptics.tabSwitch()
        onCommand(VideoCommand.Skip(by))
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xl),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (video.canSeek) {
            SkipButton(
                label = stringResource(R.string.video_back, SKIP_SECONDS),
                isBack = true,
                onClick = { skip(-SKIP_MS) },
                modifier = Modifier.testTag(VIDEO_BACK_TAG),
            )
        }
        GlassButton(
            icon = if (video.isPlaying) FetchIcons.Pause else FetchIcons.Play,
            label = stringResource(if (video.isPlaying) R.string.media_pause else R.string.media_play),
            onClick = { onCommand(if (video.isPlaying) VideoCommand.Pause else VideoCommand.Play) },
            size = PLAY_SIZE,
            iconSize = PLAY_ICON,
            modifier = Modifier.testTag(VIDEO_PLAY_TAG),
        )
        if (video.canSeek) {
            SkipButton(
                label = stringResource(R.string.video_forward, SKIP_SECONDS),
                isBack = false,
                onClick = { skip(SKIP_MS) },
                modifier = Modifier.testTag(VIDEO_FORWARD_TAG),
            )
        }
    }
}

/** An arrow round the number of seconds. */
@Composable
private fun SkipButton(
    label: String,
    isBack: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GlassButton(label = label, onClick = onClick, size = SKIP_SIZE, modifier = modifier) {
        Icon(
            imageVector = FetchIcons.Refresh,
            contentDescription = null,
            tint = FetchTheme.colors.content,
            modifier = Modifier.size(SKIP_ICON).graphicsLayer { scaleX = if (isBack) -1f else 1f },
        )
        // In the arrow, whatever size the user's text has: the button has its name besides.
        val size = with(LocalDensity.current) { SKIP_TEXT.toSp() }
        Text(
            text = NumberFormat.getIntegerInstance().format(SKIP_SECONDS),
            style = FetchTheme.typography.caption.copy(fontSize = size, lineHeight = size),
            color = FetchTheme.colors.content,
            modifier = Modifier.clearAndSetSemantics { },
        )
    }
}

/** Where the video is, a bar to go elsewhere with, and how long it is; for a stream without an end, just that. */
@Composable
private fun TimeRow(
    state: VideoControlsState,
    video: PageVideo,
    onCommand: (VideoCommand) -> Unit,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth().height(FetchTheme.spacing.touchTarget).padding(horizontal = FetchTheme.spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(FetchTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val duration = video.duration
        // Where a finger has it, and for a moment after, until the page has heard of it.
        var chosen by remember { mutableStateOf<Long?>(null) }
        if (!state.isHeld && chosen != null) {
            LaunchedEffect(chosen) {
                delay(SETTLE_MS)
                chosen = null
            }
        }
        val position = chosen ?: positionOf(video)
        if (video.isLive || duration == null) {
            TimeText(if (video.isLive) stringResource(R.string.video_live) else timeText(position))
            return@Row
        }
        val label = stringResource(R.string.video_position)
        val told = stringResource(R.string.video_position_of, timeText(position), timeText(duration))
        TimeText(timeText(position))
        SeekBar(
            position = position,
            duration = duration,
            enabled = video.canSeek,
            onMove = {
                state.isHeld = true
                chosen = it
            },
            onDone = {
                state.isHeld = false
                chosen?.let { onCommand(VideoCommand.Seek(it)) }
            },
            modifier =
                Modifier
                    .weight(1f)
                    .semantics {
                        contentDescription = label
                        stateDescription = told
                    }.testTag(VIDEO_SEEK_TAG),
        )
        TimeText(timeText(duration))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekBar(
    position: Long,
    duration: Long,
    enabled: Boolean,
    onMove: (Long) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val parts =
        SliderDefaults.colors(
            thumbColor = colors.accent,
            activeTrackColor = colors.accent,
            inactiveTrackColor = colors.content.copy(alpha = TRACK_ALPHA),
            disabledThumbColor = colors.contentMuted,
            disabledActiveTrackColor = colors.contentMuted,
            disabledInactiveTrackColor = colors.content.copy(alpha = TRACK_ALPHA),
        )
    val slider = remember { SliderState() }
    // As the slider that is given a value does it: the place is the video's, or the finger's, never its own.
    slider.value = (position.toFloat() / duration).coerceIn(0f, 1f)
    Slider(
        state = slider,
        onValueChange = { onMove((it * duration).toLong()) },
        onValueChangeFinished = onDone,
        enabled = enabled,
        thumb = {
            Box(
                Modifier.size(THUMB).background(if (enabled) colors.accent else colors.contentMuted, CircleShape),
            )
        },
        track = { state ->
            SliderDefaults.Track(
                sliderState = state,
                enabled = enabled,
                colors = parts,
                thumbTrackGapSize = 0.dp,
                drawStopIndicator = null,
                modifier = Modifier.height(TRACK),
            )
        },
        interactionSource = remember { MutableInteractionSource() },
        modifier = modifier,
    )
}

@Composable
private fun TimeText(text: String) =
    Text(text, style = FetchTheme.typography.label, color = FetchTheme.colors.content, maxLines = 1)

/** Runs on between two words from the page, which come about once a second. */
@Composable
private fun positionOf(video: PageVideo): Long {
    var now by remember(video) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(video) {
        while (video.isPlaying && !video.isWaiting) {
            delay(TICK_MS)
            now = SystemClock.elapsedRealtime()
        }
    }
    return video.positionAt(now)
}

@Composable
private fun ButtonRow(
    state: VideoControlsState,
    video: PageVideo,
    actions: VideoActions,
) {
    val haptics = FetchTheme.haptics
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        PillIconButton(
            icon = FetchIcons.Lock,
            label = stringResource(R.string.video_lock),
            onClick = {
                haptics.pillSnap()
                state.lock(true)
            },
            modifier = Modifier.testTag(VIDEO_LOCK_TAG),
        )
        val speed = speedText(video.speed)
        PillIconButton(
            icon = FetchIcons.Play,
            label = stringResource(R.string.video_speed, speed),
            onClick = { state.chooseSpeed(true) },
            glyph = {
                Text(
                    text = speed,
                    style = FetchTheme.typography.label,
                    color = FetchTheme.colors.content,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            },
            modifier = Modifier.testTag(VIDEO_SPEED_TAG),
        )
        PillIconButton(
            icon = FetchIcons.Site,
            label = stringResource(R.string.video_controls_site),
            onClick = state::giveBack,
            modifier = Modifier.testTag(VIDEO_SITE_TAG),
        )
        actions.onPictureInPicture?.let { enter ->
            PillIconButton(
                icon = VideoIcons.PictureInPicture,
                label = stringResource(R.string.video_picture_in_picture),
                onClick = enter,
                modifier = Modifier.testTag(VIDEO_PIP_TAG),
            )
        }
        PillIconButton(
            icon = VideoIcons.LeaveFullscreen,
            label = stringResource(R.string.video_leave),
            onClick = actions.onLeave,
            modifier = Modifier.testTag(VIDEO_LEAVE_TAG),
        )
    }
}

/** In the buttons' place until one is picked, or Back. */
@Composable
private fun SpeedRow(
    speed: Float,
    onPick: (Float) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        for (choice in SPEEDS) {
            val text = speedText(choice)
            val label = stringResource(R.string.video_speed, text)
            val isSelected = choice == speed
            Box(
                modifier =
                    Modifier
                        .size(FetchTheme.spacing.touchTarget)
                        .clip(FetchTheme.shapes.pillInner)
                        .background(if (isSelected) FetchTheme.colors.accent else FetchTheme.colors.glassField)
                        .selectable(selected = isSelected, role = Role.RadioButton) { onPick(choice) }
                        .semantics { contentDescription = label }
                        .testTag(videoSpeedTag(choice)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = text,
                    style = FetchTheme.typography.label,
                    color = if (isSelected) FetchTheme.colors.onAccent else FetchTheme.colors.content,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
        }
    }
}

/** A round button of glass by itself over the video. */
@Composable
internal fun GlassButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = FetchTheme.spacing.touchTarget,
    content: @Composable () -> Unit,
) {
    Box(
        modifier =
            modifier
                .size(size)
                .fetchGlass(FetchTheme.glass, CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
internal fun GlassButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = FetchTheme.spacing.touchTarget,
    iconSize: Dp = 22.dp,
) = GlassButton(label, onClick, modifier, size) {
    Icon(icon, contentDescription = null, tint = FetchTheme.colors.content, modifier = Modifier.size(iconSize))
}

private fun timeText(millis: Long): String = DateUtils.formatElapsedTime(millis.coerceAtLeast(0) / 1_000)

@Composable
private fun speedText(speed: Float): String =
    stringResource(
        R.string.video_speed_times,
        NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(speed),
    )

private const val SKIP_SECONDS = 10
private const val SKIP_MS = SKIP_SECONDS * 1_000L
private const val TICK_MS = 250L

/** How long the bar stays where a finger left it: by then the page has said where it is now. */
private const val SETTLE_MS = 500L

/** As many as have room side by side on a narrow phone. */
private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

private val PANEL_WIDTH = 560.dp
private val PLAY_SIZE = 72.dp
private val PLAY_ICON = 34.dp
private val SKIP_SIZE = 56.dp
private val SKIP_ICON = 38.dp
private val SKIP_TEXT = 11.dp
private val THUMB = 16.dp
private val TRACK = 4.dp
private const val TRACK_ALPHA = 0.24f

internal const val VIDEO_PLAY_TAG = "video_play"
internal const val VIDEO_BACK_TAG = "video_back"
internal const val VIDEO_FORWARD_TAG = "video_forward"
internal const val VIDEO_SEEK_TAG = "video_seek"
internal const val VIDEO_LOCK_TAG = "video_lock"
internal const val VIDEO_SPEED_TAG = "video_speed"
internal const val VIDEO_SITE_TAG = "video_site"
internal const val VIDEO_PIP_TAG = "video_pip"
internal const val VIDEO_LEAVE_TAG = "video_leave"

internal fun videoSpeedTag(speed: Float) = "video_speed_$speed"
