package org.iloni.fetch.ui.updates

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.design.FetchTheme

/** How much an updater button stands out: the next step, or an alternative to it. */
internal enum class UpdateButtonStyle { Primary, Secondary }

/**
 * A full-width button on the Updates page, a full touch target tall: an accent fill for the step
 * that moves the update on, an outline for the rest.
 */
@Composable
internal fun UpdateButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: UpdateButtonStyle = UpdateButtonStyle.Primary,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val colors = FetchTheme.colors
    val shape = FetchTheme.shapes.control
    val sized = modifier.fillMaxWidth().heightIn(min = FetchTheme.spacing.touchTarget)
    val padding = PaddingValues(horizontal = FetchTheme.spacing.lg, vertical = FetchTheme.spacing.sm)
    val label =
        @Composable {
            if (icon != null) {
                Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(ICON_SIZE))
                Spacer(Modifier.width(FetchTheme.spacing.sm))
            }
            Text(text = text, style = FetchTheme.typography.label)
        }
    when (style) {
        UpdateButtonStyle.Primary -> {
            Button(
                onClick = onClick,
                modifier = sized,
                enabled = enabled,
                shape = shape,
                contentPadding = padding,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.onAccent,
                        disabledContainerColor = colors.secondary,
                        disabledContentColor = colors.contentMuted,
                    ),
            ) { label() }
        }

        UpdateButtonStyle.Secondary -> {
            OutlinedButton(
                onClick = onClick,
                modifier = sized,
                enabled = enabled,
                shape = shape,
                contentPadding = padding,
                border = BorderStroke(1.dp, colors.border),
                colors =
                    ButtonDefaults.outlinedButtonColors(
                        contentColor = colors.content,
                        disabledContentColor = colors.contentMuted,
                    ),
            ) { label() }
        }
    }
}

private val ICON_SIZE = 18.dp
