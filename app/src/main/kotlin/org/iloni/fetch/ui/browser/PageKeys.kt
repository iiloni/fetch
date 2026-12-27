package org.iloni.fetch.ui.browser

import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.first

/**
 * Gives the page the focus, and with it a hardware keyboard's keys, each time it becomes the one that [takes] them. Only
 * then, and once the focus was let go of for nothing else ([releases] counts that): the user can move it away from the page.
 *
 * A [keyboard] on the screen is somebody's, who would lose it with the focus, so the page waits until it goes. With
 * TalkBack the page does not take the focus at all, as TalkBack would follow it there. [onTake] comes right before it does.
 */
@Composable
internal fun Modifier.takesKeys(
    takes: Boolean,
    keyboard: () -> Int,
    releases: Int = 0,
    onTake: () -> Unit = {},
): Modifier {
    val requester = remember { FocusRequester() }
    val accessibility = LocalContext.current.getSystemService(AccessibilityManager::class.java)
    val latestKeyboard by rememberUpdatedState(keyboard)
    val latestOnTake by rememberUpdatedState(onTake)
    var hasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(takes, releases) {
        if (!takes) return@LaunchedEffect
        snapshotFlow { latestKeyboard() }.first { it == 0 }
        if (hasFocus || accessibility?.isTouchExplorationEnabled == true) return@LaunchedEffect
        latestOnTake()
        requester.requestFocus()
    }
    return onFocusChanged { hasFocus = it.hasFocus }.focusRequester(requester)
}
