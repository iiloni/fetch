package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.iloni.fetch.core.engine.PageSelection
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.SelectionActionDelegate
import org.mozilla.geckoview.GeckoSession.SelectionActionDelegate.Selection

/**
 * Hands what the user selects in a page to the app ([selection]) while it [offers][setOffered] actions for
 * it, and otherwise to [toolbar], Android's own floating one. A field the user can type into always has the
 * toolbar, which knows about Cut and Paste and stands right at the text.
 *
 * Gecko says that a selection is out of the way while the page scrolls, and again where it is once that has
 * settled, but nothing if it has left the screen by then. The app keeps it meanwhile, and lets it go
 * [SCROLLED_AWAY_MS] after the last movement without word of it. It is as silent about one whose end was
 * dragged and let go of out of view, or that the page dropped meanwhile.
 */
internal class GeckoSelectionDelegate(
    private val scope: CoroutineScope,
) : SelectionActionDelegate {
    /** Android's toolbar for the view showing the session, if any. */
    var toolbar: SelectionActionDelegate? = null

    private val mutableSelection = MutableStateFlow<PageSelection?>(null)
    val selection: StateFlow<PageSelection?> = mutableSelection.asStateFlow()

    private var isOffered = false

    /** The last Gecko told of, whose actions work until it says there is none. */
    private var current: Pair<GeckoSession, Selection>? = null

    /** Whether it rests in view, with its actions up; not while it is dragged or scrolled. */
    private var isResting = false
    private var leaving: Job? = null

    private var isTouched = false

    /** Whether an end of it is being dragged, until Gecko says where it is again. */
    private var isDragged = false

    /** Whether the app has actions for selected text now. What is selected changes hands. */
    fun setOffered(offered: Boolean) {
        if (isOffered == offered) return
        isOffered = offered
        val (session, selected) = current ?: return
        if (!selected.isForApp()) return
        unpublish()
        when {
            !isResting -> {
                Unit
            }

            offered -> {
                toolbar?.onHideAction(session, SelectionActionDelegate.HIDE_REASON_NO_SELECTION)
                publish(selected)
            }

            else -> {
                toolbar?.onShowActionRequest(session, selected)
            }
        }
    }

    fun copy() = execute(SelectionActionDelegate.ACTION_COPY)

    fun selectAll() = execute(SelectionActionDelegate.ACTION_SELECT_ALL)

    /** Lets go of the selection the app has; one the toolbar has is the user's to end. */
    fun clear() {
        // One that has scrolled away is still selected, and would be back with the page.
        if (!isOffered || current?.second?.isForApp() != true) return
        execute(SelectionActionDelegate.ACTION_UNSELECT)
        forget()
    }

    /** The page or its view went away, and the selection's actions with it. */
    fun forget() {
        val session = current?.first
        current = null
        isResting = false
        isDragged = false
        unpublish()
        if (session != null) toolbar?.onHideAction(session, SelectionActionDelegate.HIDE_REASON_NO_SELECTION)
    }

    /** The page moved: if it was the selection leaving the screen, it has not left yet. */
    fun onScrolled() {
        if (leaving != null) waitForIt()
    }

    /** The page is touched, or [no longer][down] is. */
    fun onTouch(down: Boolean) {
        isTouched = down
        if (!down && isDragged) waitForIt()
    }

    override fun onShowActionRequest(
        session: GeckoSession,
        selection: Selection,
    ) {
        current = session to selection
        isResting = true
        isDragged = false
        if (isOffered && selection.isForApp()) {
            // From a field straight to the page's text, Gecko says nothing of the field's having ended.
            toolbar?.onHideAction(session, SelectionActionDelegate.HIDE_REASON_NO_SELECTION)
            publish(selection)
        } else {
            unpublish()
            toolbar?.onShowActionRequest(session, selection)
        }
    }

    override fun onHideAction(
        session: GeckoSession,
        reason: Int,
    ) {
        toolbar?.onHideAction(session, reason)
        isResting = false
        isDragged = reason == SelectionActionDelegate.HIDE_REASON_ACTIVE_SELECTION
        when (reason) {
            // Dragging a handle: what to do with the text is still there when it is let go.
            SelectionActionDelegate.HIDE_REASON_ACTIVE_SELECTION -> {
                if (!isTouched && mutableSelection.value != null) waitForIt()
            }

            SelectionActionDelegate.HIDE_REASON_ACTIVE_SCROLL -> {
                if (mutableSelection.value != null) waitForIt()
            }

            SelectionActionDelegate.HIDE_REASON_INVISIBLE_SELECTION -> {
                unpublish()
            }

            else -> {
                current = null
                unpublish()
            }
        }
    }

    // Asked by a page that reads the clipboard: a small "Paste" of Android's, as in any browser on GeckoView.
    override fun onShowClipboardPermissionRequest(
        session: GeckoSession,
        permission: SelectionActionDelegate.ClipboardPermission,
    ): GeckoResult<AllowOrDeny>? = toolbar?.onShowClipboardPermissionRequest(session, permission) ?: GeckoResult.deny()

    override fun onDismissClipboardPermissionRequest(session: GeckoSession) {
        toolbar?.onDismissClipboardPermissionRequest(session)
    }

    private fun Selection.isForApp(): Boolean =
        text.isNotBlank() && flags and SelectionActionDelegate.FLAG_IS_EDITABLE == 0

    private fun publish(selected: Selection) {
        leaving?.cancel()
        leaving = null
        mutableSelection.value =
            PageSelection(
                text = selected.text,
                canSelectAll = selected.isActionAvailable(SelectionActionDelegate.ACTION_SELECT_ALL),
            )
    }

    private fun unpublish() {
        leaving?.cancel()
        leaving = null
        mutableSelection.value = null
    }

    private fun waitForIt() {
        leaving?.cancel()
        leaving =
            scope.launch {
                delay(SCROLLED_AWAY_MS)
                leaving = null
                mutableSelection.value = null
            }
    }

    private fun execute(action: String) {
        val selected = current?.second ?: return
        if (selected.isActionAvailable(action)) selected.execute(action)
    }
}

/** Longer than Gecko takes to say where a selection is after a scroll, so its actions do not blink. */
internal const val SCROLLED_AWAY_MS = 1_000L
