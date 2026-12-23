package org.mozilla.geckoview

import org.mozilla.gecko.EventDispatcher
import org.mozilla.gecko.util.GeckoBundle
import org.mozilla.geckoview.GeckoSession.SelectionActionDelegate
import org.mozilla.geckoview.GeckoSession.SelectionActionDelegate.Selection

/** A selection as Gecko reports it, which records what it is asked to do. See `GeckoPromptFixtures.kt`. */
class TestSelection(
    text: String,
    isEditable: Boolean = false,
    actions: Set<String> =
        setOf(
            SelectionActionDelegate.ACTION_COPY,
            SelectionActionDelegate.ACTION_SELECT_ALL,
            SelectionActionDelegate.ACTION_UNSELECT,
        ),
) : Selection(
        GeckoBundle(3).apply {
            putString("selection", text)
            putBoolean("editable", isEditable)
            putBoolean("collapsed", text.isEmpty())
        },
        actions,
        EventDispatcher.getInstance(),
    ) {
    val executed = mutableListOf<String>()

    override fun execute(action: String) {
        check(isActionAvailable(action))
        executed += action
    }
}
