package org.iloni.fetch.ui.sites

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import org.iloni.fetch.R
import org.iloni.fetch.browser.SiteInfo
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.SitePermission
import org.iloni.fetch.core.engine.SitePermissionChoice
import org.iloni.fetch.core.engine.SitePermissionKind
import org.iloni.fetch.ui.bar.webHost
import org.iloni.fetch.ui.settings.SettingsDropdownRow
import org.iloni.fetch.ui.settings.SettingsSegmentedRow

/** What the controls of one site change. */
@Immutable
internal class SiteActions(
    /** Desktop (true) or mobile (false) pages, or null to follow the screen. */
    val onDesktop: (SiteInfo, Boolean?) -> Unit,
    /** Darkened pages or never, or null to follow Settings. */
    val onDark: (SiteInfo, Boolean?) -> Unit,
    val onPermission: (SiteInfo, SitePermission, SitePermissionChoice) -> Unit,
    val onReset: (SiteInfo) -> Unit,
)

/**
 * Everything that can be chosen for one site, each with the option of having no choice first: the
 * page layout, dark pages and its permissions, then a reset of them all. [isDarkPaused] says that no
 * page is darkened for now, as the app is light; without [isDarkEnabled] the choice only shows.
 */
@Composable
internal fun SiteControls(
    site: SiteInfo,
    actions: SiteActions,
    modifier: Modifier = Modifier,
    isDarkPaused: Boolean = false,
    isDarkEnabled: Boolean = true,
) {
    Column(modifier.fillMaxWidth()) {
        SettingsSegmentedRow(
            title = stringResource(R.string.site_layout),
            options = OVERRIDES,
            selected = site.desktop,
            label = { desktop ->
                stringResource(
                    when (desktop) {
                        null -> R.string.site_automatic
                        false -> R.string.site_layout_mobile
                        true -> R.string.site_layout_desktop
                    },
                )
            },
            onSelect = { actions.onDesktop(site, it) },
            optionTag = ::siteLayoutTag,
        )
        SettingsSegmentedRow(
            title = stringResource(R.string.site_dark),
            options = OVERRIDES,
            selected = site.dark,
            label = { dark ->
                stringResource(
                    when (dark) {
                        null -> R.string.site_automatic
                        false -> R.string.site_dark_off
                        true -> R.string.site_dark_on
                    },
                )
            },
            onSelect = { actions.onDark(site, it) },
            optionTag = ::siteDarkTag,
            detail = if (isDarkPaused) stringResource(R.string.site_dark_paused) else null,
            enabled = isDarkEnabled,
        )
        SitePermissionsSection(site, actions)
        ResetButton(
            onClick = { actions.onReset(site) },
            enabled = site.hasChoices,
            modifier = Modifier.padding(horizontal = FetchTheme.spacing.lg, vertical = FetchTheme.spacing.md),
        )
    }
}

/** Everything the site can be allowed or refused, on one card. */
@Composable
private fun SitePermissionsSection(
    site: SiteInfo,
    actions: SiteActions,
) {
    val spacing = FetchTheme.spacing
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.lg, vertical = spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Text(
            text = stringResource(R.string.site_permissions),
            style = FetchTheme.typography.body,
            color = FetchTheme.colors.content,
            modifier = Modifier.semantics { heading() },
        )
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    // As the tracks of the controls above it.
                    .clip(FetchTheme.shapes.pill)
                    .background(FetchTheme.colors.secondary),
        ) {
            site.permissions.forEach { permission ->
                key(permission.kind, permission.thirdPartyUrl) {
                    SettingsDropdownRow(
                        title = permission.title,
                        options = SitePermissionChoice.entries,
                        selected = permission.choice,
                        label = { choice ->
                            stringResource(
                                when (choice) {
                                    SitePermissionChoice.Ask -> R.string.site_ask
                                    SitePermissionChoice.Allow -> R.string.site_allow
                                    SitePermissionChoice.Block -> R.string.site_block
                                },
                            )
                        },
                        onSelect = { actions.onPermission(site, permission, it) },
                        optionTag = { choice -> sitePermissionTag(permission.kind, choice) },
                        modifier = Modifier.testTag(sitePermissionRowTag(permission.kind)),
                    )
                }
            }
        }
    }
}

@Composable
private fun ResetButton(
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = FetchTheme.shapes.pill,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = colors.secondary,
                contentColor = colors.destructive,
                disabledContainerColor = colors.secondary,
                disabledContentColor = colors.contentMuted,
            ),
        modifier = modifier.fillMaxWidth().heightIn(min = FetchTheme.spacing.pillHeight).testTag(SITE_RESET_TAG),
    ) {
        Text(text = stringResource(R.string.site_reset), style = FetchTheme.typography.label)
    }
}

/** The permission's name, as a setting. */
internal val SitePermission.title: String
    @Composable get() =
        when (kind) {
            SitePermissionKind.Location -> stringResource(R.string.site_location)
            SitePermissionKind.Notifications -> stringResource(R.string.site_notifications)
            SitePermissionKind.Camera -> stringResource(R.string.site_camera)
            SitePermissionKind.Microphone -> stringResource(R.string.site_microphone)
            SitePermissionKind.PersistentStorage -> stringResource(R.string.site_persistent_storage)
            SitePermissionKind.ProtectedMedia -> stringResource(R.string.site_protected_media)
            SitePermissionKind.Autoplay -> stringResource(R.string.site_autoplay)
            SitePermissionKind.StorageAccess -> storageAccessTitle(thirdPartyUrl)
            SitePermissionKind.LocalNetwork -> stringResource(R.string.site_local_network)
            SitePermissionKind.LocalDevice -> stringResource(R.string.site_local_device)
        }

@Composable
private fun storageAccessTitle(thirdPartyUrl: String?): String {
    val host = thirdPartyUrl?.let(::webHost) ?: return stringResource(R.string.site_storage_access_unknown)
    return stringResource(R.string.site_storage_access, host)
}

/** The site as people know it; an insecure one keeps its scheme, as `https` is a site of its own. */
internal val SiteInfo.displayName: String get() = origin.removePrefix("https://")

private val OVERRIDES = listOf(null, false, true)

internal const val SITE_RESET_TAG = "site_reset"

internal fun siteLayoutTag(desktop: Boolean?): String = "site_layout_$desktop"

internal fun siteDarkTag(dark: Boolean?): String = "site_dark_$dark"

internal fun sitePermissionRowTag(kind: SitePermissionKind): String = "site_$kind"

internal fun sitePermissionTag(
    kind: SitePermissionKind,
    choice: SitePermissionChoice,
): String = "site_${kind}_$choice"
