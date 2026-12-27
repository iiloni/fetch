package org.iloni.fetch.ui.tabs

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.ui.prompts.ActionEmphasis
import org.iloni.fetch.ui.prompts.PromptAction
import org.iloni.fetch.ui.prompts.PromptDialog

/**
 * Asked before several tabs close with [pinned] ones among them, or before one that is pinned does as a selection:
 * those are meant to stay, so the others can go without them.
 */
@Composable
internal fun ClosePinnedTabsDialog(
    count: Int,
    pinned: Int,
    isPrivate: Boolean,
    onClose: () -> Unit,
    onCloseOthers: () -> Unit,
    onDismiss: () -> Unit,
) {
    val others = count > pinned
    val said =
        when {
            others -> pluralStringResource(R.plurals.tabs_close_pinned_body, pinned, pinned)
            else -> pluralStringResource(R.plurals.tabs_close_pinned_only_body, pinned)
        }
    val gone = stringResource(R.string.tabs_close_private_body).takeIf { isPrivate }
    PromptDialog(
        title = pluralStringResource(R.plurals.tabs_close_pinned_title, count, count),
        body = listOfNotNull(said, gone).joinToString(" "),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(TAB_CLOSE_PINNED_DIALOG_TAG),
        actions = {
            PromptAction(stringResource(R.string.tab_group_cancel), onDismiss)
            if (others) {
                PromptAction(
                    text = stringResource(R.string.tabs_close_keep_pinned),
                    onClick = onCloseOthers,
                    modifier = Modifier.testTag(TAB_CLOSE_KEEP_PINNED_TAG),
                )
            }
            PromptAction(
                text = stringResource(R.string.tabs_bulk_close),
                onClick = onClose,
                modifier = Modifier.testTag(TAB_CLOSE_PINNED_CONFIRM_TAG),
                emphasis = ActionEmphasis.Destructive,
            )
        },
    )
}

const val TAB_CLOSE_PINNED_DIALOG_TAG = "tab_close_pinned_dialog"
const val TAB_CLOSE_KEEP_PINNED_TAG = "tab_close_keep_pinned"
const val TAB_CLOSE_PINNED_CONFIRM_TAG = "tab_close_pinned_confirm"
