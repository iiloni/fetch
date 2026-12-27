package org.iloni.fetch.ui.browser

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.ui.split.focusesPane
import org.junit.Assert.assertEquals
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
                for (index in pages.indices) {
                    val isActive = active == index
                    AndroidView(
                        factory = { Page(it).also { page -> pages[index] = page } },
                        modifier =
                            Modifier
                                .focusesPane(SplitSlot.entries[index], isActive, "Page", onFocus = { active = index })
                                .size(100.dp)
                                .takesKeys(isActive, keyboard = { 0 }),
                    )
                }
            }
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
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        show()
        assertKeysFollow()
    }
}
