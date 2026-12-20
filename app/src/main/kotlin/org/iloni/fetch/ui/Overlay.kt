package org.iloni.fetch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput

/**
 * The invisible layer under a menu or sheet: a tap on it dismisses. It is the overlay's
 * sibling, not its parent, so the overlay's own semantics are not merged into a click.
 */
@Composable
fun DismissScrim(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
    )
}

/** Keeps taps on an overlay's empty areas from falling through to the [DismissScrim] below. */
fun Modifier.consumeTaps(): Modifier = pointerInput(Unit) { detectTapGestures { } }
