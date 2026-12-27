package org.iloni.fetch.linkapps

import android.graphics.Color
import android.inputmethodservice.InputMethodService
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.widget.FrameLayout

/**
 * A keyboard without keys, which leaves it to Android whether to show it beside a hardware keyboard. The
 * emulator's own shows itself whatever the setting for that says.
 */
class PlainKeyboard : InputMethodService() {
    override fun onCreateInputView(): View =
        FrameLayout(this).apply {
            val height = (HEIGHT_DP * resources.displayMetrics.density).toInt()
            addView(View(context).apply { setBackgroundColor(Color.DKGRAY) }, LayoutParams.MATCH_PARENT, height)
        }

    private companion object {
        const val HEIGHT_DP = 250
    }
}
