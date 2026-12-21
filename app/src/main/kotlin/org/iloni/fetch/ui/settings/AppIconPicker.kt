package org.iloni.fetch.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.core.design.FetchTheme

/** The app icon in use over the names to pick from, laid out as Catch's and Throw's pickers are. */
@Composable
internal fun AppIconPicker(
    choices: List<AppIcon>,
    selected: AppIcon,
    onSelect: (AppIcon) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(start = spacing.lg, top = spacing.xl, end = spacing.lg, bottom = spacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.xl),
    ) {
        Image(
            painter = painterResource(selected.brand),
            contentDescription = stringResource(R.string.settings_app_icon_preview, stringResource(selected.label)),
            modifier = Modifier.size(PREVIEW),
        )
        SegmentedControl(
            options = choices,
            selected = selected,
            label = { icon -> stringResource(icon.label) },
            onSelect = onSelect,
            optionTag = ::appIconTag,
        )
    }
}

/** Within the 48 to 128 dp the brand's small tier is drawn for. */
private val PREVIEW = 80.dp
