package org.iloni.fetch.ui.prompts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick

/**
 * The frame every engine dialog shares: thick glass on the dialog radius, a heading, an
 * optional scrolling body for page-supplied text, the dialog's own [content] and a row of
 * actions at the bottom, where the thumb is. A dialog is its own window, so the glass has no
 * page to blur and draws its legible tint.
 */
@Composable
internal fun PromptDialog(
    title: String,
    onDismissRequest: () -> Unit,
    actions: @Composable FlowRowScope.() -> Unit,
    modifier: Modifier = Modifier,
    body: String? = null,
    titleMaxLines: Int = Int.MAX_VALUE,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val spacing = FetchTheme.spacing
    val colors = FetchTheme.colors
    val glass = FetchTheme.glass
    val shape = FetchTheme.shapes.dialog
    Dialog(
        onDismissRequest = onDismissRequest,
        // The page is the user's context: the dialog keeps a gutter and a readable width.
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier
                .imePadding()
                .padding(horizontal = spacing.gutter)
                .widthIn(max = MAX_WIDTH)
                .fillMaxWidth()
                .fetchGlassThick(glass, shape)
                .padding(spacing.xl),
        ) {
            Text(
                text = title,
                style = FetchTheme.typography.title,
                color = colors.content,
                maxLines = titleMaxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (!body.isNullOrBlank()) {
                Spacer(Modifier.height(spacing.sm))
                Box(Modifier.heightIn(max = MAX_BODY_HEIGHT).verticalScroll(rememberScrollState())) {
                    Text(body, style = FetchTheme.typography.body, color = colors.contentMuted)
                }
            }
            content()
            Spacer(Modifier.height(spacing.lg))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
                content = actions,
            )
        }
    }
}

/** How much a dialog action stands out. */
internal enum class ActionEmphasis { Quiet, Primary, Destructive }

/** A dialog action, at least a full touch target tall. */
@Composable
internal fun PromptAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasis: ActionEmphasis = ActionEmphasis.Quiet,
    enabled: Boolean = true,
) {
    val colors = FetchTheme.colors
    val sized = modifier.heightIn(min = FetchTheme.spacing.touchTarget)
    val shape = FetchTheme.shapes.control
    val label = @Composable { Text(text, style = FetchTheme.typography.label) }
    when (emphasis) {
        ActionEmphasis.Quiet -> {
            TextButton(
                onClick = onClick,
                modifier = sized,
                enabled = enabled,
                shape = shape,
                colors = ButtonDefaults.textButtonColors(contentColor = colors.content),
            ) { label() }
        }

        ActionEmphasis.Primary, ActionEmphasis.Destructive -> {
            val destructive = emphasis == ActionEmphasis.Destructive
            Button(
                onClick = onClick,
                modifier = sized,
                enabled = enabled,
                shape = shape,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = if (destructive) colors.destructive else colors.accent,
                        contentColor = if (destructive) colors.onDestructive else colors.onAccent,
                        disabledContainerColor = colors.secondary,
                        disabledContentColor = colors.contentMuted,
                    ),
            ) { label() }
        }
    }
}

private val MAX_WIDTH = 440.dp

/** Pages can put any amount of text in an alert; past this it scrolls. */
private val MAX_BODY_HEIGHT = 320.dp
