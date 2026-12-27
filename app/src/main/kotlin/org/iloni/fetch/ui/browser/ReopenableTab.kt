package org.iloni.fetch.ui.browser

import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.TabModel

/**
 * The tab the user closed last, while it is offered: for a few seconds from when it closed, or from when
 * the one closed after it came back. Then the menu still has it. The time runs on while the offer is
 * out of sight, and is longer for whoever has asked Android for more, or explores by touch. While its pill is held for the
 * choice of where the tab comes back ([isHeld]) it stands still, and it begins anew if none is made.
 */
@Composable
internal fun rememberReopenableTab(
    controller: BrowserController,
    isHeld: Boolean = false,
): TabModel? {
    val closed by controller.reopenOffer.collectAsStateWithLifecycle()
    val timeouts = LocalAccessibilityManager.current
    val context = LocalContext.current
    // By its id, as its title may still change.
    LaunchedEffect(controller, closed?.id, isHeld) {
        if (closed == null || isHeld) return@LaunchedEffect
        val explores = context.getSystemService<AccessibilityManager>()?.isTouchExplorationEnabled == true
        val least = if (explores) REOPEN_EXPLORING_MS else REOPEN_MS
        delay(
            timeouts?.calculateRecommendedTimeoutMillis(
                least,
                containsIcons = true,
                containsText = true,
                containsControls = true,
            ) ?: least,
        )
        controller.endReopenOffer()
    }
    return closed
}

/** How long a closed tab is offered. */
internal const val REOPEN_MS = 5_000L

/** The same with a screen reader, which has to find its way there first. */
internal const val REOPEN_EXPLORING_MS = 15_000L
