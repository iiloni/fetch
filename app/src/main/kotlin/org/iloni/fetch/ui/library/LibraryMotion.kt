package org.iloni.fetch.ui.library

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme

/**
 * Shows the place [key] stands for, and moves from one to the next: deeper from the end, back up from
 * the start ([depth]), and otherwise, as for a place with no depth, a fade in place. With reduced motion it always only fades.
 *
 * [value] is what the place shows now. A place on its way out keeps what it last had, takes no taps
 * and is gone for assistive technology at once.
 */
@Composable
internal fun <K : Any, T> LibraryPlaces(
    key: K,
    value: T,
    modifier: Modifier = Modifier,
    depth: (K) -> Int? = { null },
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable (key: K, value: T) -> Unit,
) {
    val motion = FetchTheme.motion
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val slide = with(LocalDensity.current) { PLACE_SLIDE.roundToPx() } * if (rtl) -1 else 1
    val last = remember { HashMap<K, T>() }
    last[key] = value
    AnimatedContent(
        targetState = key,
        modifier = modifier,
        transitionSpec = {
            val from = depth(initialState)
            val to = depth(targetState)
            placeTransition(motion, if (from != null && to != null) slide * to.compareTo(from) else 0)
        },
        contentAlignment = contentAlignment,
        label = "libraryPlace",
    ) { shown ->
        val leaving = transition.targetState == EnterExitState.PostExit
        val settled = transition.currentState == EnterExitState.Visible && !leaving
        SideEffect { if (settled) last.keys.retainAll { it == shown || it == key } }
        Box(
            if (leaving) Modifier.clearAndSetSemantics {}.ignoresTouch() else Modifier,
            propagateMinConstraints = true,
        ) {
            @Suppress("UNCHECKED_CAST")
            content(shown, if (shown == key) value else last[shown] as T)
        }
    }
}

private fun placeTransition(
    motion: FetchMotion,
    slide: Int,
): ContentTransform {
    var enter: EnterTransition = fadeIn(motion.quick())
    var exit: ExitTransition = fadeOut(motion.quick())
    if (slide != 0 && !motion.reducedMotion) {
        enter += slideInHorizontally(motion.pane()) { slide }
        exit += slideOutHorizontally(motion.pane()) { -slide }
    }
    return ContentTransform(
        targetContentEnter = enter,
        initialContentExit = exit,
        // The slide may go past the place's edges, which the sheet clips.
        sizeTransform = SizeTransform(clip = false) { _, _ -> if (motion.reducedMotion) snap() else motion.pane() },
    )
}

private fun Modifier.ignoresTouch(): Modifier =
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }

/** A control taking its room in a row, or with reduced motion only fading in it. */
internal fun FetchMotion.unfoldIn(from: Alignment.Horizontal): EnterTransition =
    fadeIn(quick()).let { if (reducedMotion) it else it + expandHorizontally(pane<IntSize>(), from, clip = true) }

internal fun FetchMotion.foldOut(towards: Alignment.Horizontal): ExitTransition =
    fadeOut(quick()).let { if (reducedMotion) it else it + shrinkHorizontally(pane<IntSize>(), towards, clip = true) }

/** The same for something under a row's text. */
internal fun FetchMotion.unfoldBelow(): EnterTransition =
    fadeIn(quick()).let { if (reducedMotion) it else it + expandVertically(pane<IntSize>()) }

internal fun FetchMotion.foldUp(): ExitTransition =
    fadeOut(quick()).let { if (reducedMotion) it else it + shrinkVertically(pane<IntSize>()) }

/** A bar coming up at the foot of a sheet, and going down again. */
internal fun FetchMotion.riseIn(): EnterTransition =
    fadeIn(
        quick(),
    ).let { if (reducedMotion) it else it + slideInVertically(pane<IntOffset>()) { height -> height / 2 } }

internal fun FetchMotion.sinkOut(): ExitTransition =
    fadeOut(quick()).let {
        if (reducedMotion) {
            it
        } else {
            it +
                slideOutVertically(pane<IntOffset>()) { height -> height / 2 }
        }
    }

/**
 * How a list's rows come, go and make room: critically damped, as tiles that overshot would run into
 * one another. With reduced motion the others are in their new places at once.
 */
@Composable
internal fun LazyItemScope.rowMotion(): Modifier {
    val motion = FetchTheme.motion
    return Modifier.animateItem(motion.quick(), motion.placement(), motion.quick())
}

/** The same in a grid. One that something else [moves] only comes and goes. */
@Composable
internal fun LazyGridItemScope.rowMotion(moves: Boolean = false): Modifier {
    val motion = FetchTheme.motion
    return Modifier.animateItem(motion.quick(), if (moves) null else motion.placement(), motion.quick())
}

private fun FetchMotion.placement() = if (reducedMotion) null else pane(IntOffset(1, 1))

/**
 * Has what a new [query] found start at its top: [toTop] is asked to go there before it is laid out. A
 * list restored with its query stays where it was.
 */
@Composable
internal fun StartsAtTop(
    query: String,
    toTop: () -> Unit,
) {
    var seen by rememberSaveable { mutableStateOf(query) }
    SideEffect {
        if (seen != query) {
            seen = query
            toTop()
        }
    }
}

/**
 * Where keyboard and TalkBack focus goes when the row that had it leaves the list: to the next row, or
 * the one before the last. Touch alone has no focus to keep.
 */
@Stable
internal class RowFocus(
    private val input: InputModeManager,
    private val accessibility: AccessibilityManager?,
) {
    internal val isTouch: Boolean get() = input.inputMode != InputMode.Keyboard

    /** The row that takes it. */
    internal var heir by mutableStateOf<Any?>(null)

    /** The row [key], one of [keys] in their order, is about to go. */
    fun leaves(
        key: Any,
        keys: List<Any>,
    ) {
        if (isTouch && accessibility?.isTouchExplorationEnabled != true) return
        val index = keys.indexOf(key)
        if (index >= 0) heir = keys.getOrNull(index + 1) ?: keys.getOrNull(index - 1)
    }

    /** The rows [leaving] are about to go together: on to the one after them all, or before. */
    fun leave(
        leaving: Set<Any>,
        keys: List<Any>,
    ) {
        val last = keys.lastOrNull { it in leaving } ?: return
        leaves(last, keys.filter { it == last || it !in leaving })
    }
}

@Composable
internal fun rememberRowFocus(): RowFocus {
    val input = LocalInputModeManager.current
    val context = LocalContext.current
    return remember(input, context) { RowFocus(input, context.getSystemService(AccessibilityManager::class.java)) }
}

/** Takes the focus as [focus] passes it to the row [key]. Goes before what makes the row clickable. */
@Composable
internal fun Modifier.inheritsFocus(
    focus: RowFocus,
    key: Any,
): Modifier {
    if (focus.heir != key) return this
    val requester = remember { FocusRequester() }
    val had = remember { booleanArrayOf(false) }
    LaunchedEffect(requester) { requester.requestFocus() }
    return this
        .focusRequester(requester)
        .onFocusChanged {
            if (it.hasFocus) {
                had[0] = true
            } else if (had[0]) {
                focus.heir = null
            }
        }
        // What is clickable takes no focus in touch mode, which TalkBack is in.
        .then(if (focus.isTouch) Modifier.focusable() else Modifier)
}

/** Enough to tell which way, short enough that nothing is chased across the sheet. */
private val PLACE_SLIDE = 56.dp
