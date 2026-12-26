package org.iloni.fetch.ui.tabs

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import org.iloni.fetch.BuildConfig
import org.iloni.fetch.R

/**
 * The motions to compare for [OtherCards], in Fetch Dev alone, until one is chosen (FET-162). Then this file goes, with
 * its row in Settings and its strings, and [TabSwitcherTransition] has the chosen one's numbers.
 */
internal object OtherCardsTrial {
    /** Asked by whoever uses the rest of this, as a constant: a release of another channel is then built without it. */
    const val IS_OFFERED = BuildConfig.FLAVOR == "dev"

    /** Never stored. The next page that a finger takes goes by it. */
    var choice by mutableStateOf(OtherCardsChoice.Grow)
}

internal enum class OtherCardsChoice(
    @param:StringRes val label: Int,
    /** Null has the cards zoom with the page, as they do on the other channels. */
    val cards: OtherCards?,
) {
    Grow(R.string.settings_other_cards_grow, OtherCards(scale = 1.08f, rise = 24.dp, doneAt = 0.75f)),
    Rise(R.string.settings_other_cards_rise, OtherCards(scale = 0.94f, rise = 24.dp, doneAt = 0.75f)),
    Still(R.string.settings_other_cards_still, OtherCards(scale = 1f, rise = 0.dp, doneAt = 0.75f)),
    Today(R.string.settings_other_cards_today, null),
}
