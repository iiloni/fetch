package org.iloni.fetch.ui.sites

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.iloni.fetch.R
import org.iloni.fetch.browser.SiteDataManager
import org.iloni.fetch.browser.SiteInfo
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.SiteData
import org.iloni.fetch.core.engine.SiteDataScope
import org.iloni.fetch.ui.library.ClearOption
import org.iloni.fetch.ui.prompts.ActionEmphasis
import org.iloni.fetch.ui.prompts.PromptAction
import org.iloni.fetch.ui.prompts.PromptDialog

/**
 * What the open site stored, apart from its settings and their reset: [data], null until it is
 * read, and a button that asks before clearing it. In private browsing it only says when that goes.
 */
@Composable
internal fun SiteDataSection(
    site: SiteInfo,
    data: SiteData?,
    onClear: (site: String, SiteDataScope) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    var asking by rememberSaveable(site.origin) { mutableStateOf(false) }
    Column(
        modifier =
            modifier.fillMaxWidth().padding(
                start = spacing.lg,
                end = spacing.lg,
                bottom = spacing.lg,
            ),
        verticalArrangement = Arrangement.spacedBy(spacing.xxs),
    ) {
        Text(
            text = stringResource(R.string.site_data),
            style = FetchTheme.typography.body,
            color = colors.content,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            // Blank until read, so the sheet keeps its height.
            text = if (site.isPrivate) stringResource(R.string.site_data_private) else data?.cookiesLabel().orEmpty(),
            style = FetchTheme.typography.bodySmall,
            color = colors.contentMuted,
            modifier = Modifier.testTag(SITE_DATA_DETAIL_TAG),
        )
        if (!site.isPrivate) {
            Button(
                onClick = { asking = true },
                // The clear takes the site's name as the engine gave it.
                enabled = data != null,
                shape = FetchTheme.shapes.pill,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = colors.secondary,
                        contentColor = colors.destructive,
                        disabledContainerColor = colors.secondary,
                        disabledContentColor = colors.contentMuted,
                    ),
                modifier =
                    Modifier
                        .padding(top = spacing.sm)
                        .fillMaxWidth()
                        .heightIn(min = spacing.pillHeight)
                        .testTag(SITE_DATA_CLEAR_TAG),
            ) {
                Text(text = stringResource(R.string.site_data_clear), style = FetchTheme.typography.label)
            }
        }
    }
    if (asking && data != null) {
        ClearSiteDataDialog(
            site = data.site,
            onDismiss = { asking = false },
            onConfirm = { what ->
                asking = false
                onClear(data.site, what)
            },
        )
    }
}

/** Asks what to clear of [site], saying which of the two signs the user out. */
@Composable
internal fun ClearSiteDataDialog(
    site: String,
    onDismiss: () -> Unit,
    onConfirm: (SiteDataScope) -> Unit,
) {
    var selected by rememberSaveable(site) { mutableStateOf(SiteDataScope.CookiesAndStorage) }
    PromptDialog(
        title = stringResource(R.string.site_data_clear_title, site),
        body = stringResource(R.string.site_data_clear_body, site),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(SITE_DATA_DIALOG_TAG),
        actions = {
            PromptAction(stringResource(R.string.prompt_cancel), onClick = onDismiss)
            PromptAction(
                text = stringResource(R.string.site_data_clear_confirm),
                onClick = { onConfirm(selected) },
                emphasis = ActionEmphasis.Destructive,
                modifier = Modifier.testTag(SITE_DATA_CONFIRM_TAG),
            )
        },
    ) {
        Spacer(Modifier.height(FetchTheme.spacing.sm))
        Column(Modifier.selectableGroup()) {
            ClearOption(
                title = stringResource(R.string.site_data_clear_all),
                detail = stringResource(R.string.site_data_clear_all_detail, site),
                selected = selected == SiteDataScope.CookiesAndStorage,
                onSelect = { selected = SiteDataScope.CookiesAndStorage },
                modifier = Modifier.testTag(siteDataScopeTag(SiteDataScope.CookiesAndStorage)),
            )
            ClearOption(
                title = stringResource(R.string.site_data_clear_storage),
                detail = stringResource(R.string.site_data_clear_storage_detail),
                selected = selected == SiteDataScope.StorageOnly,
                onSelect = { selected = SiteDataScope.StorageOnly },
                modifier = Modifier.testTag(siteDataScopeTag(SiteDataScope.StorageOnly)),
            )
        }
    }
}

/**
 * Clears a site's data and says how it went, even if the sheet or page that asked has closed. The
 * page on screen reloads if it is of [reloadOrigin].
 */
@Composable
internal fun rememberSiteDataClearer(
    data: SiteDataManager,
    reloadOrigin: String? = null,
): (site: String, SiteDataScope) -> Unit {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current
    val haptics = FetchTheme.haptics
    return remember(data, reloadOrigin, scope, context, resources, haptics) {
        { site, what ->
            haptics.confirm()
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                withContext(NonCancellable) {
                    val cleared = data.clear(site, what, reloadOrigin)
                    val message = if (cleared) R.string.site_data_cleared else R.string.site_data_clear_failed
                    Toast.makeText(context, resources.getString(message, site), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

@Composable
internal fun SiteData.cookiesLabel(): String =
    if (cookies == 0) {
        stringResource(R.string.site_data_no_cookies)
    } else {
        pluralStringResource(R.plurals.site_data_cookies, cookies, cookies)
    }

internal const val SITE_DATA_DETAIL_TAG = "site_data_detail"
internal const val SITE_DATA_CLEAR_TAG = "site_data_clear"
internal const val SITE_DATA_DIALOG_TAG = "site_data_dialog"
internal const val SITE_DATA_CONFIRM_TAG = "site_data_confirm"

internal fun siteDataScopeTag(scope: SiteDataScope): String = "site_data_$scope"
