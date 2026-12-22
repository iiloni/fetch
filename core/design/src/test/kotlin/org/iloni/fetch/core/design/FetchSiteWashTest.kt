package org.iloni.fetch.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** The open site's color over glass: faint, legible over any page and any hue, and cheap to change. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FetchSiteWashTest {
    @get:Rule
    val compose = createComposeRule()

    private val schemes = mapOf("light" to LightFetchColors, "dark" to DarkFetchColors, "black" to BlackFetchColors)

    /** Every hue, from pale to vivid and from dark to light. */
    private val siteColors =
        (0 until 360 step 10).flatMap { hue ->
            listOf(0.1f, 0.4f, 1f).flatMap { saturation ->
                listOf(0.15f, 0.5f, 1f).map { value -> Color.hsv(hue.toFloat(), saturation, value) }
            }
        }

    /** Whole, and part way through fading in or out. */
    private fun washes(colors: FetchColors) =
        siteColors
            .map { fetchSiteWash(it, colors) }
            .distinct()
            .flatMap { wash -> listOf(wash, wash.copy(alpha = wash.alpha / 2)) }

    @Test
    fun everyTextRoleStaysLegibleOnWashedGlassOverAnyPage() {
        for ((scheme, colors) in schemes) {
            val roles =
                mapOf(
                    "content" to (colors.content to 7f),
                    "muted" to (colors.contentMuted to 4.5f),
                    "accent" to (colors.accent to 4.5f),
                    "destructive" to (colors.destructive to 4.5f),
                )
            val fills =
                PAGES.plus(colors.background).flatMap { page ->
                    listOf(colors.glassThickTint, colors.glassFallbackTint).map { it.compositeOver(page) }
                } + colors.surfaceElevated
            for (wash in washes(colors)) {
                for (fill in fills) {
                    val glass = wash.compositeOver(fill)
                    for ((role, pair) in roles) assertContrast(pair.second, pair.first, glass, "$role in $scheme")
                }
            }
        }
    }

    @Test
    fun thinGlassKeepsContentAndAccentFillsOverAnyPage() {
        for ((scheme, colors) in schemes) {
            for (page in PAGES + colors.background) {
                for (wash in washes(colors)) {
                    val glass = wash.compositeOver(colors.glassTint.compositeOver(page))
                    assertContrast(4.5f, colors.content, glass, "content in $scheme")
                    assertContrast(3f, colors.accent, glass, "accent fill in $scheme")
                    // The "Hard refresh" pill, and the active tab's backing.
                    val hardRefresh = colors.accentSubtle.compositeOver(glass)
                    assertContrast(4.5f, colors.content, hardRefresh, "content on the accent wash in $scheme")
                    val activeTab = colors.accentSubtle.compositeOver(colors.glassFallbackTint.compositeOver(glass))
                    assertContrast(7f, colors.content, activeTab, "the active tab's title in $scheme")
                }
            }
        }
    }

    @Test
    fun aPageWithoutAColorOfItsOwnGivesNone() {
        for (colors in schemes.values) {
            for (neutral in listOf(Color.White, Color.Black, Color.Gray, Color(0xFFF8F9FA), Color(0xFF202124))) {
                assertEquals(Color.Transparent, fetchSiteWash(neutral, colors))
            }
        }
    }

    @Test
    fun theWashIsAHintHoweverVividThePage() {
        for ((scheme, colors) in schemes) {
            for (site in siteColors) {
                val wash = fetchSiteWash(site, colors)
                assertTrue("${wash.alpha} in $scheme", wash.alpha <= 0.4f + 0.005f)
                val glass = colors.glassFallbackTint.compositeOver(colors.background)
                val shift = distance(wash.compositeOver(glass), glass)
                assertTrue("${site.hex()} shifts the glass by $shift in $scheme", shift <= 40)
            }
            // Yet there to see, and its own: a red site is redder than a blue one.
            val red = fetchSiteWash(Color(0xFFCC0000), colors).compositeOver(colors.surface)
            val blue = fetchSiteWash(Color(0xFF1A4FD0), colors).compositeOver(colors.surface)
            assertTrue("$scheme: ${red.hex()} and ${blue.hex()}", distance(red, blue) >= 12)
            assertTrue(red.red > blue.red && blue.blue > red.blue)
        }
    }

    @Test
    fun aPalerPageGivesLess() {
        val vivid = fetchSiteWash(Color(0xFF1A4FD0), LightFetchColors)
        val pale = fetchSiteWash(Color(0xFFE3EAF7), LightFetchColors)
        assertTrue("${pale.alpha} of ${vivid.alpha}", pale.alpha < vivid.alpha)
    }

    @Test
    fun glassDrawsTheWashAndKeepsItsStylesAsItChanges() {
        var page by mutableStateOf<Color?>(null)
        val styles = mutableSetOf<FetchGlassStyles>()
        val glasses = mutableSetOf<FetchGlass>()
        var glassCompositions = 0
        compose.setContent {
            FetchTheme(darkTheme = false, reducedMotion = false) {
                CompositionLocalProvider(LocalFetchGlassWash provides rememberFetchSiteWash(page)) {
                    Box(Modifier.size(SIDE).background(FetchTheme.colors.background).testTag(TAG)) {
                        val glass = FetchTheme.glass
                        glassCompositions++
                        styles += glass.styles
                        glasses += glass
                        Box(Modifier.size(SIDE).fetchGlass(glass, FetchTheme.shapes.card))
                    }
                }
            }
        }
        val colors = LightFetchColors
        val plain = colors.glassFallbackTint.compositeOver(colors.background)
        assertClose(plain, center())
        val before = compose.runOnIdle { glassCompositions }

        for (site in listOf(Color(0xFFCC0000), Color(0xFF1A4FD0))) {
            compose.runOnIdle { page = site }
            assertClose(fetchSiteWash(site, colors).compositeOver(plain), center())
        }
        compose.runOnIdle { page = null }
        assertClose(plain, center())

        compose.runOnIdle {
            assertEquals("the same glass throughout", 1, glasses.size)
            assertEquals("the same Haze styles throughout", 1, styles.size)
            // Once at most for each of the three pages, however many frames each fade takes.
            assertTrue("$glassCompositions from $before", glassCompositions - before <= 3)
        }
    }

    @Test
    fun aColorThatLooksTheSameStartsNoAnimation() {
        var page by mutableStateOf<Color?>(Color(0xFF1A4FD0))
        lateinit var wash: State<Color>
        compose.setContent {
            FetchTheme(darkTheme = false, reducedMotion = false) { wash = rememberFetchSiteWash(page) }
        }
        val settled = compose.runOnIdle { wash.value }

        compose.runOnIdle { page = Color(0xFF1A5AD0) }
        assertEquals(settled, compose.runOnIdle { wash.value })
        assertNotEquals(settled, fetchSiteWash(Color(0xFF1A5AD0), LightFetchColors))

        compose.runOnIdle { page = Color(0xFFCC0000) }
        assertEquals(
            fetchSiteWash(Color(0xFFCC0000), LightFetchColors).toArgb(),
            compose.runOnIdle { wash.value.toArgb() },
        )
    }

    @Test
    fun theWashFadesInItsOwnHueNotThroughBlack() {
        var page by mutableStateOf<Color?>(null)
        lateinit var wash: State<Color>
        compose.setContent {
            FetchTheme(darkTheme = false, reducedMotion = false) { wash = rememberFetchSiteWash(page) }
        }
        val full = fetchSiteWash(Color(0xFF1A4FD0), LightFetchColors)
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        for (next in listOf(Color(0xFF1A4FD0), null)) {
            change { page = next }
            var seen = 0
            repeat(FADE_FRAMES) {
                compose.mainClock.advanceTimeByFrame()
                val now = compose.runOnUiThread { wash.value }
                if (now.alpha > 0.02f && now.alpha < full.alpha - 0.02f) {
                    seen++
                    assertTrue("${now.hex()} on the way", distance(now.copy(alpha = 1f), full.copy(alpha = 1f)) <= 6)
                }
            }
            assertTrue("it fades rather than jumps", seen > 1)
        }
        assertEquals(0f, compose.runOnUiThread { wash.value.alpha }, 0f)
    }

    @Test
    fun aThemeChangeStartsFromItsOwnWash() {
        var dark by mutableStateOf(false)
        lateinit var wash: State<Color>
        val site = Color(0xFF1A4FD0)
        compose.setContent {
            FetchTheme(darkTheme = dark, reducedMotion = false) { wash = rememberFetchSiteWash(site) }
        }
        val light = compose.runOnIdle { wash }
        compose.mainClock.autoAdvance = false
        change { dark = true }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        assertEquals(fetchSiteWash(site, DarkFetchColors).toArgb(), compose.runOnUiThread { wash.value.toArgb() })
        assertTrue(light !== wash)
    }

    /** Changes state with the clock stopped, and tells the composition, which otherwise waits for idle. */
    private fun change(block: () -> Unit) =
        compose.runOnUiThread {
            block()
            Snapshot.sendApplyNotifications()
        }

    private fun center(): Color {
        val pixels = compose.onNodeWithTag(TAG).captureToImage().toPixelMap()
        return pixels[pixels.width / 2, pixels.height / 2]
    }

    private fun assertContrast(
        minimum: Float,
        foreground: Color,
        background: Color,
        what: String,
    ) {
        val ratio = contrastRatio(foreground, background)
        assertTrue("$what: ${foreground.hex()} on ${background.hex()} is $ratio:1, below $minimum:1", ratio >= minimum)
    }

    private fun assertClose(
        expected: Color,
        actual: Color,
    ) = assertTrue("expected ${expected.hex()}, drew ${actual.hex()}", distance(expected, actual) <= 3)

    private fun distance(
        a: Color,
        b: Color,
    ) = listOf(a.red - b.red, a.green - b.green, a.blue - b.blue).maxOf { abs(it * 255).toInt() }

    private fun Color.hex() = "#%08X".format(toArgb())

    private companion object {
        val PAGES = listOf(Color.Black, Color.White)
        val SIDE = 80.dp
        const val TAG = "page"
        const val FADE_FRAMES = 60
    }
}
