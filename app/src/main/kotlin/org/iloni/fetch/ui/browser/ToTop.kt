package org.iloni.fetch.ui.browser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.iloni.fetch.core.engine.EngineSession

/**
 * Whether [page] is a [screen] or more down, for the button to its top. It follows every scroll report, but only its answer is
 * state, so nothing recomposes while the page scrolls.
 */
@Composable
internal fun rememberIsFarDown(
    page: EngineSession?,
    screen: Int,
): Boolean {
    var isFar by remember(page) { mutableStateOf(page != null && page.scroll.value.scrollY >= screen) }
    LaunchedEffect(page, screen) { page?.scroll?.collect { isFar = it.scrollY >= screen } }
    return isFar
}
