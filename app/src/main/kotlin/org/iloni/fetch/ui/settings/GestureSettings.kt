package org.iloni.fetch.ui.settings

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BarShortcut
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.GestureChoice
import org.iloni.fetch.core.data.settings.MenuHold
import org.iloni.fetch.core.data.settings.MiniPillHold
import org.iloni.fetch.core.data.settings.PullDown
import org.iloni.fetch.core.data.settings.SideSwipe
import org.iloni.fetch.core.data.settings.SwipeDown
import org.iloni.fetch.core.data.settings.SwipeUp
import org.iloni.fetch.core.data.settings.TabCountHold
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.bar.barForm

/**
 * What the gestures on the bar and the page do (spec: Gestures), a line to each. Swiping sideways is for the
 * small bar alone where the device has no phone's bar ([hasPhoneBar]), and muted there while the bar hides instead. Holding the tab count is muted while no bar the device has
 * ([hasUnfoldedBar] too) shows one, holding the small bar while the bar hides instead of shrinking, and a swipe up
 * that is held while the same bar's swipe up has the page follow the finger. A foldable, with both bars, has a second group below for what a swipe up does unfolded, which starts as the same.
 */
@Composable
internal fun GestureSettings(
    settings: BrowserSettings,
    onChange: (change: (BarGestures) -> BarGestures) -> Unit,
    hasPhoneBar: Boolean,
    hasUnfoldedBar: Boolean,
) {
    val gestures = settings.gestures
    val forms =
        listOfNotNull(
            // The phone's pill, which it also has on its side where it is a card otherwise.
            BarForm.Pill.takeIf { hasPhoneBar },
            settings.barForm(LayoutTier.Compact).takeIf { hasPhoneBar },
            settings.barForm(LayoutTier.Expanded).takeIf { hasUnfoldedBar },
        )
    val hasTabCount = forms.any { BarAction.Tabs in settings.barButtons(it) }
    val shrinks = settings.collapseStrategy != CollapseStrategy.Hide
    // The unfolded bar can go by the choice for a hold here though this one has none.
    val holdsUnfolded =
        hasUnfoldedBar && gestures.unfoldedSwipeUpHold == null && gestures.hasSwipeUpHold(unfolded = true)
    SettingsGroup(title = stringResource(R.string.settings_gestures_title)) {
        GestureRow(
            title = R.string.settings_side_swipe,
            options = SideSwipe.entries,
            selected = gestures.sideSwipe,
            label = { it.label },
            tag = SETTINGS_SIDE_SWIPE_TAG,
            detail =
                when {
                    !hasUnfoldedBar -> null
                    hasPhoneBar && shrinks -> R.string.settings_side_swipe_both
                    hasPhoneBar -> R.string.settings_side_swipe_folded
                    shrinks -> R.string.settings_side_swipe_small
                    else -> R.string.settings_hold_mini_pill_none
                },
            enabled = hasPhoneBar || shrinks,
        ) { choice -> onChange { it.copy(sideSwipe = choice) } }
        SettingsDivider()
        GestureRow(
            title = R.string.settings_swipe_up,
            options = SwipeUp.entries,
            selected = gestures.swipeUp,
            label = { it.label },
            tag = SETTINGS_SWIPE_UP_TAG,
            detail = swipeUpDetail(gestures, unfolded = false, hasTargets = hasPhoneBar),
        ) { choice -> onChange { it.copy(swipeUp = choice) } }
        SettingsDivider()
        GestureRow(
            title = R.string.settings_swipe_up_hold,
            options = SwipeUp.entries - SwipeUp.DragToTabs,
            selected = gestures.swipeUpHold,
            label = { it.label },
            tag = SETTINGS_SWIPE_UP_HOLD_TAG,
            detail =
                when {
                    gestures.hasSwipeUpHold(unfolded = false) -> null
                    holdsUnfolded -> R.string.settings_swipe_up_hold_unfolded_only
                    else -> R.string.settings_swipe_up_hold_none
                },
            enabled = gestures.hasSwipeUpHold(unfolded = false) || holdsUnfolded,
        ) { choice -> onChange { it.copy(swipeUpHold = choice) } }
        SettingsDivider()
        GestureRow(
            title = R.string.settings_swipe_down,
            options = SwipeDown.entries,
            selected = gestures.swipeDown,
            label = { it.label },
            tag = SETTINGS_SWIPE_DOWN_TAG,
        ) { choice -> onChange { it.copy(swipeDown = choice) } }
        SettingsDivider()
        TabCountHoldRow(gestures, onChange, isThere = hasTabCount)
        SettingsDivider()
        GestureRow(
            title = R.string.settings_hold_address,
            options = BarShortcut.entries,
            selected = gestures.holdAddress,
            label = { it.label },
            tag = SETTINGS_HOLD_ADDRESS_TAG,
        ) { choice -> onChange { it.copy(holdAddress = choice) } }
        SettingsDivider()
        GestureRow(
            title = R.string.settings_double_tap_address,
            options = BarShortcut.entries,
            selected = gestures.doubleTapAddress,
            label = { it.label },
            tag = SETTINGS_DOUBLE_TAP_TAG,
            detail = R.string.settings_double_tap_delay.takeIf { gestures.doubleTapAddress != BarShortcut.Off },
        ) { choice -> onChange { it.copy(doubleTapAddress = choice) } }
        SettingsDivider()
        MenuHoldRow(gestures, onChange)
        SettingsDivider()
        GestureRow(
            title = R.string.settings_hold_mini_pill,
            options = MiniPillHold.entries,
            selected = gestures.holdMiniPill,
            label = { it.shortcut?.label ?: R.string.settings_swipe_up_edit },
            tag = SETTINGS_HOLD_MINI_PILL_TAG,
            detail = if (shrinks) R.string.settings_hold_mini_pill_detail else R.string.settings_hold_mini_pill_none,
            enabled = shrinks,
        ) { choice -> onChange { it.copy(holdMiniPill = choice) } }
        SettingsDivider()
        GestureRow(
            title = R.string.settings_pull_down,
            options = PullDown.entries,
            selected = gestures.pullDown,
            label = { it.label },
            tag = SETTINGS_PULL_DOWN_TAG,
            detail = R.string.settings_pull_down_detail,
        ) { choice -> onChange { it.copy(pullDown = choice) } }
    }
    if (hasPhoneBar && hasUnfoldedBar) UnfoldedGestures(gestures, onChange)
}

/** What a swipe up does instead on a foldable's unfolded bar. */
@Composable
private fun UnfoldedGestures(
    gestures: BarGestures,
    onChange: (change: (BarGestures) -> BarGestures) -> Unit,
) {
    val options = listOf(null) + SwipeUp.entries
    SettingsGroup(title = stringResource(R.string.settings_unfolded_gestures_title)) {
        GestureRow(
            title = R.string.settings_swipe_up,
            options = options,
            selected = gestures.unfoldedSwipeUp,
            label = { it?.label ?: R.string.settings_gesture_same },
            tag = SETTINGS_UNFOLDED_SWIPE_UP_TAG,
            // The group above says so where this one is the same.
            detail =
                swipeUpDetail(gestures, unfolded = true)
                    .takeIf { gestures.unfoldedSwipeUp != null || gestures.unfoldedSwipeUpHold != null },
        ) { choice -> onChange { it.copy(unfoldedSwipeUp = choice) } }
        SettingsDivider()
        GestureRow(
            title = R.string.settings_swipe_up_hold,
            options = options - SwipeUp.DragToTabs,
            selected = gestures.unfoldedSwipeUpHold,
            label = { it?.label ?: R.string.settings_gesture_same },
            tag = SETTINGS_UNFOLDED_SWIPE_UP_HOLD_TAG,
            detail = R.string.settings_swipe_up_hold_none.takeIf { !gestures.hasSwipeUpHold(unfolded = true) },
            enabled = gestures.hasSwipeUpHold(unfolded = true),
        ) { choice -> onChange { it.copy(unfoldedSwipeUpHold = choice) } }
    }
}

/** What holding the tab count does, muted while no bar has one. The toolbar editor's card has the same setting. */
@Composable
internal fun TabCountHoldRow(
    gestures: BarGestures,
    onChange: (change: (BarGestures) -> BarGestures) -> Unit,
    @StringRes title: Int = R.string.settings_hold_tab_count,
    tag: String = SETTINGS_HOLD_TAB_COUNT_TAG,
    isThere: Boolean = true,
) = GestureRow(
    title = title,
    options = TabCountHold.entries,
    selected = gestures.holdTabCount,
    label = { it.label },
    tag = tag,
    detail = R.string.settings_hold_tab_count_none.takeIf { !isThere },
    enabled = isThere,
) { choice -> onChange { it.copy(holdTabCount = choice) } }

/** What holding the menu button does, likewise. */
@Composable
internal fun MenuHoldRow(
    gestures: BarGestures,
    onChange: (change: (BarGestures) -> BarGestures) -> Unit,
    @StringRes title: Int = R.string.settings_hold_menu,
    tag: String = SETTINGS_HOLD_MENU_TAG,
) = GestureRow(
    title = title,
    options = MenuHold.entries,
    selected = gestures.holdMenu,
    label = { it.label },
    tag = tag,
) { choice -> onChange { it.copy(holdMenu = choice) } }

/** What dragging to the tabs is, with what a phone has further up ([hasTargets]), or where all tabs are once no swipe up shows them. */
@Composable
private fun swipeUpDetail(
    gestures: BarGestures,
    unfolded: Boolean,
    hasTargets: Boolean = false,
): Int? {
    val swipe = gestures.swipeUp(unfolded)
    return when {
        // With reduced motion nothing follows, and it opens them as letting go.
        swipe == SwipeUp.DragToTabs -> {
            when {
                FetchTheme.motion.reducedMotion -> null
                hasTargets -> R.string.settings_swipe_up_drag_targets
                else -> R.string.settings_swipe_up_drag_detail
            }
        }

        swipe.showsTabs || gestures.swipeUpHold(unfolded).showsTabs -> {
            null
        }

        else -> {
            R.string.settings_swipe_up_tabs_elsewhere
        }
    }
}

/** One gesture, or button, and its choices: a row of a [SettingsGroup]. */
@Composable
internal fun <T : GestureChoice?> GestureRow(
    @StringRes title: Int,
    options: List<T>,
    selected: T,
    label: (T) -> Int,
    tag: String,
    @StringRes detail: Int? = null,
    enabled: Boolean = true,
    onSelect: (T) -> Unit,
) {
    SettingsDropdownRow(
        title = stringResource(title),
        options = options,
        selected = selected,
        label = { stringResource(label(it)) },
        onSelect = onSelect,
        modifier = Modifier.testTag(tag),
        optionTag = { gestureChoiceTag(tag, it) },
        detail = detail?.let { stringResource(it) },
        enabled = enabled,
    )
}

@get:StringRes
private val SideSwipe.label: Int
    get() =
        when (this) {
            SideSwipe.Tabs -> R.string.settings_side_swipe_tabs
            SideSwipe.History -> R.string.settings_side_swipe_history
            SideSwipe.Off -> R.string.settings_gesture_off
        }

@get:StringRes
private val SwipeUp.label: Int
    get() =
        when (this) {
            SwipeUp.DragToTabs -> R.string.settings_drag_to_tabs
            SwipeUp.TabSwitcher -> R.string.bar_show_tabs
            SwipeUp.NewTab -> R.string.menu_new_tab
            SwipeUp.EditAddress -> R.string.settings_swipe_up_edit
            SwipeUp.ToggleRows -> R.string.settings_swipe_up_rows
            SwipeUp.Off -> R.string.settings_gesture_off
        }

@get:StringRes
private val SwipeDown.label: Int
    get() =
        when (this) {
            SwipeDown.Off -> R.string.settings_gesture_off
            SwipeDown.CollapseBar -> R.string.gesture_collapse_bar
        }

@get:StringRes
private val TabCountHold.label: Int
    get() =
        when (this) {
            TabCountHold.NewTab -> R.string.menu_new_tab
            TabCountHold.NewPrivateTab -> R.string.menu_new_private_tab
            TabCountHold.CloseTab -> R.string.menu_close_tab
            TabCountHold.SwitchMode -> R.string.settings_hold_tab_count_mode
            TabCountHold.Off -> R.string.settings_gesture_off
        }

@get:StringRes
private val BarShortcut.label: Int
    get() =
        when (this) {
            BarShortcut.Off -> R.string.settings_gesture_off
            BarShortcut.CopyAddress -> R.string.gesture_copy_address
            BarShortcut.Reload -> R.string.menu_reload
            BarShortcut.Bookmarks -> R.string.menu_bookmarks
            BarShortcut.History -> R.string.menu_history
            BarShortcut.Share -> R.string.menu_share
            BarShortcut.DesktopSite -> R.string.menu_desktop
            BarShortcut.Home -> R.string.action_home
        }

@get:StringRes
private val MenuHold.label: Int
    get() =
        when (this) {
            MenuHold.NewTab -> R.string.menu_new_tab
            MenuHold.ToggleRows -> R.string.settings_swipe_up_rows
            else -> shortcut?.label ?: R.string.settings_gesture_off
        }

@get:StringRes
private val PullDown.label: Int
    get() =
        when (this) {
            PullDown.Off -> R.string.settings_gesture_off
            PullDown.Refresh -> R.string.pull_refresh
        }

internal const val SETTINGS_SIDE_SWIPE_TAG = "settings_side_swipe"
internal const val SETTINGS_SWIPE_UP_TAG = "settings_swipe_up"
internal const val SETTINGS_SWIPE_UP_HOLD_TAG = "settings_swipe_up_hold"
internal const val SETTINGS_SWIPE_DOWN_TAG = "settings_swipe_down"
internal const val SETTINGS_UNFOLDED_SWIPE_UP_TAG = "settings_unfolded_swipe_up"
internal const val SETTINGS_UNFOLDED_SWIPE_UP_HOLD_TAG = "settings_unfolded_swipe_up_hold"
internal const val SETTINGS_HOLD_TAB_COUNT_TAG = "settings_hold_tab_count"
internal const val SETTINGS_HOLD_ADDRESS_TAG = "settings_hold_address"
internal const val SETTINGS_DOUBLE_TAP_TAG = "settings_double_tap"
internal const val SETTINGS_HOLD_MENU_TAG = "settings_hold_menu"
internal const val SETTINGS_HOLD_MINI_PILL_TAG = "settings_hold_mini_pill"
internal const val SETTINGS_PULL_DOWN_TAG = "settings_pull_down"

/** One [choice] of the gesture whose row is tagged [row]; null is doing the same as elsewhere. */
internal fun gestureChoiceTag(
    row: String,
    choice: GestureChoice?,
) = "${row}_${choice?.id ?: "same"}"
