package org.iloni.fetch.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.VideoControlsMode

/** How Fetch's controls share a fullscreen video with the site's. */
@Composable
internal fun VideoControlsSettings(
    selected: VideoControlsMode,
    onSelect: (VideoControlsMode) -> Unit,
) {
    SettingsGroup(
        title = stringResource(R.string.settings_video_controls_title),
        footer = stringResource(R.string.settings_video_controls_footer),
    ) {
        SettingsChoices {
            VideoControlsMode.entries.forEachIndexed { index, mode ->
                if (index > 0) SettingsDivider()
                SettingsChoiceRow(
                    title = stringResource(mode.titleRes),
                    detail = mode.detailRes?.let { stringResource(it) },
                    selected = selected == mode,
                    onSelect = { onSelect(mode) },
                    modifier = Modifier.testTag(videoControlsTag(mode)),
                )
            }
        }
    }
}

private val VideoControlsMode.titleRes: Int
    get() =
        when (this) {
            VideoControlsMode.Off -> R.string.settings_video_controls_off
            VideoControlsMode.Button -> R.string.settings_video_controls_button
            VideoControlsMode.Instead -> R.string.settings_video_controls_instead
        }

private val VideoControlsMode.detailRes: Int?
    get() =
        when (this) {
            VideoControlsMode.Off -> null
            VideoControlsMode.Button -> R.string.settings_video_controls_button_detail
            VideoControlsMode.Instead -> R.string.settings_video_controls_instead_detail
        }
