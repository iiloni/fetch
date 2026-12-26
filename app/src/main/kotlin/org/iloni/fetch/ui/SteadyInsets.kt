package org.iloni.fetch.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable

/**
 * [safeDrawing], with the room of the status bar kept while that is hidden, as it is for a window parked in its place
 * ([org.iloni.fetch.ui.window.EdgeWindowState.isInStatusBar]): nothing moves as it goes and comes.
 */
@OptIn(ExperimentalLayoutApi::class)
internal val WindowInsets.Companion.steadyDrawing: WindowInsets
    @Composable get() = safeDrawing.union(statusBarsIgnoringVisibility.only(WindowInsetsSides.Top))
