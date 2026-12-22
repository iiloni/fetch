package org.iloni.fetch.ui.sites

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.browser.SiteInfo
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.SitePermission
import org.iloni.fetch.core.engine.SitePermissionChoice
import org.iloni.fetch.core.engine.SitePermissionKind
import org.iloni.fetch.ui.bar.webHost
import org.iloni.fetch.ui.settings.SettingsActionRow
import org.iloni.fetch.ui.settings.SettingsDivider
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
 * page layout, dark pages and its permissions, then a reset of them all.
 */
@Composable
internal fun SiteControls(
    site: SiteInfo,
    actions: SiteActions,
    modifier: Modifier = Modifier,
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
        SettingsDivider()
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
        )
        site.permissions.forEach { permission ->
            SettingsDivider()
            SettingsSegmentedRow(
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
            )
        }
        Text(
            text = stringResource(R.string.site_permissions_footer),
            style = FetchTheme.typography.bodySmall,
            color = FetchTheme.colors.contentMuted,
            modifier =
                Modifier.padding(
                    start = FetchTheme.spacing.lg,
                    end = FetchTheme.spacing.lg,
                    bottom = FetchTheme.spacing.md,
                ),
        )
        SettingsDivider()
        SettingsActionRow(
            title = stringResource(R.string.site_reset),
            detail =
                stringResource(
                    if (site.isPrivate) R.string.site_reset_private_detail else R.string.site_reset_detail,
                ),
            onClick = { actions.onReset(site) },
            enabled = site.hasChoices,
            destructive = true,
            modifier = Modifier.testTag(SITE_RESET_TAG),
        )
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

internal fun sitePermissionTag(
    kind: SitePermissionKind,
    choice: SitePermissionChoice,
): String = "site_${kind}_$choice"
