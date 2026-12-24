package org.iloni.fetch.ui.peek

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.ui.window.FloatingWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A drag on the preview's controls that something else puts an end to. */
@RunWith(AndroidJUnit4::class)
class PeekDragTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aDragCutShortLetsTheWindowGoBackToItsPlace() {
        lateinit var window: FloatingWindow
        var onDismiss by mutableStateOf({})
        compose.setContent {
            val scope = rememberCoroutineScope()
            window = remember { FloatingWindow(scope, { 0f }, startsOpen = true).also { it.rest = REST } }
            Box(Modifier.size(200.dp).testTag("controls").dragsAway(window, { Offset.Zero }, onDismiss))
        }
        compose.onNodeWithTag("controls").performTouchInput {
            down(center)
            repeat(4) { moveBy(Offset(0f, 20f)) }
        }
        compose.runOnIdle { assertNotEquals(REST, window.pose.bounds) }
        // Starts the gesture over, without a word to the one under way.
        val before = onDismiss
        onDismiss = { before() }
        compose.waitForIdle()
        assertEquals(REST, window.pose.bounds)
    }

    private companion object {
        val REST = Rect(24f, 80f, 1_056f, 2_080f)
    }
}
