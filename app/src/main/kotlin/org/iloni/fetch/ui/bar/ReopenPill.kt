package org.iloni.fetch.ui.bar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.ui.icons.FetchIcons

/** The offer to bring back the tab that was just closed; without a [tab] there is none. */
@Immutable
data class ReopenChrome(
    val tab: TabStripItem? = null,
    val onReopen: () -> Unit = {},
    /** What holding the pill does; null, a hold is a tap like any other. */
    val hold: GestureAction? = null,
    /** What assistive technology is offered beside the tap. */
    val moreActions: List<GestureAction> = emptyList(),
)

/**
 * [ReopenChrome] on a small glass pill beside Back and Forward (spec: The bar): the closed tab's icon,
 * which tells several closed in a row apart, and what a tap does. It rises out of the bar and sinks
 * back into it, or only fades with reduced motion, and takes no taps on its way out. As [iconOnly] an arrow back says it.
 * Held, it does its [ReopenChrome.hold].
 */
@Composable
internal fun ReopenPill(
    reopen: ReopenChrome,
    modifier: Modifier = Modifier,
    iconOnly: Boolean = false,
) {
    val motion = FetchTheme.motion
    val spacing = FetchTheme.spacing
    AnimatedVisibility(
        visible = reopen.tab != null,
        modifier = modifier,
        enter = EnterTransition.None,
        exit = ExitTransition.None,
    ) {
        // What it offered, for its way out.
        val tab = rememberLast(reopen.tab) ?: return@AnimatedVisibility
        val away =
            transition.animateFloat({ motion.bar(FetchMotion.FRACTION_THRESHOLD) }, label = "reopen") { state ->
                if (state == EnterExitState.Visible) 0f else 1f
            }
        val shape = FetchTheme.shapes.pill
        val label = stringResource(R.string.bar_reopen_tab)
        val named = if (tab.title.isBlank()) label else stringResource(R.string.bar_reopen_tab_named, tab.title)
        val actions = reopen.moreActions.mapNotNull { it.accessibilityAction() }
        Row(
            modifier =
                Modifier
                    .graphicsLayer {
                        translationY = if (motion.reducedMotion) 0f else away.value * spacing.touchTarget.toPx()
                    }.fetchGlassFade { (1f - away.value).coerceIn(0f, 1f) }
                    .fetchGlass(FetchTheme.glass, shape)
                    .clip(shape)
                    .combinedClickable(
                        enabled = reopen.tab != null,
                        role = Role.Button,
                        onLongClickLabel = reopen.hold?.label,
                        onLongClick = reopen.hold?.onPerform,
                        onClick = reopen.onReopen,
                    ).semantics {
                        contentDescription = named
                        liveRegion = LiveRegionMode.Polite
                        customActions = actions
                    }.height(spacing.touchTarget)
                    .padding(start = spacing.md, end = if (iconOnly) spacing.md else spacing.lg)
                    .testTag(REOPEN_PILL_TAG),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            Crossfade(tab, animationSpec = motion.quick(), label = "reopenIcon") { TabIcon(it, isPrivate = false) }
            if (iconOnly) {
                Icon(FetchIcons.Undo, null, Modifier.size(ARROW), tint = FetchTheme.colors.content)
                return@Row
            }
            Text(
                text = label,
                style = FetchTheme.typography.label,
                color = FetchTheme.colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** With less room than this, its label would be cut to nothing. */
internal val REOPEN_NAME_FROM = 120.dp

/** What it takes as two icons, with room beside it. */
internal val REOPEN_ICONS = 84.dp
private val ARROW = 18.dp

const val REOPEN_PILL_TAG = "bar_reopen"
