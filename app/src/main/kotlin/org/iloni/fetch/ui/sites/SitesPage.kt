package org.iloni.fetch.ui.sites

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.flowOf
import org.iloni.fetch.R
import org.iloni.fetch.browser.SiteInfo
import org.iloni.fetch.browser.SiteSettings
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.SitePermissionChoice
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryRow
import org.iloni.fetch.ui.prompts.ActionEmphasis
import org.iloni.fetch.ui.prompts.PromptAction
import org.iloni.fetch.ui.prompts.PromptDialog
import org.iloni.fetch.ui.settings.SettingsActionRow
import org.iloni.fetch.ui.settings.SettingsDivider
import org.iloni.fetch.ui.settings.SettingsGroup

/**
 * Settings' Sites page over [settings]: every site with a choice or permission of its own, each
 * opening its controls in place. Changes apply from a site's next page, so nothing behind Settings
 * reloads.
 */
@Composable
fun SitesPageHost(
    settings: SiteSettings,
    modifier: Modifier = Modifier,
) {
    val haptics = FetchTheme.haptics
    val sites by remember(settings) { settings.sites() }.collectAsStateWithLifecycle(initialValue = null)
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    // Followed by itself, as the open site stays listed after its last choice is taken back, and
    // shows what it has asked for without an answer.
    val openedSite by remember(settings, opened) {
        opened?.let { settings.site(it, isPrivate = false) } ?: flowOf(null)
    }.collectAsStateWithLifecycle(initialValue = null)
    val actions =
        remember(settings, haptics) {
            SiteActions(
                onDesktop = { site, desktop -> settings.setDesktop(site, desktop) },
                onDark = settings::setDark,
                onPermission = settings::setPermission,
                onReset = { site ->
                    haptics.confirm()
                    opened = null
                    settings.reset(site)
                },
            )
        }
    SitesPage(
        sites = sites,
        opened = openedSite?.takeIf { it.origin == opened },
        onOpen = { site -> opened = site?.origin },
        actions = actions,
        onResetAll = {
            haptics.confirm()
            opened = null
            settings.resetAll()
        },
        modifier = modifier,
    )
}

/** [sites] is null until they are read. [opened] is the one showing its controls, listed or not. */
@Composable
internal fun SitesPage(
    sites: List<SiteInfo>?,
    opened: SiteInfo?,
    onOpen: (SiteInfo?) -> Unit,
    actions: SiteActions,
    onResetAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (sites == null) return
    var confirming by rememberSaveable { mutableStateOf(false) }
    val listed = withOpened(sites, opened)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xl)) {
        SettingsGroup(footer = stringResource(R.string.sites_footer)) {
            if (listed.isEmpty()) {
                Text(
                    text = stringResource(R.string.sites_empty),
                    style = FetchTheme.typography.body,
                    color = FetchTheme.colors.contentMuted,
                    modifier = Modifier.padding(FetchTheme.spacing.lg).testTag(SITES_EMPTY_TAG),
                )
            }
            listed.forEachIndexed { index, site ->
                key(site.origin) {
                    if (index > 0) SettingsDivider()
                    SiteRow(site, isOpen = site.origin == opened?.origin, onOpen, actions)
                }
            }
        }
        if (sites.isNotEmpty()) {
            SettingsGroup {
                SettingsActionRow(
                    title = stringResource(R.string.sites_reset_all),
                    detail = stringResource(R.string.sites_reset_all_detail),
                    onClick = { confirming = true },
                    destructive = true,
                    modifier = Modifier.testTag(SITES_RESET_ALL_TAG),
                )
            }
        }
    }
    if (confirming) {
        PromptDialog(
            title = stringResource(R.string.sites_reset_all_title),
            body = stringResource(R.string.sites_reset_all_body),
            onDismissRequest = { confirming = false },
            actions = {
                PromptAction(stringResource(R.string.prompt_cancel), onClick = { confirming = false })
                PromptAction(
                    text = stringResource(R.string.sites_reset_all_confirm),
                    onClick = {
                        confirming = false
                        onResetAll()
                    },
                    emphasis = ActionEmphasis.Destructive,
                    modifier = Modifier.testTag(SITES_RESET_ALL_CONFIRM_TAG),
                )
            },
        )
    }
}

@Composable
private fun SiteRow(
    site: SiteInfo,
    isOpen: Boolean,
    onOpen: (SiteInfo?) -> Unit,
    actions: SiteActions,
) {
    val motion = FetchTheme.motion
    val state = stringResource(if (isOpen) R.string.sites_expanded else R.string.sites_collapsed)
    LibraryRow(
        title = site.displayName,
        subtitle = site.summary(),
        url = site.origin,
        onClick = { onOpen(site.takeUnless { isOpen }) },
        modifier = Modifier.semantics { stateDescription = state }.testTag(siteRowTag(site.origin)),
        trailing = {
            Icon(
                imageVector = if (isOpen) FetchIcons.ChevronUp else FetchIcons.ChevronDown,
                contentDescription = null,
                tint = FetchTheme.colors.contentMuted,
                modifier = Modifier.padding(horizontal = FetchTheme.spacing.md).size(CHEVRON_SIZE),
            )
        },
    )
    AnimatedVisibility(
        visible = isOpen,
        enter = fadeIn(motion.quick()) + expandVertically(motion.quick()),
        exit = fadeOut(motion.quick()) + shrinkVertically(motion.quick()),
    ) {
        // Settings is drawn in the app's theme. Choices can still be made, for when it is dark.
        SiteControls(site, actions, isDarkPaused = !FetchTheme.colors.isDark)
    }
}

/** What was chosen for the site, in a line. */
@Composable
private fun SiteInfo.summary(): String =
    buildList {
        desktop?.let {
            add(stringResource(if (it) R.string.sites_summary_desktop else R.string.sites_summary_mobile))
        }
        dark?.let { add(stringResource(if (it) R.string.sites_summary_dark else R.string.sites_summary_not_dark)) }
        answeredPermissions.forEach { permission ->
            val allowed = permission.choice == SitePermissionChoice.Allow
            add(
                stringResource(
                    if (allowed) R.string.sites_summary_allowed else R.string.sites_summary_blocked,
                    permission.title,
                ),
            )
        }
    }.joinToString().ifEmpty { stringResource(R.string.sites_summary_none) }

/** [sites] with [opened] as it is now, in its place even when it has no choice left. */
private fun withOpened(
    sites: List<SiteInfo>,
    opened: SiteInfo?,
): List<SiteInfo> {
    if (opened == null) return sites
    return (sites.filterNot { it.origin == opened.origin } + opened).sortedWith(SiteInfo.byName)
}

private val CHEVRON_SIZE = 20.dp

internal const val SITES_EMPTY_TAG = "sites_empty"
internal const val SITES_RESET_ALL_TAG = "sites_reset_all"
internal const val SITES_RESET_ALL_CONFIRM_TAG = "sites_reset_all_confirm"

internal fun siteRowTag(origin: String): String = "site_row_$origin"
