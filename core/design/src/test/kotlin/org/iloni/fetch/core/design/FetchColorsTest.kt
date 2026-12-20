package org.iloni.fetch.core.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FetchColorsTest {
    private val schemes = listOf(LightFetchColors, DarkFetchColors)

    @Test
    fun textClearsAaOnEverySurface() {
        for (colors in schemes) {
            for (surface in colors.surfaces()) {
                assertAtLeast(7f, colors.content, surface, "content", colors)
                assertAtLeast(4.5f, colors.contentMuted, surface, "muted content", colors)
                assertAtLeast(4.5f, colors.accent, surface, "accent", colors)
            }
            assertAtLeast(4.5f, colors.onAccent, colors.accent, "lettering on accent", colors)
        }
    }

    @Test
    fun textClearsAaOnGlass() {
        for (colors in schemes) {
            val glass = colors.glassTint.compositeOverOpaque(colors.background)
            assertAtLeast(7f, colors.content, glass, "content on glass", colors)
            assertAtLeast(4.5f, colors.accent, glass, "accent on glass", colors)
        }
    }

    @Test
    fun royalIrisMatchesTheBrandSource() {
        val tokens = File(brandRoot(), "stable/fetch-stable-tokens.json").readText()
        val expected =
            mapOf(
                "backgroundStart" to FetchPalette.RoyalIrisStart,
                "backgroundMid" to FetchPalette.RoyalIrisMid,
                "backgroundEnd" to FetchPalette.RoyalIrisEnd,
            )
        for ((token, color) in expected) {
            val hex =
                Regex("\"$token\"\\s*:\\s*\\{[^}]*?\"hex\"\\s*:\\s*\"(#[0-9A-Fa-f]{6})\"")
                    .find(tokens)
                    ?.groupValues
                    ?.get(1)
            assertEquals("$token in the brand tokens", hex?.uppercase(), color.toHex())
        }
    }

    @Test
    fun contrastRatioMatchesWcagExtremes() {
        assertEquals(21f, contrastRatio(Color.Black, Color.White), 0.01f)
        assertEquals(1f, contrastRatio(Color.White, Color.White), 0.01f)
    }

    private fun FetchColors.surfaces() = listOf(background, surface, surfaceElevated, secondary)

    private fun Color.compositeOverOpaque(background: Color): Color =
        Color(
            red = red * alpha + background.red * (1 - alpha),
            green = green * alpha + background.green * (1 - alpha),
            blue = blue * alpha + background.blue * (1 - alpha),
        )

    private fun Color.toHex() = "#%06X".format(toArgb() and 0xFFFFFF)

    private fun assertAtLeast(
        minimum: Float,
        foreground: Color,
        background: Color,
        what: String,
        colors: FetchColors,
    ) {
        val ratio = contrastRatio(foreground, background)
        val scheme = if (colors.isDark) "dark" else "light"
        assertTrue(
            "$what ${foreground.toHex()} on ${background.toHex()} is $ratio:1 in $scheme, below $minimum:1",
            ratio >= minimum,
        )
    }

    private fun brandRoot(): File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "branding") }
            .first { it.isDirectory }
}
