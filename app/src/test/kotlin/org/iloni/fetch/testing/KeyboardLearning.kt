package org.iloni.fetch.testing

import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.junit4.ComposeTestRule
import org.junit.Assert.assertNotNull
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowViewRootImpl

/** What the keyboard is told about the text field in use, in the front window; null while none is. */
fun ComposeTestRule.editorInfo(): EditorInfo? {
    runOnIdle(::focusFrontWindow)
    return runOnIdle {
        frontWindow().findEditor()?.let { view ->
            EditorInfo().takeIf { view.onCreateInputConnection(it) != null }
        }
    }
}

/** Whether the keyboard may learn from what is typed in the text field in use, which there must be. */
fun ComposeTestRule.keyboardMayLearn(): Boolean {
    val info = editorInfo()
    assertNotNull("No text field is in use", info)
    return info!!.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0
}

/** The last one opened that takes focus, which a dialog does and a text cursor's handle does not. */
private fun frontWindow(): View =
    WindowInspector.getGlobalWindowViews().last { view ->
        val flags = (view.layoutParams as WindowManager.LayoutParams).flags
        flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0
    }

/** Robolectric leaves the focus with the activity's window, and some fields only take input with it. */
private fun focusFrontWindow() {
    val front = frontWindow()
    if (front.hasWindowFocus()) return
    for (view in WindowInspector.getGlobalWindowViews()) {
        Shadow.extract<ShadowViewRootImpl>(view.parent).callWindowFocusChanged(view === front)
    }
}

private fun View.findEditor(): View? =
    takeIf { it.onCheckIsTextEditor() }
        ?: (this as? ViewGroup)?.let { group ->
            (0 until group.childCount).firstNotNullOfOrNull { group.getChildAt(it).findEditor() }
        }
