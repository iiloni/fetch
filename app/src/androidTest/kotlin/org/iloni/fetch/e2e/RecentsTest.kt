package org.iloni.fetch.e2e

import android.graphics.Bitmap
import android.graphics.Color
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.core.data.settings.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/** Fetch's card in Android's app switcher: a regular tab's page is in it, a private tab's never. */
@RunWith(AndroidJUnit4::class)
class RecentsTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    @Test
    fun onlyARegularTabsPageIsInTheAppSwitcher() {
        fetch.open(site.page("/regular", "Regular", "Regular", style = "body { background: #1E8C50 }"))
        fetch.awaitPageShows(GREEN)
        openSwitcher(GREEN)
        fetch.staysTrue("the regular page is in its card", durationMs = 1_000) { shows(GREEN) }
        backByTheCard(GREEN)

        // Dark on a light device, whose own color for a card without a picture is near white.
        fetch.shell("cmd uimode night no")
        runBlocking { fetch.container.settings.setThemeMode(ThemeMode.Dark) }
        fetch.openPrivateTab()
        fetch.goTo(site, site.page("/private", "Private", "Private", style = "body { background: #A020F0 }"))
        fetch.awaitPageShows(PURPLE)

        // Straight from the page, its window is live in the card.
        openSwitcher(PURPLE)
        fetch.await("the private page is covered") { !shows(PURPLE) }
        fetch.staysTrue("the private page is covered", durationMs = 1_000) { !shows(PURPLE) }
        fetch.await("the card says what it is") { middleHasText() }
        backByTheCard(PURPLE)

        // From the home screen, it is what Android kept.
        fetch.leave()
        fetch.press(KeyEvent.KEYCODE_APP_SWITCH)
        fetch.staysTrue("the private page is in no picture", durationMs = 2_000) { !shows(PURPLE) }
        fetch.press(KeyEvent.KEYCODE_HOME)
        fetch.await("the home screen is back") { fetch.screenshot().middle().isDark() }
        fetch.alwaysShows("no light flash on the way back", {
            fetch.comeBack()
            fetch.awaitPageShows(PURPLE)
        }) { !it.middle().isPale() }
    }

    /** From the page in [color], which then no longer reaches the screen's edge. */
    private fun openSwitcher(color: Int) {
        fetch.press(KeyEvent.KEYCODE_APP_SWITCH)
        fetch.await("the app switcher is open") {
            val screen = pixels()
            !screen.getPixel(2, screen.height / 2).isCloseTo(color)
        }
    }

    private fun backByTheCard(color: Int) {
        fetch.staysTrue("the card is at rest", durationMs = 1_000) { true }
        fetch.tapPage(0.5f, 0.45f)
        fetch.awaitPageShows(color)
    }

    /** Whether [color] is anywhere on the screen. */
    private fun shows(color: Int): Boolean {
        val screen = pixels()
        return (0 until screen.height step STEP).any { y ->
            (0 until screen.width step STEP).any { x -> screen.getPixel(x, y).isCloseTo(color) }
        }
    }

    /** Whether something light is written on the dark card, around the screen's middle, where the card is. */
    private fun middleHasText(): Boolean {
        val screen = pixels()
        return (screen.height * 2 / 5 until screen.height * 3 / 5).any { y ->
            (screen.width * 2 / 5 until screen.width * 3 / 5).any { x -> screen.getPixel(x, y).isPale() }
        }
    }

    private fun pixels(): Bitmap = fetch.screenshot().copy(Bitmap.Config.ARGB_8888, false)

    private fun Bitmap.middle(): Int =
        copy(Bitmap.Config.ARGB_8888, false).let { it.getPixel(it.width / 2, it.height / 2) }

    private fun Int.isDark(): Boolean = maxOf(Color.red(this), Color.green(this), Color.blue(this)) < 0x40

    private fun Int.isPale(): Boolean = minOf(Color.red(this), Color.green(this), Color.blue(this)) > 0xE0

    private fun Int.isCloseTo(other: Int): Boolean =
        listOf(Color::red, Color::green, Color::blue).all { abs(it(this) - it(other)) <= 16 }

    private companion object {
        const val STEP = 8
        val GREEN = Color.rgb(0x1E, 0x8C, 0x50)
        val PURPLE = Color.rgb(0xA0, 0x20, 0xF0)
    }
}
