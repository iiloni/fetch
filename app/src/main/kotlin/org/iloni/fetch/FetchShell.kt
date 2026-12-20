package org.iloni.fetch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.rememberHazeState
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LocalFetchGlassBlurEnabled
import org.iloni.fetch.core.design.LocalFetchGlassState
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.core.design.fetchGlassSource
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
    // The page area is Compose content for now, so glass can always blur it. The engine view
    // will set LocalFetchGlassBlurEnabled from its rendering backend (ADR 0002).
    CompositionLocalProvider(
        LocalFetchGlassState provides rememberHazeState(),
        LocalFetchGlassBlurEnabled provides true,
    ) {
        val glass = FetchTheme.glass
        Box(modifier = modifier.fillMaxSize()) {
            // The page area runs edge to edge under the system bars and the pill, which blur it.
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .fetchGlassSource(glass)
                        .background(FetchTheme.colors.background)
                        .safeDrawingPadding(),
            ) {
                Welcome(engine, channel, Modifier.align(Alignment.Center))
            }
            AddressPill(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(horizontal = FetchTheme.spacing.gutter, vertical = FetchTheme.spacing.pillMargin),
            )
        }
    }
}

@Composable
private fun Welcome(
    engine: EngineInfo,
    channel: ReleaseChannel,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val type = FetchTheme.typography
    Column(
        modifier = modifier,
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

@Composable
private fun AddressPill(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .height(FetchTheme.spacing.pillHeight)
                .fetchGlass(FetchTheme.glass, FetchTheme.shapes.pill)
                .testTag(ADDRESS_PILL_TAG)
                .padding(horizontal = FetchTheme.spacing.xl),
        contentAlignment = Alignment.CenterStart,
    ) {
        // Muted text on thin glass is legible over Fetch's own background, the only thing
        // behind the placeholder: it shows on the new tab page, never over a web page.
        Text(
            text = stringResource(R.string.address_placeholder),
            style = FetchTheme.typography.address,
            color = FetchTheme.colors.contentMuted,
        )
    }
}

internal const val ADDRESS_PILL_TAG = "address_pill"

@Preview
@Composable
private fun FetchShellPreview() {
    FetchTheme {
        FetchShell(engine = EngineInfo("GeckoView", "162.0"), channel = ReleaseChannel.Dev)
    }
}
