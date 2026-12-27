package org.iloni.fetch.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.Indication
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.iloni.fetch.core.design.FetchTheme

/**
 * What holds a group of things on thick glass together: one thin wash, which the glass shows through (ADR 0002). What is in it, in rows or
 * side by side, stands [GLASS_GROUP_INSET] from its edge and has no ground of its own but the [shape][GlassGroupItemShape] a press shows in.
 */
@Composable
internal fun Modifier.glassGroup(): Modifier = clip(FetchTheme.shapes.card).background(FetchTheme.colors.glassGroup)

/** Concentric with the group's corners. */
internal val GlassGroupItemShape: Shape
    @Composable get() = FetchTheme.shapes.control

/** Between two rows of a group, short of its sides. */
@Composable
internal fun GlassGroupLine(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier.padding(horizontal = FetchTheme.spacing.sm, vertical = FetchTheme.spacing.xxs),
        color = FetchTheme.colors.glassBorder,
    )
}

/** Between two things side by side in a group, short of its top and foot. */
@Composable
internal fun GlassGroupUpright(modifier: Modifier = Modifier) {
    VerticalDivider(
        modifier.fillMaxHeight().padding(horizontal = FetchTheme.spacing.xxs, vertical = FetchTheme.spacing.sm),
        color = FetchTheme.colors.glassBorder,
    )
}

/** Around what is in a group. A list has it above and below as its content's padding, so that rows scroll through it. */
internal val GLASS_GROUP_INSET = 4.dp

/**
 * How a press shows on thick glass: a wash that fades in over the whole of what is pressed, under its text, and out again, with no ripple
 * from the finger. A mouse over it or the keyboard's focus shows the same. Provided as `LocalIndication`, all that can be tapped has it, in
 * whatever shape it is clipped to. What has a fill that the wash would not show on brings a [color] of its own.
 */
@Composable
internal fun glassPress(color: Color = FetchTheme.colors.glassPress): Indication {
    val motion = FetchTheme.motion
    return remember(color, motion) { GlassPress(color, motion.quick()) }
}

private data class GlassPress(
    private val color: Color,
    private val fade: AnimationSpec<Float>,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        GlassPressNode(interactionSource, color, fade)
}

private class GlassPressNode(
    private val interactions: InteractionSource,
    private val color: Color,
    private val fade: AnimationSpec<Float>,
) : Modifier.Node(),
    DrawModifierNode {
    private var shown = Animatable(0f)

    override fun onAttach() {
        shown = Animatable(0f)
        coroutineScope.launch {
            val going = mutableSetOf<Interaction>()
            var fadeIn: Job? = null
            var fadeOut: Job? = null
            interactions.interactions.collect { interaction ->
                val was = going.isNotEmpty()
                when (interaction) {
                    is PressInteraction.Press, is HoverInteraction.Enter, is FocusInteraction.Focus -> {
                        going += interaction
                    }

                    is PressInteraction.Release -> {
                        going -= interaction.press
                    }

                    is PressInteraction.Cancel -> {
                        going -= interaction.press
                    }

                    is HoverInteraction.Exit -> {
                        going -= interaction.enter
                    }

                    is FocusInteraction.Unfocus -> {
                        going -= interaction.focus
                    }
                }
                val isOn = going.isNotEmpty()
                if (isOn && !was) {
                    fadeOut?.cancel()
                    fadeIn = launch { shown.animateTo(1f, fade) }
                } else if (was && !isOn) {
                    val before = fadeIn
                    fadeOut =
                        launch {
                            // A quick tap is over before it would be seen.
                            before?.join()
                            shown.animateTo(0f, fade)
                        }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        if (shown.value > 0f) drawRect(color, alpha = shown.value)
        drawContent()
    }
}
