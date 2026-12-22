package org.iloni.fetch.ui.settings

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.AddressShortcut
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.GestureChoice
import org.iloni.fetch.core.data.settings.SideSwipe
import org.iloni.fetch.core.data.settings.SwipeUp
import org.iloni.fetch.core.data.settings.TabCountHold
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.bar.barForm

/**
 * What the gestures on the bar and the page do (spec: Gestures), a line to each. Swiping sideways is
 * only there on a device that [hasPhoneBar], and holding the tab count is muted while no bar the device has
 * ([hasUnfoldedBar] too) shows one.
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
            BarForm.Pill.takeIf { hasPhoneBar },
            barForm(LayoutTier.Expanded, settings.expandedBarStyle).takeIf { hasUnfoldedBar },
        )
    val hasTabCount = forms.any { BarAction.Tabs in settings.barButtons(it) }
    SettingsGroup(title = stringResource(R.string.settings_gestures_title)) {
        if (hasPhoneBar) {
            GestureRow(
                title = R.string.settings_side_swipe,
                options = SideSwipe.entries,
                selected = gestures.sideSwipe,
                label = { it.label },
                tag = SETTINGS_SIDE_SWIPE_TAG,
                detail = R.string.settings_side_swipe_folded.takeIf { hasUnfoldedBar },
            ) { choice -> onChange { it.copy(sideSwipe = choice) } }
            SettingsDivider()
        }
        GestureRow(
            title = R.string.settings_swipe_up,
            options = SwipeUp.entries,
            selected = gestures.swipeUp,
            label = { it.label },
            tag = SETTINGS_SWIPE_UP_TAG,
            detail = R.string.settings_swipe_up_tabs_elsewhere.takeIf { gestures.swipeUp != SwipeUp.TabSwitcher },
        ) { choice -> onChange { it.copy(swipeUp = choice) } }
        SettingsDivider()
        GestureRow(
            title = R.string.settings_hold_tab_count,
            options = TabCountHold.entries,
            selected = gestures.holdTabCount,
            label = { it.label },
            tag = SETTINGS_HOLD_TAB_COUNT_TAG,
            detail = R.string.settings_hold_tab_count_none.takeIf { !hasTabCount },
            enabled = hasTabCount,
        ) { choice -> onChange { it.copy(holdTabCount = choice) } }
        SettingsDivider()
        GestureRow(
            title = R.string.settings_hold_address,
            options = AddressShortcut.entries,
            selected = gestures.holdAddress,
            label = { it.label },
            tag = SETTINGS_HOLD_ADDRESS_TAG,
        ) { choice -> onChange { it.copy(holdAddress = choice) } }
        SettingsDivider()
        GestureRow(
            title = R.string.settings_double_tap_address,
            options = AddressShortcut.entries,
            selected = gestures.doubleTapAddress,
            label = { it.label },
            tag = SETTINGS_DOUBLE_TAP_TAG,
            detail = R.string.settings_double_tap_delay.takeIf { gestures.doubleTapAddress != AddressShortcut.Off },
        ) { choice -> onChange { it.copy(doubleTapAddress = choice) } }
        SettingsDivider()
        SettingsSwitchRow(
            title = stringResource(R.string.settings_pull_to_refresh),
            detail = stringResource(R.string.settings_pull_to_refresh_detail),
            checked = gestures.pullToRefresh,
            onCheckedChange = { enabled -> onChange { it.copy(pullToRefresh = enabled) } },
            modifier = Modifier.testTag(SETTINGS_PULL_TO_REFRESH_TAG),
        )
    }
}

@Composable
private fun <T : GestureChoice> GestureRow(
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
            SwipeUp.TabSwitcher -> R.string.bar_show_tabs
            SwipeUp.NewTab -> R.string.menu_new_tab
            SwipeUp.EditAddress -> R.string.settings_swipe_up_edit
            SwipeUp.Off -> R.string.settings_gesture_off
        }

@get:StringRes
private val TabCountHold.label: Int
    get() =
        when (this) {
            TabCountHold.NewTab -> R.string.menu_new_tab
            TabCountHold.NewPrivateTab -> R.string.menu_new_private_tab
            TabCountHold.CloseTab -> R.string.menu_close_tab
            TabCountHold.SwitchMode -> R.string.settings_hold_tab_count_mode
        }

@get:StringRes
private val AddressShortcut.label: Int
    get() =
        when (this) {
            AddressShortcut.Off -> R.string.settings_gesture_off
            AddressShortcut.CopyAddress -> R.string.gesture_copy_address
            AddressShortcut.Reload -> R.string.menu_reload
            AddressShortcut.Bookmarks -> R.string.menu_bookmarks
            AddressShortcut.History -> R.string.menu_history
            AddressShortcut.Share -> R.string.menu_share
            AddressShortcut.DesktopSite -> R.string.menu_desktop
        }

internal const val SETTINGS_SIDE_SWIPE_TAG = "settings_side_swipe"
internal const val SETTINGS_SWIPE_UP_TAG = "settings_swipe_up"
internal const val SETTINGS_HOLD_TAB_COUNT_TAG = "settings_hold_tab_count"
internal const val SETTINGS_HOLD_ADDRESS_TAG = "settings_hold_address"
internal const val SETTINGS_DOUBLE_TAP_TAG = "settings_double_tap"
internal const val SETTINGS_PULL_TO_REFRESH_TAG = "settings_pull_to_refresh"

/** One [choice] of the gesture whose row is tagged [row]. */
internal fun gestureChoiceTag(
    row: String,
    choice: GestureChoice,
) = "${row}_${choice.id}"
