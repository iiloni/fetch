package org.iloni.fetch.ui.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchGlassMode
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.engine.RenderBackend
import org.iloni.fetch.tier.FoldOrientation
import org.iloni.fetch.tier.FoldState
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.tier.TierOverride
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons
import java.util.Locale

/** Everything the debug panel shows and can change. */
@Immutable
data class DebugPanelState(
    val backend: RenderBackend,
    val strategy: CollapseStrategy,
    val expandOnlyOnTap: Boolean,
    val side: UrlPillSide,
    val tierOverride: TierOverride,
    val window: WindowGeometry,
    val tier: LayoutTier,
    val glassMode: FetchGlassMode,
)

@Immutable
data class DebugPanelActions(
    val onBackend: (RenderBackend) -> Unit,
    val onStrategy: (CollapseStrategy) -> Unit,
    val onExpandOnlyOnTap: (Boolean) -> Unit,
    val onSide: (UrlPillSide) -> Unit,
    val onTierOverride: (TierOverride) -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * Milestone 1's debug panel, for dev and debug builds: switch the render backend, the
 * collapse strategy and whether only a tap expands the bar, the URL pill side and the tier
 * rule live, and read the window's metrics, to tune them on the Fold 7 and Tab S8+. A sheet
 * of thick glass over the page.
 */
@Composable
fun DebugPanel(
    state: DebugPanelState,
    actions: DebugPanelActions,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    val title = stringResource(R.string.debug_title)
    Box(modifier = modifier.fillMaxSize()) {
        DismissScrim(actions.onDismiss)
        Column(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                    ).padding(spacing.pillMargin)
                    .widthIn(max = PANEL_MAX_WIDTH)
                    .fillMaxWidth()
                    .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.sheet)
                    .consumeTaps()
                    .semantics { paneTitle = title }
                    .verticalScroll(rememberScrollState())
                    .padding(spacing.lg)
                    .testTag(DEBUG_PANEL_TAG),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = FetchTheme.typography.title,
                    color = FetchTheme.colors.content,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                Box(
                    modifier =
                        Modifier
                            .size(spacing.touchTarget)
                            .clip(FetchTheme.shapes.control)
                            .clickable(role = Role.Button, onClick = actions.onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = FetchIcons.Close,
                        contentDescription = stringResource(R.string.debug_close),
                        tint = FetchTheme.colors.content,
                    )
                }
            }
            Metrics(state)
            Options(
                title = stringResource(R.string.debug_backend),
                options = RenderBackend.entries,
                selected = state.backend,
                label = { backend ->
                    stringResource(
                        when (backend) {
                            RenderBackend.TextureView -> R.string.debug_backend_texture
                            RenderBackend.SurfaceView -> R.string.debug_backend_surface
                        },
                    )
                },
                onSelect = actions.onBackend,
            )
            Options(
                title = stringResource(R.string.debug_collapse),
                options = CollapseStrategy.entries,
                selected = state.strategy,
                label = { strategy ->
                    stringResource(
                        when (strategy) {
                            CollapseStrategy.Center -> R.string.collapse_center
                            CollapseStrategy.Side -> R.string.collapse_side
                            CollapseStrategy.Hide -> R.string.collapse_hide
                        },
                    )
                },
                onSelect = actions.onStrategy,
            )
            Options(
                title = stringResource(R.string.debug_expand),
                options = listOf(false, true),
                selected = state.expandOnlyOnTap,
                label = { onlyOnTap ->
                    stringResource(if (onlyOnTap) R.string.expand_on_tap else R.string.expand_on_scroll)
                },
                onSelect = actions.onExpandOnlyOnTap,
            )
            Options(
                title = stringResource(R.string.debug_pill_side),
                options = UrlPillSide.entries,
                selected = state.side,
                label = { side ->
                    stringResource(if (side == UrlPillSide.Right) R.string.side_right else R.string.side_left)
                },
                onSelect = actions.onSide,
            )
            Options(
                title = stringResource(R.string.debug_tier),
                options = TierOverride.entries,
                selected = state.tierOverride,
                label = { override ->
                    stringResource(
                        when (override) {
                            TierOverride.Auto -> R.string.tier_auto
                            TierOverride.WideOrLandscape -> R.string.tier_wide_or_landscape
                            TierOverride.ForceCompact -> R.string.tier_force_compact
                            TierOverride.ForceExpanded -> R.string.tier_force_expanded
                        },
                    )
                },
                onSelect = actions.onTierOverride,
            )
        }
    }
}

@Composable
private fun Metrics(
    state: DebugPanelState,
    modifier: Modifier = Modifier,
) {
    val window = state.window
    val vertical = stringResource(R.string.fold_vertical)
    val horizontal = stringResource(R.string.fold_horizontal)
    val halfOpened = stringResource(R.string.fold_half_opened)
    val flat = stringResource(R.string.fold_flat)
    val separating = stringResource(R.string.fold_separating)
    val folds =
        if (window.folds.isEmpty()) {
            stringResource(R.string.debug_fold_none)
        } else {
            window.folds.joinToString { fold ->
                listOfNotNull(
                    if (fold.orientation == FoldOrientation.Vertical) vertical else horizontal,
                    if (fold.state == FoldState.HalfOpened) halfOpened else flat,
                    separating.takeIf { fold.isSeparating },
                ).joinToString(" · ")
            }
        }
    val tier = stringResource(if (state.tier == LayoutTier.Expanded) R.string.tier_expanded else R.string.tier_compact)
    val lines =
        listOf(
            stringResource(
                R.string.debug_window,
                window.widthDp.format(),
                window.heightDp.format(),
                String.format(Locale.ROOT, "%.2f", window.aspectRatio),
            ),
            stringResource(R.string.debug_folds, folds),
            stringResource(R.string.debug_active_tier, tier),
            stringResource(R.string.debug_glass, state.glassMode.name),
        )
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(FetchTheme.shapes.control)
                .background(FetchTheme.colors.glassFallbackTint)
                .padding(FetchTheme.spacing.md)
                .testTag(DEBUG_METRICS_TAG),
        verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xxs),
    ) {
        lines.forEach { line ->
            Text(text = line, style = FetchTheme.typography.bodySmall, color = FetchTheme.colors.content)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Options(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    val colors = FetchTheme.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        Text(
            text = title,
            style = FetchTheme.typography.caption,
            color = colors.contentMuted,
            modifier = Modifier.semantics { heading() },
        )
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                val shape = FetchTheme.shapes.control
                Row(
                    modifier =
                        Modifier
                            .heightIn(min = spacing.touchTarget)
                            .clip(shape)
                            .then(if (isSelected) Modifier.background(colors.accentSubtle) else Modifier)
                            .border(1.dp, if (isSelected) colors.accent else colors.border, shape)
                            .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(option) })
                            .padding(horizontal = spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = FetchIcons.Check,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(text = label(option), style = FetchTheme.typography.label, color = colors.content)
                }
            }
        }
    }
}

private fun Float.format(): String = String.format(Locale.ROOT, "%.0f", this)

private val PANEL_MAX_WIDTH = 560.dp

const val DEBUG_PANEL_TAG = "debug_panel"
const val DEBUG_METRICS_TAG = "debug_metrics"
