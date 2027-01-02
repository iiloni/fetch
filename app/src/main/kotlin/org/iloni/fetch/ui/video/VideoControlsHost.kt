package org.iloni.fetch.ui.video

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.VideoControlsMode
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.PageVideo
import org.iloni.fetch.core.engine.VideoCommand
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.icons.VideoIcons
import org.iloni.fetch.ui.rememberBackPreview

/**
 * Who has a fullscreen video's controls, Fetch or the site, and what of Fetch's shows. Never both at once: every touch
 * is for one of them.
 */
@Stable
internal class VideoControlsState(
    startsWithOurs: Boolean,
) {
    /** Fetch's are in use, whether they show or not: the page gets no touches. */
    var isOurs by mutableStateOf(startsWithOurs)
        private set

    /** Fetch's controls, or only its button over the site's, are up. They go by themselves ([isHeld]). */
    var isShown by mutableStateOf(true)
        private set

    /** Touches do nothing but bring up the way to unlock them. */
    var isLocked by mutableStateOf(false)
        private set

    var choosesSpeed by mutableStateOf(false)
        private set

    /** A finger is on them. */
    var isHeld by mutableStateOf(false)

    /** Counts what the user does, each of which keeps them up a while longer. */
    var uses by mutableIntStateOf(0)
        private set

    fun show() {
        isShown = true
        uses++
    }

    fun hide() {
        isShown = false
        choosesSpeed = false
        isHeld = false
    }

    fun toggle() = if (isShown) hide() else show()

    fun take() {
        isOurs = true
        show()
    }

    fun giveBack() {
        isOurs = false
        choosesSpeed = false
        show()
    }

    fun lock(locked: Boolean) {
        isLocked = locked
        choosesSpeed = false
        show()
    }

    fun chooseSpeed(chooses: Boolean) {
        choosesSpeed = chooses
        show()
    }
}

/**
 * Fetch's own controls over the video that has the whole screen in [session]'s page (spec: Video controls), for which that
 * page's own make way. They go by what the engine says of fullscreen and by the page's word on the video. None are
 * there while the screen is not the video's alone ([isAside]: picture-in-picture, Settings).
 *
 * They are dark whatever the theme, as the video is what they stand on.
 */
@Composable
internal fun VideoControlsHost(
    session: EngineSession?,
    mode: VideoControlsMode,
    isAside: Boolean,
    onPictureInPicture: ((PageVideo) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    if (session == null || mode == VideoControlsMode.Off) return
    val page by session.state.collectAsStateWithLifecycle()
    if (!page.isFullScreen) return
    // For as long as this page has the screen, also while it swaps one video for another.
    val state = remember(session, mode) { VideoControlsState(startsWithOurs = mode == VideoControlsMode.Instead) }
    val told by session.video.collectAsStateWithLifecycle()
    val video = told?.takeUnless { isAside } ?: return
    FetchTheme(darkTheme = true) {
        VideoControls(state, video, session, onPictureInPicture, modifier)
    }
}

@Composable
private fun VideoControls(
    state: VideoControlsState,
    video: PageVideo,
    session: EngineSession,
    onPictureInPicture: ((PageVideo) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val back = rememberBackPreview()
    BackStepHandler(
        when {
            state.isLocked -> {
                BackStep(back) {
                    back.settle()
                    state.show()
                }
            }

            state.choosesSpeed -> {
                BackStep(back) {
                    back.settle()
                    state.chooseSpeed(false)
                }
            }

            // The browser's own, which leaves fullscreen.
            else -> {
                null
            }
        },
    )
    HideWhenIdle(state, isPlaying = video.isPlaying)
    // The site's button comes and goes with the site's own controls, as far as a tap brings those up.
    LaunchedEffect(state, session) {
        session.events.collect { event -> if (event is EngineEvent.PageTapped && !state.isOurs) state.show() }
    }
    val covers = state.isOurs && state.isShown && !state.isLocked
    DisposableEffect(session, covers) {
        if (covers) session.controlVideo(VideoCommand.Cover(true))
        onDispose { if (covers) session.controlVideo(VideoCommand.Cover(false)) }
    }

    val motion = FetchTheme.motion
    val fade = fadeIn(motion.quick()) to fadeOut(motion.quick())
    Box(modifier.fillMaxSize()) {
        if (state.isOurs) TouchLayer(state)
        AnimatedVisibility(visible = covers, enter = fade.first, exit = fade.second) {
            VideoPanel(
                state = state,
                video = video,
                actions =
                    VideoActions(
                        onCommand = { command ->
                            state.show()
                            session.controlVideo(command)
                        },
                        onPictureInPicture =
                            onPictureInPicture?.let { enter ->
                                {
                                    // Android takes a picture of the window on its way.
                                    state.hide()
                                    enter(video)
                                }
                            },
                        onLeave = session::exitFullScreen,
                    ),
            )
        }
        EdgeButton(
            isShown = state.isShown && !state.isOurs,
            fade = fade,
        ) {
            GlassButton(
                icon = VideoIcons.Controls,
                label = stringResource(R.string.video_controls_open),
                onClick = state::take,
                modifier = Modifier.testTag(VIDEO_OPEN_TAG),
            )
        }
        EdgeButton(
            isShown = state.isShown && state.isLocked,
            fade = fade,
        ) {
            val haptics = FetchTheme.haptics
            GlassButton(
                icon = FetchIcons.LockOpen,
                label = stringResource(R.string.video_unlock),
                onClick = {
                    haptics.pillSnap()
                    state.lock(false)
                },
                modifier = Modifier.testTag(VIDEO_UNLOCK_TAG),
            )
        }
    }
}

/**
 * Takes every touch for Fetch: a tap brings up what there is, or puts it away. Below the controls, so that it also takes
 * those that miss them.
 */
@Composable
private fun TouchLayer(state: VideoControlsState) {
    val label =
        stringResource(
            when {
                state.isShown -> R.string.video_controls_hide
                state.isLocked -> R.string.video_unlock_show
                else -> R.string.video_controls_show
            },
        )
    Box(
        Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = label,
                onClick = state::toggle,
            ).testTag(VIDEO_TOUCH_TAG),
    )
}

/** In the middle of the screen's right edge, which players leave free and a thumb reaches, upright or on its side. */
@Composable
private fun EdgeButton(
    isShown: Boolean,
    fade: Pair<EnterTransition, ExitTransition>,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(FetchTheme.spacing.pillMargin),
        contentAlignment = Alignment.CenterEnd,
    ) {
        AnimatedVisibility(visible = isShown, enter = fade.first, exit = fade.second) { content() }
    }
}

/**
 * Has what shows go [IDLE_MS] after it was last used, or later for those who asked Android for more time. Paused, the
 * controls stay, and nothing goes while TalkBack explores by touch, which could be reading it.
 */
@Composable
private fun HideWhenIdle(
    state: VideoControlsState,
    isPlaying: Boolean,
) {
    val context = LocalContext.current
    val timeouts = LocalAccessibilityManager.current
    val stays = state.isHeld || (state.isOurs && !state.isLocked && !isPlaying)
    LaunchedEffect(state, state.isShown, state.uses, stays) {
        if (!state.isShown || stays) return@LaunchedEffect
        delay(timeouts?.calculateRecommendedTimeoutMillis(IDLE_MS, containsControls = true) ?: IDLE_MS)
        val explores = context.getSystemService<AccessibilityManager>()?.isTouchExplorationEnabled == true
        if (!explores) state.hide()
    }
}

/** How long the controls stay up over a video that plays. */
internal const val IDLE_MS = 4_000L

internal const val VIDEO_OPEN_TAG = "video_open"
internal const val VIDEO_UNLOCK_TAG = "video_unlock"
internal const val VIDEO_TOUCH_TAG = "video_touch"
