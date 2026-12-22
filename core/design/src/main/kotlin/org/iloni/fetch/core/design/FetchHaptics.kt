package org.iloni.fetch.core.design

import androidx.compose.runtime.Immutable
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType

/**
 * What a haptic means. Components ask for an intent, never a raw pattern, so the app's
 * touch feel is tuned in one place (ADR 0002). Every intent is a short, crisp click or tick;
 * nothing buzzes.
 */
enum class FetchHapticIntent(
    val type: HapticFeedbackType,
) {
    /** A drag on the pill crossed the point where it will snap to a new state. */
    PillSnap(HapticFeedbackType.GestureThresholdActivate),

    /** A gesture held in place turned into its stronger form: a pull that will now hard refresh. */
    HoldArm(HapticFeedbackType.LongPress),

    /** A swipe on the pill moved to the adjacent tab. */
    TabSwitch(HapticFeedbackType.SegmentTick),

    /** A dragged item took another place among its neighbors; light, as a drag passes several. */
    ItemMove(HapticFeedbackType.SegmentFrequentTick),

    /** A sheet, menu or the tab switcher settled open. */
    SheetOpen(HapticFeedbackType.ContextClick),

    /** An action completed: a shortcut pinned, a tab restored. */
    Confirm(HapticFeedbackType.Confirm),

    /** An action was refused: nothing to go back to, a gesture cancelled. */
    Reject(HapticFeedbackType.Reject),
}

/**
 * Fetch's haptics, played through Compose's [HapticFeedback], which maps each type onto
 * `View.performHapticFeedback` with the platform's fallbacks for older releases and honors
 * the system's touch feedback setting. [FetchTheme] provides one bound to the current view.
 */
@Immutable
class FetchHaptics(
    private val feedback: HapticFeedback,
) {
    fun perform(intent: FetchHapticIntent) = feedback.performHapticFeedback(intent.type)

    fun pillSnap() = perform(FetchHapticIntent.PillSnap)

    fun holdArm() = perform(FetchHapticIntent.HoldArm)

    fun tabSwitch() = perform(FetchHapticIntent.TabSwitch)

    fun itemMove() = perform(FetchHapticIntent.ItemMove)

    fun sheetOpen() = perform(FetchHapticIntent.SheetOpen)

    fun confirm() = perform(FetchHapticIntent.Confirm)

    fun reject() = perform(FetchHapticIntent.Reject)
}
