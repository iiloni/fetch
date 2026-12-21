package org.iloni.fetch.ui.settings

import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo

/**
 * Opens [page] of the Settings on screen as a person would: through the dock's picker on a phone,
 * or the column of pages on a wide screen.
 */
internal fun SemanticsNodeInteractionsProvider.openSettingsPage(page: SettingsPage) {
    val dock = onAllNodesWithTag(SETTINGS_PAGE_SELECTOR_TAG).fetchSemanticsNodes().isNotEmpty()
    if (dock) onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG).performClick()
    // A short window scrolls the list of pages.
    onNodeWithTag(settingsPageTag(page)).performScrollTo().performClick()
}
