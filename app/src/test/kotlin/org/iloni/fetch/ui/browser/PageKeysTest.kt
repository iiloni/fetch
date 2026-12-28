package org.iloni.fetch.ui.browser

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.iloni.fetch.ui.split.focusesPane
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The keys between two pages that are Android views, as the engine's are: each has a focus of its own besides Compose's. */
@RunWith(AndroidJUnit4::class)
class PageKeysTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var active by mutableIntStateOf(0)
    private val pages = arrayOfNulls<View>(2)

    private class Page(
        context: Context,
    ) : FrameLayout(context) {
        init {
            isFocusable = true
            isFocusableInTouchMode = true
            descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        }
    }

    private fun show() =
        compose.setContent {
            Column {
                for (index in pages.indices) PageIn(index, tag = "page$index")
            }
        }

    @Composable
    private fun PageIn(
        index: Int,
        tag: String?,
    ) {
        val isActive = active == index
        AndroidView(
            factory = { Page(it).also { page -> pages[index] = page } },
            modifier =
                Modifier
                    .focusesPane(tag, isActive, "Page", onFocus = { active = index })
                    .size(100.dp)
                    .takesKeys(isActive, keyboard = { 0 }),
        )
    }

    /** A window takes the mode that is on as it is made. */
    private fun useKeyboard() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        compose.activityRule.scenario.recreate()
        assertFalse(compose.activity.window.decorView.isInTouchMode)
    }

    private fun assertKeysFollow() {
        for (turn in listOf(0, 1, 0, 1, 1, 0)) {
            compose.runOnIdle { active = turn }
            compose.waitForIdle()
            assertEquals("the bar's page", turn, active)
            assertEquals("the keys of page $turn", listOf(turn == 0, turn == 1), pages.map { it!!.isFocused })
        }
    }

    @Test
    fun theyGoWithTheFocusedPaneByTouch() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
        show()
        assertKeysFollow()
    }

    @Test
    fun theyGoWithTheFocusedPaneByKeyboard() {
        useKeyboard()
        show()
        assertKeysFollow()
    }

    /**
     * The page that was alone on the screen has the keys, and the other one takes a moment to come up. There is nobody else
     * to have them until then, so Android gives them back to the page that lets them go. That is not the user's choice.
     */
    @Test
    fun aPageThatOpensBesideAnotherHasTheBarAndTheKeys() {
        useKeyboard()
        active = 1
        var isPair by mutableStateOf(false)
        var isUp by mutableStateOf(false)
        compose.setContent {
            Column {
                if (isUp) key(0) { PageIn(0, tag = "page0") }
                key(1) { PageIn(1, tag = "page1".takeIf { isPair }) }
            }
        }
        compose.waitForIdle()
        assertTrue("the keys are the page's", pages[1]!!.isFocused)

        compose.runOnIdle {
            isPair = true
            active = 0
        }
        compose.waitForIdle()
        assertEquals("the bar's page as the other comes up", 0, active)
        compose.runOnIdle { isUp = true }
        compose.waitForIdle()
        assertEquals("the bar's page", 0, active)
        assertEquals("the keys", listOf(true, false), pages.map { it!!.isFocused })
    }
}
