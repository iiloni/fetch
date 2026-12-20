package org.iloni.fetch

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineInfo

/**
 * The first runnable shell: the page area and the detached bottom pill, without browsing
 * yet. The bar, tabs and engine view replace this as the v1 epics land (docs/spec.md).
 */
@Composable
fun FetchShell(
    engine: EngineInfo,
    channel: ReleaseChannel,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.background)
                .safeDrawingPadding(),
    ) {
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.ExtraBold,
                color = colors.content,
            )
            Text(
                text = stringResource(R.string.engine_version, engine.name, engine.version),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.contentMuted,
            )
            channel.labelRes?.let { label ->
                Text(
                    text = stringResource(label),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accent,
                )
            }
        }
        AddressPill(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun AddressPill(modifier: Modifier = Modifier) {
    val colors = FetchTheme.colors
    Box(
        modifier =
            modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .height(52.dp)
                .background(colors.surfaceElevated, CircleShape)
                .border(1.dp, colors.border, CircleShape)
                .padding(horizontal = 20.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = stringResource(R.string.address_placeholder),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.contentMuted,
        )
    }
}

@Preview
@Composable
private fun FetchShellPreview() {
    FetchTheme {
        FetchShell(engine = EngineInfo("GeckoView", "162.0"), channel = ReleaseChannel.Dev)
    }
}
