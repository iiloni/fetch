package org.iloni.fetch.ui

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputSession

/**
 * Asks the keyboard not to learn from what is typed in [content]'s text fields while they belong to
 * private browsing ([isPrivate]), as GeckoView does for the fields of private pages. It is a request:
 * a keyboard app may ignore it.
 *
 * Every text field that can show in private browsing goes in one. It reaches the dialogs and popups
 * [content] opens too, and a field in use when [isPrivate] changes is announced to the keyboard afresh.
 */
@Composable
internal fun KeyboardPrivacy(
    isPrivate: Boolean,
    content: @Composable () -> Unit,
) {
    // Always intercepted, so a change of mode keeps the fields and what is typed in them.
    InterceptPlatformTextInput(if (isPrivate) NoLearning else AsAsked, content)
}

private object AsAsked : PlatformTextInputInterceptor {
    override suspend fun interceptStartInputMethod(
        request: PlatformTextInputMethodRequest,
        nextHandler: PlatformTextInputSession,
    ): Nothing = nextHandler.startInputMethod(request)
}

/** Compose's own keyboard options have no setting for this flag. */
private object NoLearning : PlatformTextInputInterceptor {
    override suspend fun interceptStartInputMethod(
        request: PlatformTextInputMethodRequest,
        nextHandler: PlatformTextInputSession,
    ): Nothing =
        nextHandler.startInputMethod(
            object : PlatformTextInputMethodRequest {
                override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
                    val connection = request.createInputConnection(outAttributes)
                    // After the field, which sets the options as a whole.
                    outAttributes.imeOptions =
                        outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    return connection
                }
            },
        )
}
