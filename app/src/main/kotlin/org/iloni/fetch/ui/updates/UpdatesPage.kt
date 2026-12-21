package org.iloni.fetch.ui.updates

import android.content.ActivityNotFoundException
import android.text.format.DateUtils
import android.text.format.Formatter
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.settings.AboutInfo
import org.iloni.fetch.ui.settings.SettingsDivider
import org.iloni.fetch.ui.settings.SettingsGroup
import org.iloni.fetch.ui.settings.SettingsInfoRow
import org.iloni.fetch.updates.AndroidUpdateInstaller
import org.iloni.fetch.updates.AppUpdater
import org.iloni.fetch.updates.AvailableUpdate
import org.iloni.fetch.updates.ReleaseNotes
import org.iloni.fetch.updates.UpdateProblem
import org.iloni.fetch.updates.UpdateState
import org.iloni.fetch.updates.UpdateUrls

/**
 * Settings' Updates page bound to [updater] and Android's installer. If Fetch may not install
 * apps yet, Install opens the system's "install unknown apps" screen and carries on with the
 * install once the user comes back having allowed it. [onOpenLink] opens GitHub's release pages.
 */
@Composable
fun UpdatesHost(
    updater: AppUpdater,
    installed: AboutInfo,
    onOpenLink: (url: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by updater.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val currentUpdater by rememberUpdatedState(updater)
    val currentContext by rememberUpdatedState(context)
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            // The screen's result code says nothing; whether Fetch may install now does. It may,
            // so this installer never needs to ask again.
            currentUpdater.onPermissionResult(AndroidUpdateInstaller(currentContext) {})
        }
    val installer =
        remember(context, permission) {
            AndroidUpdateInstaller(context) { intent ->
                try {
                    permission.launch(intent)
                } catch (error: ActivityNotFoundException) {
                    Log.w(LOG_TAG, "No screen to allow installing apps", error)
                }
            }
        }
    UpdatesPage(
        state = state,
        installed = installed,
        onCheck = updater::check,
        onDownload = updater::download,
        onCancel = updater::cancel,
        onInstall = { updater.install(installer) },
        onOpenLink = onOpenLink,
        modifier = modifier,
    )
}

/**
 * The Updates page for [state], laid out as Catch's and Throw's are: a status card with the
 * step that comes next as a full-width button, what the release brings, and the installed
 * version beside the channel's releases.
 */
@Composable
fun UpdatesPage(
    state: UpdateState,
    installed: AboutInfo,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
    onOpenLink: (url: String) -> Unit,
    modifier: Modifier = Modifier,
    nowMs: Long = System.currentTimeMillis(),
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xl)) {
        StatusCard(state, installed, onCheck, onDownload, onCancel, onInstall, onOpenLink, nowMs)
        state.update?.let { update -> WhatsNew(update, onOpenLink) }
        SettingsGroup(title = stringResource(R.string.updates_version_title)) {
            SettingsInfoRow(
                label = stringResource(R.string.updates_installed),
                value = "${installed.versionName} (${installed.versionCode})",
                modifier = Modifier.testTag(UPDATES_INSTALLED_TAG),
            )
            SettingsDivider()
            SettingsInfoRow(
                label = stringResource(R.string.updates_channel),
                value = stringResource(installed.channel.labelRes ?: R.string.settings_channel_stable),
            )
            SettingsDivider()
            SettingsInfoRow(
                label = stringResource(R.string.updates_all_releases),
                value = UpdateUrls.RELEASES_PAGE.substringAfter("://"),
                onClick = { onOpenLink(UpdateUrls.RELEASES_PAGE) },
                modifier = Modifier.testTag(UPDATES_RELEASES_TAG),
            )
        }
    }
}

/** What the card says and offers in each state. */
private class Status(
    val icon: ImageVector,
    val title: String,
    val detail: String?,
    val problem: String? = null,
    val progress: Float? = null,
    val indeterminate: Boolean = false,
    val primary: Pair<String, () -> Unit>? = null,
    val primaryIcon: ImageVector? = null,
    val primaryEnabled: Boolean = true,
    val hint: Boolean = false,
    val secondary: Pair<String, () -> Unit>? = null,
    val secondaryIcon: ImageVector? = null,
    val secondaryTag: String = UPDATES_SECONDARY_TAG,
)

@Composable
private fun StatusCard(
    state: UpdateState,
    installed: AboutInfo,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
    onOpenLink: (url: String) -> Unit,
    nowMs: Long,
) {
    val context = LocalContext.current

    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    val check = stringResource(R.string.updates_check) to onCheck
    val status =
        when (state) {
            UpdateState.Unsupported -> {
                Status(
                    icon = FetchIcons.Info,
                    title = stringResource(R.string.updates_unsupported_title),
                    detail = stringResource(R.string.updates_unsupported_detail),
                    secondary =
                        stringResource(R.string.updates_open_releases) to { onOpenLink(UpdateUrls.RELEASES_PAGE) },
                    secondaryIcon = FetchIcons.ArrowForward,
                )
            }

            UpdateState.Idle -> {
                Status(
                    icon = FetchIcons.Update,
                    title = stringResource(R.string.updates_idle_title),
                    detail = stringResource(R.string.updates_idle_detail),
                    primary = check,
                    primaryIcon = FetchIcons.Refresh,
                )
            }

            UpdateState.Checking -> {
                Status(
                    icon = FetchIcons.Update,
                    title = stringResource(R.string.updates_checking_title),
                    detail = stringResource(R.string.updates_checking_detail),
                    indeterminate = true,
                    primary = stringResource(R.string.updates_checking) to onCheck,
                    primaryIcon = FetchIcons.Refresh,
                    primaryEnabled = false,
                )
            }

            is UpdateState.UpToDate -> {
                Status(
                    icon = FetchIcons.Check,
                    title = stringResource(R.string.updates_up_to_date_title),
                    detail =
                        stringResource(
                            R.string.updates_up_to_date_detail,
                            installed.versionName,
                            DateUtils
                                .getRelativeTimeSpanString(state.checkedAtMs, nowMs, DateUtils.MINUTE_IN_MILLIS)
                                .toString()
                                .replaceFirstChar { it.lowercaseChar() },
                        ),
                    secondary = check,
                    secondaryIcon = FetchIcons.Refresh,
                )
            }

            is UpdateState.Available -> {
                Status(
                    icon = FetchIcons.Update,
                    title = stringResource(R.string.updates_available_title, state.update.version),
                    detail = stringResource(R.string.updates_available_detail, size(state.update.apk.size)),
                    primary = stringResource(R.string.updates_update_to, state.update.version) to onDownload,
                    primaryIcon = FetchIcons.Download,
                    hint = true,
                    secondary = check,
                    secondaryIcon = FetchIcons.Refresh,
                )
            }

            is UpdateState.Downloading -> {
                Status(
                    icon = FetchIcons.Download,
                    title = stringResource(R.string.updates_downloading_title, state.update.version),
                    detail =
                        stringResource(
                            R.string.updates_downloading_detail,
                            size(state.bytes),
                            size(state.update.apk.size),
                            (state.fraction * PERCENT).toInt(),
                        ),
                    progress = state.fraction,
                    secondary = stringResource(R.string.updates_cancel) to onCancel,
                    secondaryIcon = FetchIcons.Close,
                    secondaryTag = UPDATES_CANCEL_TAG,
                )
            }

            is UpdateState.Verifying -> {
                Status(
                    icon = FetchIcons.Shield,
                    title = stringResource(R.string.updates_verifying_title),
                    detail = stringResource(R.string.updates_verifying_detail),
                    indeterminate = true,
                    secondary = stringResource(R.string.updates_cancel) to onCancel,
                    secondaryIcon = FetchIcons.Close,
                    secondaryTag = UPDATES_CANCEL_TAG,
                )
            }

            is UpdateState.Ready -> {
                if (state.needsPermission) {
                    Status(
                        icon = FetchIcons.Lock,
                        title = stringResource(R.string.updates_permission_title),
                        detail = stringResource(R.string.updates_permission_detail),
                        primary = stringResource(R.string.updates_permission_allow) to onInstall,
                        primaryIcon = FetchIcons.ArrowForward,
                    )
                } else {
                    Status(
                        icon = FetchIcons.Check,
                        title = stringResource(R.string.updates_ready_title, state.update.version),
                        detail = stringResource(R.string.updates_ready_detail),
                        problem = state.problem?.let { stringResource(it.messageRes) },
                        primary = stringResource(R.string.updates_install) to onInstall,
                        primaryIcon = FetchIcons.Update,
                        hint = true,
                    )
                }
            }

            is UpdateState.Failed -> {
                val update = state.update
                if (update != null) {
                    Status(
                        icon = FetchIcons.Update,
                        title = stringResource(R.string.updates_download_failed_title),
                        detail = stringResource(R.string.updates_available_detail, size(update.apk.size)),
                        problem = stringResource(state.problem.messageRes),
                        primary = stringResource(R.string.updates_retry_download) to onDownload,
                        primaryIcon = FetchIcons.Download,
                        secondary = check,
                        secondaryIcon = FetchIcons.Refresh,
                    )
                } else {
                    // Nothing published yet, or a build that cannot take releases, is not a fault.
                    val informational =
                        state.problem == UpdateProblem.NoRelease || state.problem == UpdateProblem.SignatureMismatch
                    Status(
                        icon = if (informational) FetchIcons.Info else FetchIcons.Update,
                        title = stringResource(state.problem.titleRes),
                        detail = if (informational) stringResource(state.problem.messageRes) else null,
                        problem = if (informational) null else stringResource(state.problem.messageRes),
                        secondary = check,
                        secondaryIcon = FetchIcons.Refresh,
                    )
                }
            }
        }
    StatusCardContent(status)
}

@Composable
private fun StatusCardContent(status: Status) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    SettingsGroup {
        Column(
            modifier = Modifier.fillMaxWidth().padding(spacing.lg),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                        .testTag(UPDATES_STATUS_TAG),
                horizontalArrangement = Arrangement.spacedBy(spacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(BADGE_SIZE).background(colors.accentSubtle, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(imageVector = status.icon, contentDescription = null, tint = colors.accent)
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
                    Text(
                        text = status.title,
                        style = FetchTheme.typography.title,
                        color = colors.content,
                        modifier = Modifier.semantics { heading() },
                    )
                    status.detail?.let {
                        Text(
                            it,
                            style = FetchTheme.typography.bodySmall,
                            color = colors.contentMuted,
                        )
                    }
                }
            }
            val progressModifier = Modifier.fillMaxWidth().testTag(UPDATES_PROGRESS_TAG)
            val progress = status.progress
            when {
                progress != null -> {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = progressModifier,
                        color = colors.accent,
                        trackColor = colors.secondary,
                    )
                }

                status.indeterminate -> {
                    LinearProgressIndicator(
                        modifier = progressModifier,
                        color = colors.accent,
                        trackColor = colors.secondary,
                    )
                }
            }
            status.problem?.let {
                Text(
                    text = it,
                    style = FetchTheme.typography.bodySmall,
                    color = colors.destructive,
                    modifier = Modifier.testTag(UPDATES_PROBLEM_TAG),
                )
            }
            status.primary?.let { (text, onClick) ->
                UpdateButton(
                    text = text,
                    onClick = onClick,
                    icon = status.primaryIcon,
                    enabled = status.primaryEnabled,
                    modifier = Modifier.padding(top = spacing.xs).testTag(UPDATES_PRIMARY_TAG),
                )
            }
            if (status.hint) {
                Text(
                    text = stringResource(R.string.updates_install_hint),
                    style = FetchTheme.typography.caption,
                    color = colors.contentMuted,
                )
            }
            status.secondary?.let { (text, onClick) ->
                UpdateButton(
                    text = text,
                    onClick = onClick,
                    style = UpdateButtonStyle.Secondary,
                    icon = status.secondaryIcon,
                    modifier = Modifier.testTag(status.secondaryTag),
                )
            }
        }
    }
}

/** The release's own notes, cleaned of Markdown, and a way to its full page on GitHub. */
@Composable
private fun WhatsNew(
    update: AvailableUpdate,
    onOpenLink: (url: String) -> Unit,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val notes = remember(update.notes) { ReleaseNotes.parse(update.notes) }
    SettingsGroup(title = stringResource(R.string.updates_notes_title, update.version)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(spacing.lg).testTag(UPDATES_NOTES_TAG),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            if (notes.isEmpty) {
                Text(
                    stringResource(R.string.updates_notes_empty),
                    style = FetchTheme.typography.body,
                    color = colors.contentMuted,
                )
            }
            notes.intro?.let { Text(it, style = FetchTheme.typography.bodySmall, color = colors.contentMuted) }
            var shown = 0
            val total = notes.sections.sumOf { it.items.size }
            for (section in notes.sections) {
                if (shown >= MAX_NOTES) break
                Text(
                    text = section.title,
                    style = FetchTheme.typography.label,
                    color = colors.content,
                    modifier = Modifier.padding(top = spacing.xs).semantics { heading() },
                )
                for (item in section.items) {
                    if (shown >= MAX_NOTES) break
                    shown++
                    Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                        Text("•", style = FetchTheme.typography.body, color = colors.accent)
                        Text(
                            text =
                                buildAnnotatedString {
                                    item.scope?.let { scope ->
                                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                                            append(scope.replaceFirstChar { it.uppercaseChar() })
                                        }
                                        append("  ")
                                    }
                                    append(item.text)
                                },
                            style = FetchTheme.typography.body,
                            color = colors.content,
                        )
                    }
                }
            }
            if (total > shown) {
                Text(
                    text = pluralStringResource(R.plurals.updates_notes_more, total - shown, total - shown),
                    style = FetchTheme.typography.bodySmall,
                    color = colors.contentMuted,
                )
            }
            UpdateButton(
                text = stringResource(R.string.updates_full_notes),
                onClick = { onOpenLink(UpdateUrls.releasePage(update.manifest.tag)) },
                style = UpdateButtonStyle.Secondary,
                icon = FetchIcons.ArrowForward,
                modifier = Modifier.padding(top = spacing.xs).testTag(UPDATES_FULL_NOTES_TAG),
            )
        }
    }
}

/** The release a state is about, if any. */
private val UpdateState.update: AvailableUpdate?
    get() =
        when (this) {
            is UpdateState.Available -> update
            is UpdateState.Downloading -> update
            is UpdateState.Verifying -> update
            is UpdateState.Ready -> update
            is UpdateState.Failed -> update
            else -> null
        }

@get:StringRes
private val UpdateProblem.titleRes: Int
    get() =
        when (this) {
            UpdateProblem.NoRelease -> R.string.updates_no_release_title
            UpdateProblem.SignatureMismatch -> R.string.updates_signature_title
            else -> R.string.updates_failed_title
        }

@get:StringRes
internal val UpdateProblem.messageRes: Int
    get() =
        when (this) {
            UpdateProblem.Network -> R.string.updates_problem_network
            UpdateProblem.RateLimited -> R.string.updates_problem_rate_limited
            UpdateProblem.NoRelease -> R.string.updates_problem_no_release
            UpdateProblem.BadRelease -> R.string.updates_problem_bad_release
            UpdateProblem.ChecksumMismatch -> R.string.updates_problem_checksum
            UpdateProblem.PackageMismatch -> R.string.updates_problem_package
            UpdateProblem.VersionMismatch -> R.string.updates_problem_version
            UpdateProblem.SignatureMismatch -> R.string.updates_problem_signature
            UpdateProblem.Storage -> R.string.updates_problem_storage
            UpdateProblem.Installer -> R.string.updates_problem_installer
        }

internal const val UPDATES_STATUS_TAG = "updates_status"
internal const val UPDATES_PRIMARY_TAG = "updates_primary"
internal const val UPDATES_SECONDARY_TAG = "updates_secondary"
internal const val UPDATES_CANCEL_TAG = "updates_cancel"
internal const val UPDATES_PROGRESS_TAG = "updates_progress"
internal const val UPDATES_PROBLEM_TAG = "updates_problem"
internal const val UPDATES_NOTES_TAG = "updates_notes"
internal const val UPDATES_FULL_NOTES_TAG = "updates_full_notes"
internal const val UPDATES_INSTALLED_TAG = "updates_installed"
internal const val UPDATES_RELEASES_TAG = "updates_releases"

/** Past this many changes, the rest are counted and left to the full notes. */
private const val MAX_NOTES = 8
private const val PERCENT = 100
private val BADGE_SIZE = 44.dp
private const val LOG_TAG = "FetchUpdates"
