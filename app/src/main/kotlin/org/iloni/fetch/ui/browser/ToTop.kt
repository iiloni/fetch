package org.iloni.fetch.ui.browser

import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.getSystemService
import kotlinx.coroutines.delay
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.ui.bar.ToTopOffer

/**
 * The offer to go back to the top of [page], in a window [screen] high in dp. It ends once the page has rested for a while: longer
 * by Android's own setting or with a screen reader.
 */
@Composable
internal fun rememberToTopOffer(
    page: EngineSession?,
    screen: Int,
): ToTopOffer {
    val offer = remember { ToTopOffer() }
    val height by rememberUpdatedState(screen)
    LaunchedEffect(page) {
        val scroll = page?.scroll
        offer.reset(scroll?.value?.scrollY ?: 0)
        if (scroll == null) return@LaunchedEffect
        var placements = scroll.value.placements
        scroll.collect {
            if (it.placements == placements) {
                offer.scrolledTo(it.scrollY, height)
            } else {
                placements = it.placements
                offer.reset(it.scrollY)
            }
        }
    }
    val timeouts = LocalAccessibilityManager.current
    val context = LocalContext.current
    LaunchedEffect(offer.isTimed) {
        if (!offer.isTimed) return@LaunchedEffect
        val explores = context.getSystemService<AccessibilityManager>()?.isTouchExplorationEnabled == true
        val least = if (explores) TO_TOP_EXPLORING_MS else TO_TOP_MS
        val rest =
            timeouts?.calculateRecommendedTimeoutMillis(least, containsIcons = true, containsControls = true) ?: least
        // Looked at now and then, rather than timed anew with every frame of a scroll.
        var quiet = 0
        while (quiet < REST_CHECKS) {
            val moves = offer.moves
            delay(rest / REST_CHECKS)
            quiet = if (offer.moves == moves) quiet + 1 else 0
        }
        offer.rested()
    }
    return offer
}

/** How long the button stays once the page rests. */
internal const val TO_TOP_MS = 3_000L

/** The same with a screen reader, which has to find its way there first. */
internal const val TO_TOP_EXPLORING_MS = 15_000L
private const val REST_CHECKS = 6
