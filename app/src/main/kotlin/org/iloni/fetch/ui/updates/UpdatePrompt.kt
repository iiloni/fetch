package org.iloni.fetch.ui.updates

import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.prompts.ActionEmphasis
import org.iloni.fetch.ui.prompts.PromptAction
import org.iloni.fetch.ui.prompts.PromptDialog
import org.iloni.fetch.updates.AppUpdater
import org.iloni.fetch.updates.AvailableUpdate

/**
 * Over the browser, once per release the launch check finds: "Update available", with Later and
 * View update, which [onViewUpdate] answers by opening Settings on the Updates page. Held back
 * while [enabled] is false (Settings open, picture-in-picture) and shown when it is true again.
 */
@Composable
fun UpdatePromptHost(
    updater: AppUpdater,
    enabled: Boolean,
    onViewUpdate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val announcement by updater.announcement.collectAsStateWithLifecycle()
    val update = announcement ?: return
    if (!enabled) return
    UpdateAvailableDialog(
        update = update,
        onLater = updater::announced,
        onView = {
            updater.announced()
            onViewUpdate()
        },
        modifier = modifier,
    )
}

/** "Update available": the version and its download size, Later and View update. */
@Composable
fun UpdateAvailableDialog(
    update: AvailableUpdate,
    onLater: () -> Unit,
    onView: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptics = FetchTheme.haptics
    PromptDialog(
        title = stringResource(R.string.updates_prompt_title),
        onDismissRequest = onLater,
        modifier = modifier.testTag(UPDATE_PROMPT_TAG),
        body =
            stringResource(
                R.string.updates_prompt_body,
                update.version,
                Formatter.formatShortFileSize(context, update.apk.size),
            ),
        actions = {
            PromptAction(
                text = stringResource(R.string.updates_prompt_later),
                onClick = onLater,
                modifier = Modifier.testTag(UPDATE_PROMPT_LATER_TAG),
            )
            PromptAction(
                text = stringResource(R.string.updates_prompt_view),
                emphasis = ActionEmphasis.Primary,
                onClick = {
                    haptics.confirm()
                    onView()
                },
                modifier = Modifier.testTag(UPDATE_PROMPT_VIEW_TAG),
            )
        },
    )
}

const val UPDATE_PROMPT_TAG = "update_prompt"
internal const val UPDATE_PROMPT_LATER_TAG = "update_prompt_later"
internal const val UPDATE_PROMPT_VIEW_TAG = "update_prompt_view"
