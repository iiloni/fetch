package org.iloni.fetch.ui

import android.os.SystemClock
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.SoftwareKeyboardController

/**
 * Gives [field] the focus and the keyboard as it opens, and again whenever [refocus] changes. A tap in it
 * brings back a keyboard that Android has lost ([FieldKeyboard]).
 */
@Composable
internal fun FieldWithKeyboard(
    refocus: Any?,
    field: @Composable (FocusRequester) -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val view = LocalView.current
    val controller = LocalSoftwareKeyboardController.current
    val keyboard = remember(view, controller) { FieldKeyboard(controller, view::showsKeyboard, view::takeBackKeyboard) }
    LaunchedEffect(focusRequester, refocus) {
        focusRequester.requestFocus()
        keyboard.open()
    }
    // A tap in a field that has the focus asks this for the keyboard. A drag or a hold does not.
    CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) { field(focusRequester) }
}

/**
 * The keyboard of one field. Android can drop a request for it on a busy device. The window still counts it as
 * requested then, and drops every further request as no change. So a request made while no keyboard [isShown] first
 * takes the last one back. Only the user's own tap does that: a lost keyboard looks the same as a slow one, or
 * one that a hardware keyboard keeps away.
 */
internal class FieldKeyboard(
    private val controller: SoftwareKeyboardController?,
    private val isShown: () -> Boolean,
    private val takeBack: () -> Unit,
    private val now: () -> Long = SystemClock::uptimeMillis,
) : SoftwareKeyboardController {
    private var askedAt = now() - ON_ITS_WAY_MS

    fun open() {
        askedAt = now()
        controller?.show()
    }

    override fun show() {
        // The second of two quick taps must not stop the keyboard that the first one brings.
        if (!isShown() && now() - askedAt >= ON_ITS_WAY_MS) {
            askedAt = now()
            takeBack()
        }
        controller?.show()
    }

    override fun hide() {
        controller?.hide()
    }

    companion object {
        /** How long a keyboard asked for may take to show before a tap asks anew. */
        const val ON_ITS_WAY_MS = 1_000L
    }
}

private fun View.showsKeyboard(): Boolean = rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true

/** Straight to the window: Compose's own controller merges a hide with the show after it, and only shows. */
private fun View.takeBackKeyboard() {
    context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
    windowInsetsController?.hide(WindowInsets.Type.ime())
}
