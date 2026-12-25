package org.iloni.fetch.e2e

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.core.data.settings.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** Which pages are darkened, told by colors that only the real engine computes. */
@RunWith(AndroidJUnit4::class)
class DarkPagesTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private var paths = 0

    @Test
    fun aPageDarkByItselfKeepsItsColorsWhateverTheyAreWrittenIn() {
        darkPagesAreOn()
        for ((dark, light) in COLORS) {
            fetch.open(page(background = dark, text = light))
            fetch.awaitPageShows(DARK)
        }
    }

    @Test
    fun aLightPageIsDarkenedWhateverItsColorsAreWrittenIn() {
        darkPagesAreOn()
        for ((dark, light) in COLORS) {
            fetch.open(page(background = light, text = dark))
            fetch.awaitPageShows(DARKENED)
            // A page is darkened from its start, and let go once it turns out to be dark by itself.
            fetch.staysTrue("a page in $light is darkened", durationMs = 1_000) { fetch.pageShows(DARKENED) }
        }
    }

    /**
     * Says nothing of its theme but in its colors. Its content ends above the places [FetchDriver.pageShows]
     * looks at: Dark Reader leaves many a dark background as it is, but not the room below the content.
     */
    private fun page(
        background: String,
        text: String,
    ) = site.page(
        "/${paths++}",
        "Colors",
        "<p>$background</p>",
        style = "html { color: $text } body { background: $background }",
    )

    private fun darkPagesAreOn() {
        fetch.open(page(background = "#F4F1EA", text = "#0F5132"))
        runBlocking {
            fetch.container.settings.setThemeMode(ThemeMode.Dark)
            fetch.container.settings.setDarkPages(true)
        }
        fetch.awaitPageShows(DARKENED)
    }

    private companion object {
        val DARK = Color.rgb(0x0F, 0x51, 0x32)

        /** What Dark Reader puts behind a page. */
        val DARKENED = Color.rgb(0x18, 0x1A, 0x1B)

        /** [DARK] and a near white, in the formats Gecko computes to `rgb()` and in those it keeps. */
        val COLORS =
            listOf(
                "#0F5132" to "#F4F1EA",
                "oklch(0.3864 0.0832 157.54)" to "oklch(0.9585 0.0098 87.47)",
                "oklab(0.3864 -0.0769 0.0318)" to "oklab(0.9585 0.0004 0.0098)",
                "lch(29.9075 29.8701 155.71)" to "lch(95.2345 3.7657 87.89)",
                "lab(29.9075 -27.2259 12.287)" to "lab(95.2345 0.1385 3.7632)",
                "color(srgb 0.0588 0.3176 0.1961)" to "color(srgb 0.9569 0.9451 0.9176)",
                "color(display-p3 0.1453 0.3127 0.2062)" to "color(display-p3 0.9548 0.9455 0.9204)",
                "color-mix(in oklab, #0F5132, #0F5132)" to "color-mix(in oklab, #F4F1EA, #F4F1EA)",
            )
    }
}
