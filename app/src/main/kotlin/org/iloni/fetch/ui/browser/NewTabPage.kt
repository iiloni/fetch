package org.iloni.fetch.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineInfo
import org.iloni.fetch.ui.icons.FetchIcons

/**
 * What a tab shows before its first page: for now the name, engine and channel. Pinned
 * shortcuts come with the library work (spec: New tab page). A private tab says so, on the
 * private surface.
 */
@Composable
fun NewTabPage(
    engine: EngineInfo,
    channel: ReleaseChannel,
    modifier: Modifier = Modifier,
    isPrivate: Boolean = false,
) {
    val colors = FetchTheme.colors
    val type = FetchTheme.typography
    Box(
        modifier =
            modifier
                .background(if (isPrivate) colors.privateSurface else colors.background)
                .safeDrawingPadding()
                .testTag(NEW_TAB_TAG),
        contentAlignment = Alignment.Center,
    ) {
        if (isPrivate) {
            PrivateIntro()
        } else {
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
}

const val NEW_TAB_TAG = "new_tab"

@Composable
private fun PrivateIntro(modifier: Modifier = Modifier) {
    val colors = FetchTheme.colors
    val type = FetchTheme.typography
    Column(
        modifier = modifier.widthIn(max = 360.dp).padding(horizontal = FetchTheme.spacing.gutter),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.sm),
    ) {
        Icon(
            imageVector = FetchIcons.Private,
            contentDescription = null,
            tint = colors.privateAccent,
            modifier = Modifier.padding(bottom = FetchTheme.spacing.xs),
        )
        Text(
            text = stringResource(R.string.new_tab_private_title),
            style = type.displayLarge,
            color = colors.content,
            modifier = Modifier.testTag(PRIVATE_NEW_TAB_TAG),
        )
        Text(
            text = stringResource(R.string.new_tab_private_body),
            style = type.bodySmall,
            color = colors.contentMuted,
            textAlign = TextAlign.Center,
        )
    }
}

const val PRIVATE_NEW_TAB_TAG = "new_tab_private"
