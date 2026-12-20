package org.iloni.fetch.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineInfo

/**
 * What a tab shows before its first page: for now the name, engine and channel. Pinned
 * shortcuts come with the library work (spec: New tab page).
 */
@Composable
fun NewTabPage(
    engine: EngineInfo,
    channel: ReleaseChannel,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val type = FetchTheme.typography
    Box(
        modifier =
            modifier
                .background(colors.background)
                .safeDrawingPadding()
                .testTag(NEW_TAB_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xs),
        ) {
            Text(text = stringResource(R.string.app_name), style = type.displayLarge, color = colors.content)
            Text(
                text = stringResource(R.string.engine_version, engine.name, engine.version),
                style = type.bodySmall,
                color = colors.contentMuted,
            )
            channel.labelRes?.let { label ->
                Text(text = stringResource(label), style = type.label, color = colors.accent)
            }
        }
    }
}

const val NEW_TAB_TAG = "new_tab"
