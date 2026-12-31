package org.iloni.fetch.core.engine.gecko

import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** What counts as the user's own hand on the page, after which its scrolling is theirs. */
@RunWith(RobolectricTestRunner::class)
class FetchGeckoViewInputTest {
    private var inputs = 0
    private val view = FetchGeckoView(RuntimeEnvironment.getApplication()).apply { onUserInput = { inputs++ } }

    private fun motion(action: Int) = MotionEvent.obtain(0L, 0L, action, 10f, 10f, 0)

    @Test
    fun aWheelIsButAPointerPassingOverIsNot() {
        view.onGenericMotionEvent(motion(MotionEvent.ACTION_HOVER_MOVE))
        assertEquals(0, inputs)
        view.onGenericMotionEvent(motion(MotionEvent.ACTION_SCROLL))
        assertEquals(1, inputs)
    }

    /** The page may have taken the place of another under it. */
    @Test
    fun soIsAFingerThatIsAlreadyDown() {
        view.onTouchEvent(motion(MotionEvent.ACTION_MOVE))
        assertEquals(1, inputs)
    }

    @Test
    fun soIsAKeyButNotTheVolume() {
        view.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP))
        assertEquals(0, inputs)
        view.onKeyDown(KeyEvent.KEYCODE_SPACE, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE))
        assertEquals(1, inputs)
    }

    @Test
    fun onlySomeKeysScroll() {
        val scrolling = mutableListOf<Int>()
        for (key in listOf(
            KeyEvent.KEYCODE_A,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_MOVE_HOME,
            KeyEvent.KEYCODE_PAGE_DOWN,
        )) {
            view.onScrollInput = { scrolling += key }
            view.onKeyDown(key, KeyEvent(KeyEvent.ACTION_DOWN, key))
        }
        assertEquals(listOf(KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_PAGE_DOWN), scrolling)
    }

    @Test
    fun soIsAScreenReadersScrollButNotItsFocus() {
        val done = mutableListOf<Int>()
        val gecko =
            object : AccessibilityNodeProvider() {
                override fun performAction(
                    virtualViewId: Int,
                    action: Int,
                    arguments: Bundle?,
                ) = done.add(action)
            }
        view.accessibilityDelegate =
            object : View.AccessibilityDelegate() {
                override fun getAccessibilityNodeProvider(host: View) = gecko
            }
        val provider = checkNotNull(view.accessibilityNodeProvider)
        assertSame(provider, view.accessibilityNodeProvider)

        provider.performAction(View.NO_ID, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        assertEquals(0, inputs)
        provider.performAction(View.NO_ID, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null)
        assertEquals(1, inputs)
        assertEquals(
            "GeckoView hears of both",
            listOf(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD),
            done,
        )
    }
}
