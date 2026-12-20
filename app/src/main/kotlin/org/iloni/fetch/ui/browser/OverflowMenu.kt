package org.iloni.fetch.ui.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons

/** One row of the overflow menu. */
data class MenuItem(
    val label: String,
    val icon: ImageVector?,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    /** Shown with a check when true; null for plain actions. */
    val checked: Boolean? = null,
    val tag: String? = null,
)

/**
 * The bar's overflow menu: thick glass over the page, above the menu button, on the side the
 * button is on. Drawn in the screen's own tree so its glass can blur the page. A tap outside
 * closes it.
 */
@Composable
fun OverflowMenu(
    items: List<MenuItem>,
    side: UrlPillSide,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    val title = stringResource(R.string.bar_menu)
    Box(modifier = modifier.fillMaxSize()) {
        DismissScrim(onDismiss)
        Column(
            modifier =
                Modifier
                    .align(
                        if (side ==
                            UrlPillSide.Left
                        ) {
                            AbsoluteAlignment.BottomLeft
                        } else {
                            AbsoluteAlignment.BottomRight
                        },
                    ).windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                    ).padding(
                        start = spacing.gutter,
                        end = spacing.gutter,
                        bottom = spacing.pillHeight + spacing.pillMargin * 2,
                    ).width(MENU_WIDTH)
                    .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.sheet)
                    .consumeTaps()
                    .semantics { paneTitle = title }
                    .padding(vertical = spacing.xs)
                    .testTag(MENU_TAG),
        ) {
            items.forEach { item -> MenuRow(item) }
        }
    }
}

@Composable
private fun MenuRow(
    item: MenuItem,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = spacing.touchTarget)
                .clip(FetchTheme.shapes.control)
                .clickable(enabled = item.enabled, role = Role.Button, onClick = item.onClick)
                .alpha(if (item.enabled) 1f else DISABLED_ALPHA)
                .padding(horizontal = spacing.lg)
                .then(if (item.tag != null) Modifier.testTag(item.tag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            item.icon?.let { Icon(imageVector = it, contentDescription = null, tint = colors.content) }
        }
        Text(
            text = item.label,
            style = FetchTheme.typography.label,
            color = colors.content,
            modifier = Modifier.weight(1f),
        )
        if (item.checked != null) {
            if (item.checked) {
                Icon(
                    imageVector = FetchIcons.Check,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Spacer(Modifier.size(20.dp))
            }
        }
    }
}

private val MENU_WIDTH = 248.dp

/** Disabled rows dim (WCAG exempts inactive controls from the contrast minimums). */
private const val DISABLED_ALPHA = 0.55f

const val MENU_TAG = "overflow_menu"
const val MENU_DEBUG_TAG = "menu_debug"
const val MENU_DESKTOP_TAG = "menu_desktop"
const val MENU_NEW_TAB_TAG = "menu_new_tab"
const val MENU_NEW_PRIVATE_TAB_TAG = "menu_new_private_tab"
const val MENU_CLOSE_TAB_TAG = "menu_close_tab"
const val MENU_CLOSE_PRIVATE_TABS_TAG = "menu_close_private_tabs"
