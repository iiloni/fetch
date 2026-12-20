package org.iloni.fetch.ui.prompts

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EnginePermissionRequest
import org.iloni.fetch.core.engine.SitePermissionKind

/**
 * Asks whether a site may use something: the site's host and what it wants in the heading,
 * and, below, how long an answer lasts. Dismissing the dialog denies, and denying is not
 * remembered, so the site may ask again later.
 */
@Composable
internal fun SitePermissionDialog(request: EnginePermissionRequest.ContentPermission) {
    val haptics = FetchTheme.haptics
    val media = request.kinds.all { it == SitePermissionKind.Camera || it == SitePermissionKind.Microphone }
    val note =
        when {
            request.isPrivate -> stringResource(R.string.permission_private)

            // Camera and microphone are asked for each call, so nothing is remembered.
            media -> null

            else -> stringResource(R.string.permission_remembered)
        }
    PromptDialog(
        title = permissionTitle(request),
        body = note,
        onDismissRequest = request::dismiss,
        modifier = Modifier.testTag(PERMISSION_DIALOG_TAG),
        actions = {
            PromptAction(
                text = stringResource(R.string.permission_deny),
                onClick = {
                    haptics.reject()
                    request.answer(false)
                },
                modifier = Modifier.testTag(PERMISSION_DENY_TAG),
            )
            PromptAction(
                text = stringResource(R.string.permission_allow),
                onClick = {
                    haptics.confirm()
                    request.answer(true)
                },
                emphasis = ActionEmphasis.Primary,
                modifier = Modifier.testTag(PERMISSION_ALLOW_TAG),
            )
        },
    )
}

@Composable
private fun permissionTitle(request: EnginePermissionRequest.ContentPermission): String {
    val host = request.host
    val kinds = request.kinds
    return when {
        kinds == setOf(SitePermissionKind.Camera, SitePermissionKind.Microphone) -> {
            stringResource(R.string.permission_camera_microphone, host)
        }

        kinds.size != 1 -> {
            stringResource(R.string.permission_generic, host)
        }

        else -> {
            when (kinds.single()) {
                SitePermissionKind.Location -> {
                    stringResource(R.string.permission_location, host)
                }

                SitePermissionKind.Camera -> {
                    stringResource(R.string.permission_camera, host)
                }

                SitePermissionKind.Microphone -> {
                    stringResource(R.string.permission_microphone, host)
                }

                SitePermissionKind.Notifications -> {
                    stringResource(R.string.permission_notifications, host)
                }

                SitePermissionKind.PersistentStorage -> {
                    stringResource(R.string.permission_persistent_storage, host)
                }

                SitePermissionKind.ProtectedMedia -> {
                    stringResource(R.string.permission_protected_media, host)
                }

                SitePermissionKind.Autoplay -> {
                    stringResource(R.string.permission_autoplay, host)
                }

                SitePermissionKind.StorageAccess -> {
                    stringResource(R.string.permission_storage_access, host, request.thirdPartyHost ?: host)
                }

                SitePermissionKind.LocalNetwork -> {
                    stringResource(R.string.permission_local_network, host)
                }

                SitePermissionKind.LocalDevice -> {
                    stringResource(R.string.permission_local_device, host)
                }
            }
        }
    }
}

const val PERMISSION_DIALOG_TAG = "permission_dialog"
const val PERMISSION_ALLOW_TAG = "permission_allow"
const val PERMISSION_DENY_TAG = "permission_deny"
