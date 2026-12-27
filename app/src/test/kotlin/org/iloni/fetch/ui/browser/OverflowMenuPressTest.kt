package org.iloni.fetch.ui.browser

import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.rememberFetchPopover
import org.iloni.fetch.ui.icons.FetchIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** How a press shows in the overflow menu: alike in all that is in it, over the whole of the item's shape at once. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp")
class OverflowMenuPressTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var host: View

    private fun item(
        tag: String,
        checked: Boolean? = null,
    ) = MenuItem(label = tag, icon = FetchIcons.Check, onClick = {}, checked = checked, tag = tag)

    private fun action(tag: String) = MenuAction(label = tag, icon = FetchIcons.Check, onClick = {}, tag = tag)

    private fun show(arrangement: MenuLayout) {
        compose.setContent {
            host = LocalView.current
            FetchTheme(darkTheme = false) {
                OverflowMenu(
                    groups =
                        listOf(
                            MenuGroup(
                                MenuBlock.Switches(listOf(item(SWITCH, checked = false), item("on", checked = true))),
                            ),
                            MenuGroup(MenuBlock.Icons(listOf(item(ICON), item("another")))),
                            MenuGroup(MenuBlock.Tiles(listOf(item(TILE), item("last")))),
                        ),
                    side = UrlPillSide.Right,
                    popover = rememberFetchPopover(open = true),
                    onDismiss = {},
                    actions = listOf(action(TOP), action("beside")),
                    foot = listOf(action(FOOT), action("beside it")),
                    arrangement = arrangement,
                )
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun picture(tag: String): PixelMap {
        // Robolectric can hand back a stale picture until a redraw.
        compose.runOnUiThread { host.invalidate() }
        return compose.onNodeWithTag(tag).captureToImage().toPixelMap()
    }

    /** At the middle of the left and the right side, clear of the icon and the name. */
    private fun PixelMap.sides(): List<Color> = listOf(this[2, height / 2], this[width - 3, height / 2])

    private fun Color.isNear(
        other: Color,
        by: Float = 0.006f,
    ) = maxOf(abs(red - other.red), abs(green - other.green), abs(blue - other.blue)) <= by

    private fun assertPressed(tag: String) {
        val before = picture(tag)
        compose.onNodeWithTag(tag).performTouchInput { down(Offset(width * 0.1f, height / 2f)) }
        // Past the wait to tell a tap from a scroll, and a little into the fade.
        var early: List<Float> = emptyList()
        repeat(FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            val change = picture(tag).sides().zip(before.sides()) { now, then -> then.red - now.red }
            if (early.isEmpty() && change.max() > 0.01f) early = change
        }
        assertTrue("$tag never showed its press", early.isNotEmpty())
        assertTrue("$tag shows it from the finger on: $early", early.max() - early.min() < 0.012f)
        val held = picture(tag)
        assertTrue("$tag held", held.sides().zip(before.sides()).all { (now, then) -> then.red - now.red > 0.03f })
        assertTrue("$tag has round corners", held[0, 0].isNear(before[0, 0]))

        compose.onNodeWithTag(tag).performTouchInput { up() }
        compose.mainClock.advanceTimeBy(SETTLED_MS)
        assertTrue("$tag let go", picture(tag).sides().zip(before.sides()).all { (now, then) -> now.isNear(then) })
    }

    @Test
    fun everyKindOfItemFadesInOverItsWholeShapeAndOutAgain() {
        show(MenuLayout.Grid)
        for (tag in listOf(TOP, SWITCH, ICON, TILE, FOOT)) assertPressed(tag)
    }

    @Test
    fun soDoTheRowsOfAList() {
        show(MenuLayout.List)
        assertPressed(ICON)
    }

    @Test
    fun aQuickTapIsSeenBeforeItFadesOut() {
        show(MenuLayout.Grid)
        val before = picture(ICON).sides()
        compose.onNodeWithTag(ICON).performTouchInput {
            down(center)
            up()
        }
        var most = 0f
        repeat(FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            most = maxOf(most, before[0].red - picture(ICON).sides()[0].red)
        }
        assertTrue("it got to $most", most > 0.03f)
        compose.mainClock.advanceTimeBy(SETTLED_MS)
        assertEquals(before[0].red, picture(ICON).sides()[0].red, 0.006f)
    }

    private companion object {
        const val TOP = "top"
        const val SWITCH = "switch"
        const val ICON = "icon"
        const val TILE = "tile"
        const val FOOT = "foot"
        const val FRAMES = 24
        const val SETTLED_MS = 1_000L
    }
}
