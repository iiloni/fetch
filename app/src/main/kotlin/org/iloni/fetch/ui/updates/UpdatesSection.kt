package org.iloni.fetch.ui.updates

import android.content.ActivityNotFoundException
import android.text.format.Formatter
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.settings.SettingsActionRow
import org.iloni.fetch.ui.settings.SettingsDivider
import org.iloni.fetch.ui.settings.SettingsInfoRow
import org.iloni.fetch.updates.AndroidUpdateInstaller
import org.iloni.fetch.updates.AppUpdater
import org.iloni.fetch.updates.AvailableUpdate
import org.iloni.fetch.updates.UpdateProblem
import org.iloni.fetch.updates.UpdateState

/**
 * The self-updater on Settings' About page, bound to [updater]: the state, the next step, and
 * Android's installer. If Fetch may not install apps yet, Install opens the system's "install
 * unknown apps" screen and carries on with the install once the user comes back having allowed it.
 */
@Composable
fun UpdatesHost(
    updater: AppUpdater,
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
    UpdatesSection(
        state = state,
        onCheck = updater::check,
        onDownload = updater::download,
        onCancel = updater::cancel,
        onInstall = { updater.install(installer) },
        modifier = modifier,
    )
}

/**
 * The self-updater's rows for [state], for the About card: what is going on, and the one
 * action that comes next.
 */
@Composable
fun UpdatesSection(
    state: UpdateState,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        when (state) {
            UpdateState.Unsupported -> {
                SettingsInfoRow(
                    label = stringResource(R.string.updates_title),
                    value = stringResource(R.string.updates_unsupported),
                    modifier = Modifier.testTag(UPDATES_STATUS_TAG),
                )
            }

            UpdateState.Idle -> {
                CheckRow(stringResource(R.string.updates_check_idle), onCheck)
            }

            UpdateState.Checking -> {
                CheckRow(stringResource(R.string.updates_checking), onCheck, enabled = false)
            }

            is UpdateState.UpToDate -> {
                CheckRow(stringResource(R.string.updates_up_to_date), onCheck)
            }

            is UpdateState.Available -> {
                ReleaseSummary(state.update)
                SettingsDivider()
                ActionRow(stringResource(R.string.updates_download), onDownload)
            }

            is UpdateState.Downloading -> {
                val context = LocalContext.current
                Progress(
                    title =
                        stringResource(
                            R.string.updates_downloading,
                            state.update.version,
                            (state.fraction * PERCENT).toInt(),
                        ),
                    detail =
                        stringResource(
                            R.string.updates_downloading_detail,
                            Formatter.formatShortFileSize(context, state.bytes),
                            Formatter.formatShortFileSize(context, state.update.apk.size),
                        ),
                    fraction = state.fraction,
                )
                SettingsDivider()
                ActionRow(stringResource(R.string.updates_cancel), onCancel, tag = UPDATES_CANCEL_TAG)
            }

            is UpdateState.Verifying -> {
                Progress(title = stringResource(R.string.updates_verifying), detail = null, fraction = null)
                SettingsDivider()
                ActionRow(stringResource(R.string.updates_cancel), onCancel, tag = UPDATES_CANCEL_TAG)
            }

            is UpdateState.Ready -> {
                if (state.needsPermission) {
                    ActionRow(
                        title = stringResource(R.string.updates_permission_allow),
                        onClick = onInstall,
                        detail = stringResource(R.string.updates_permission),
                    )
                } else {
                    ActionRow(
                        title = stringResource(R.string.updates_install),
                        onClick = onInstall,
                        detail =
                            state.problem?.let { stringResource(it.messageRes) }
                                ?: stringResource(R.string.updates_ready, state.update.version),
                    )
                }
            }

            is UpdateState.Failed -> {
                val update = state.update
                if (update == null) {
                    CheckRow(stringResource(state.problem.messageRes), onCheck)
                } else {
                    ReleaseSummary(update)
                    SettingsDivider()
                    ActionRow(
                        title = stringResource(R.string.updates_retry_download),
                        onClick = onDownload,
                        detail = stringResource(state.problem.messageRes),
                    )
                }
            }
        }
    }
}

@Composable
private fun CheckRow(
    detail: String,
    onCheck: () -> Unit,
    enabled: Boolean = true,
) {
    ActionRow(title = stringResource(R.string.updates_check), onClick = onCheck, detail = detail, enabled = enabled)
}

@Composable
private fun ActionRow(
    title: String,
    onClick: () -> Unit,
    detail: String? = null,
    enabled: Boolean = true,
    tag: String = UPDATES_ACTION_TAG,
) {
    SettingsActionRow(
        title = title,
        onClick = onClick,
        detail = detail,
        enabled = enabled,
        modifier = Modifier.testTag(tag),
    )
}

/** The release on offer: its version, its download's size and the start of its notes. */
@Composable
private fun ReleaseSummary(update: AvailableUpdate) {
    val context = LocalContext.current
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.lg, vertical = spacing.md)
                .semantics(mergeDescendants = true) {}
                .testTag(UPDATES_STATUS_TAG),
        verticalArrangement = Arrangement.spacedBy(spacing.xxs),
    ) {
        Text(
            text = stringResource(R.string.updates_available, update.version),
            style = FetchTheme.typography.body,
            color = colors.content,
        )
        Text(
            text =
                stringResource(
                    R.string.updates_available_detail,
                    Formatter.formatShortFileSize(context, update.apk.size),
                ),
            style = FetchTheme.typography.bodySmall,
            color = colors.contentMuted,
        )
        val notes = update.notes
        if (notes != null) {
            Text(
                text = stringResource(R.string.updates_notes),
                style = FetchTheme.typography.label,
                color = colors.contentMuted,
                modifier = Modifier.padding(top = spacing.sm),
            )
            Text(
                text = notes,
                style = FetchTheme.typography.bodySmall,
                color = colors.content,
                maxLines = NOTES_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(UPDATES_NOTES_TAG),
            )
        }
    }
}

@Composable
private fun Progress(
    title: String,
    detail: String?,
    fraction: Float?,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.lg, vertical = spacing.md)
                .testTag(UPDATES_STATUS_TAG),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Text(text = title, style = FetchTheme.typography.body, color = colors.content)
        if (detail != null) {
            Text(text = detail, style = FetchTheme.typography.bodySmall, color = colors.contentMuted)
        }
        val progressModifier = Modifier.fillMaxWidth().testTag(UPDATES_PROGRESS_TAG)
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = progressModifier,
                color = colors.accent,
                trackColor = colors.secondary,
            )
        } else {
            LinearProgressIndicator(modifier = progressModifier, color = colors.accent, trackColor = colors.secondary)
        }
    }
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
internal const val UPDATES_ACTION_TAG = "updates_action"
internal const val UPDATES_CANCEL_TAG = "updates_cancel"
internal const val UPDATES_PROGRESS_TAG = "updates_progress"
internal const val UPDATES_NOTES_TAG = "updates_notes"

private const val NOTES_MAX_LINES = 8
private const val PERCENT = 100
private const val LOG_TAG = "FetchUpdates"
