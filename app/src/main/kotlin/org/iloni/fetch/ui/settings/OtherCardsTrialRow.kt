package org.iloni.fetch.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.ui.tabs.OtherCardsChoice
import org.iloni.fetch.ui.tabs.OtherCardsTrial

/** The choice between the motions of [OtherCardsTrial], in Fetch Dev alone. */
@Composable
internal fun OtherCardsTrialRow() {
    SettingsGroup {
        SettingsDropdownRow(
            title = stringResource(R.string.settings_other_cards),
            options = OtherCardsChoice.entries,
            selected = OtherCardsTrial.choice,
            label = { stringResource(it.label) },
            onSelect = { OtherCardsTrial.choice = it },
            modifier = Modifier.testTag(SETTINGS_OTHER_CARDS_TAG),
            optionTag = ::otherCardsTag,
            detail = stringResource(R.string.settings_other_cards_detail),
        )
    }
}

internal const val SETTINGS_OTHER_CARDS_TAG = "settings_other_cards"

internal fun otherCardsTag(choice: OtherCardsChoice) = "${SETTINGS_OTHER_CARDS_TAG}_${choice.name}"
