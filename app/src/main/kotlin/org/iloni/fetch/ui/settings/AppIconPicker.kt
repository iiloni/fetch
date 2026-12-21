package org.iloni.fetch.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.core.design.FetchTheme

/** The app icons to pick from, side by side with their names, the one in use outlined. */
@Composable
internal fun AppIconPicker(
    choices: List<AppIcon>,
    selected: AppIcon,
    onSelect: (AppIcon) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val shape = FetchTheme.shapes.control
    Row(
        modifier = modifier.fillMaxWidth().padding(spacing.sm).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        choices.forEach { icon ->
            val isSelected = icon == selected
            Column(
                modifier =
                    Modifier
                        .weight(1f)
                        .clip(shape)
                        .background(if (isSelected) colors.accentSubtle else Color.Transparent)
                        .border(OUTLINE, if (isSelected) colors.accent else Color.Transparent, shape)
                        .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(icon) })
                        .padding(horizontal = spacing.xs, vertical = spacing.md)
                        .testTag(appIconTag(icon)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                Image(
                    painter = painterResource(icon.brand),
                    contentDescription = null,
                    modifier = Modifier.size(ICON),
                )
                Text(
                    text = stringResource(icon.label),
                    style = FetchTheme.typography.label,
                    color = colors.content,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val OUTLINE = 2.dp

/** Within the 48 to 128 dp the brand's small tier is drawn for. */
private val ICON = 64.dp
