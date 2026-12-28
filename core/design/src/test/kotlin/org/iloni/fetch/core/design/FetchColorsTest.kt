package org.iloni.fetch.core.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.pow

class FetchColorsTest {
    private val schemes = listOf(LightFetchColors, DarkFetchColors, BlackFetchColors)

    /** The page behind glass can be anything; these are its extremes. */
    private val worstCasePages = listOf(Color.Black, Color.White)

    @Test
    fun textClearsAaOnEverySurface() {
        for (colors in schemes) {
            for ((name, surface) in colors.surfaces()) {
                colors.assertText(surface, "on $name")
            }
        }
    }

    @Test
    fun letteringClearsAaOnFilledControls() {
        for (colors in schemes) {
            colors.assertPair(4.5f, colors.onAccent, colors.accent, "lettering on accent")
            colors.assertPair(4.5f, colors.onDestructive, colors.destructive, "lettering on destructive")
            colors.assertPair(4.5f, colors.onPrivateAccent, colors.privateAccent, "lettering on private accent")
        }
    }

    @Test
    fun selectedTintKeepsItsTextLegible() {
        for (colors in schemes) {
            for ((name, surface) in colors.surfaces() - "secondary") {
                val selected = colors.accentSubtle.compositeOver(surface)
                colors.assertPair(7f, colors.content, selected, "content on accentSubtle over $name")
                colors.assertPair(4.5f, colors.contentMuted, selected, "muted on accentSubtle over $name")
                colors.assertPair(4.5f, colors.accent, selected, "accent on accentSubtle over $name")
            }
        }
    }

    @Test
    fun theActiveTabsWashKeepsItsTitleLegibleOverAnyPage() {
        for (colors in schemes) {
            for ((name, wash) in listOf(
                "accent" to colors.accentSubtle,
                "private accent" to colors.privateAccentSubtle,
            )) {
                for (page in worstCasePages + colors.background) {
                    val backing = wash.compositeOver(colors.glassFallbackTint.compositeOver(page))
                    colors.assertPair(7f, colors.content, backing, "content on the $name wash over ${page.toHex()}")
                }
            }
        }
    }

    /** The "Hard refresh" pill: a label on the accent's wash over thin glass, over any page. */
    @Test
    fun theAccentWashOnThinGlassKeepsContentLegibleOverAnyPage() {
        for (colors in schemes) {
            for (page in worstCasePages + colors.background) {
                val washed = colors.accentSubtle.compositeOver(colors.glassTint.compositeOver(page))
                colors.assertPair(4.5f, colors.content, washed, "content on washed thin glass over ${page.toHex()}")
            }
        }
    }

    @Test
    fun thinGlassKeepsContentLegibleOverAnyPage() {
        for (colors in schemes) {
            val overApp = colors.glassTint.compositeOver(colors.background)
            colors.assertText(overApp, "on thin glass over the app background")
            for (page in worstCasePages) {
                val glass = colors.glassTint.compositeOver(page)
                colors.assertPair(4.5f, colors.content, glass, "content on thin glass over ${page.toHex()}")
            }
        }
    }

    @Test
    fun thickAndFallbackGlassKeepEveryTextRoleLegibleOverAnyPage() {
        for (colors in schemes) {
            for ((name, tint) in listOf("thick" to colors.glassThickTint, "fallback" to colors.glassFallbackTint)) {
                for (page in worstCasePages + colors.background) {
                    colors.assertText(tint.compositeOver(page), "on $name glass over ${page.toHex()}")
                }
            }
        }
    }

    /** The address's field on a bar of two rows: an address and buttons, some of them in the accent. */
    @Test
    fun aFieldInTheGlassIsSeenAndKeepsWhatIsOnItLegibleOverAnyPage() {
        for (colors in schemes) {
            colors.assertText(
                colors.glassField.compositeOver(colors.glassTint.compositeOver(colors.background)),
                "in a field over the app background",
            )
            for ((name, tint) in listOf("thin" to colors.glassTint, "fallback" to colors.glassFallbackTint)) {
                for (page in worstCasePages + colors.background) {
                    val glass = tint.compositeOver(page)
                    val field = colors.glassField.compositeOver(glass)
                    val where = "in a field on $name glass over ${page.toHex()}"
                    colors.assertPair(4.5f, colors.content, field, "content $where")
                    colors.assertPair(3f, colors.accent, field, "accent $where")
                    colors.assertPair(3f, colors.privateAccent, field, "private accent $where")
                    colors.assertPair(1.07f, glass, field, "the glass around a field, $where")
                    // Where the buttons beside the address stand on the unfolded card.
                    colors.assertPair(3f, colors.accent, glass, "accent beside a field, $where")
                    colors.assertPair(3f, colors.privateAccent, glass, "private accent beside a field, $where")
                }
            }
        }
    }

    /** The dev console's lists: rows of any text role, and warnings in amber, on one wash over thick glass. */
    @Test
    fun aGroupOfRowsOnThickGlassKeepsEveryTextRoleLegibleOverAnyPage() {
        for (colors in schemes) {
            for ((name, tint) in listOf("thick" to colors.glassThickTint, "fallback" to colors.glassFallbackTint)) {
                for (page in worstCasePages + colors.background) {
                    for (site in List(24) { Color.hsv(it * 15f, 1f, 1f) } + Color.White) {
                        val glass = fetchSiteWash(site, colors).compositeOver(tint.compositeOver(page))
                        val group = colors.glassGroup.compositeOver(glass)
                        val where = "in a group on $name glass over ${page.toHex()}, tinted by ${site.toHex()}"
                        colors.assertText(group, where)
                        colors.assertPair(4.5f, colors.groups.amber, group, "a warning $where")
                        colors.assertPair(4.5f, colors.groups.green, group, "a request that went well $where")
                        // A tint of the site's brings light glass over black so close to the least contrast that little is left.
                        val least = if (site == Color.White) 1.03f else 1.01f
                        colors.assertPair(least, glass, group, "the glass around a group, $where")
                    }
                }
            }
        }
    }

    /** A form in such a group, as a stored entry is: the field being typed in, and what is selected. */
    @Test
    fun aFieldAndASelectedChipInAGroupKeepContentLegibleOverAnyPage() {
        for (colors in schemes) {
            for (tint in listOf(colors.glassThickTint, colors.glassFallbackTint)) {
                for (page in worstCasePages + colors.background) {
                    for (site in List(24) { Color.hsv(it * 15f, 1f, 1f) } + Color.White) {
                        val glass = fetchSiteWash(site, colors).compositeOver(tint.compositeOver(page))
                        val group = colors.glassGroup.compositeOver(glass)
                        val field = colors.glassField.compositeOver(group)
                        val where = "in a group over ${page.toHex()}, tinted by ${site.toHex()}"
                        colors.assertPair(4.5f, colors.content, field, "content in a field $where")
                        colors.assertPair(3f, colors.accent, field, "the cursor in a field $where")
                        colors.assertPair(1.07f, group, field, "a field $where")
                        val chip = colors.accentSubtle.compositeOver(group)
                        colors.assertPair(4.5f, colors.content, chip, "content on a selected chip $where")
                    }
                }
            }
        }
    }

    /** Most pages are light, and on those it is to be seen at a glance. */
    @Test
    fun aGroupOfRowsStandsOutMoreOnALightPage() {
        val glass = LightFetchColors.glassThickTint.compositeOver(Color.White)
        LightFetchColors.assertPair(
            1.1f,
            glass,
            LightFetchColors.glassGroup.compositeOver(glass),
            "the glass around a group",
        )
    }

    /**
     * The menu, whose switches are a group like the console's rows, their icons in a field of their own or on the accent. The text keeps
     * its contrast under the finger; muted text, which has none to spare, gives a little of it up for as long.
     */
    @Test
    fun whatIsPressedInTheMenuShowsItAndStaysLegibleOverAnyPage() {
        for (colors in schemes) {
            for (tint in listOf(colors.glassThickTint, colors.glassFallbackTint)) {
                for (page in worstCasePages + colors.background) {
                    for (site in List(24) { Color.hsv(it * 15f, 1f, 1f) } + Color.White) {
                        val glass = fetchSiteWash(site, colors).compositeOver(tint.compositeOver(page))
                        val group = colors.glassGroup.compositeOver(glass)
                        val over = "over ${page.toHex()}, tinted by ${site.toHex()}"
                        for ((name, ground) in listOf("in a group" to group, "on the glass" to glass)) {
                            val pressed = colors.glassPress.compositeOver(ground)
                            colors.assertPair(1.1f, ground, pressed, "a press $name $over")
                            colors.assertPair(7f, colors.content, pressed, "pressed content $name $over")
                            colors.assertPair(3.9f, colors.contentMuted, pressed, "pressed muted text $name $over")
                            colors.assertPair(3f, colors.accent, pressed, "pressed accent $name $over")
                            val field = colors.glassField.compositeOver(pressed)
                            colors.assertPair(3f, colors.content, field, "a pressed switch's icon $name $over")
                        }
                        for (fill in colors.groups.fills) {
                            val tile = colors.glassPress.compositeOver(colors.groups.tint(fill).compositeOver(glass))
                            colors.assertPair(4.5f, colors.content, tile, "a pressed tile's name $over")
                            colors.assertPair(3f, fill, tile, "a pressed tile's icon $over")
                        }
                    }
                }
            }
        }
    }

    /**
     * The dev console: a selected tab or filter, on the glass or in a group, and rows in red, amber and green, all under the finger.
     * As in the menu, colored text gives up a little of its contrast for as long.
     */
    @Test
    fun whatIsPressedInTheDevConsoleShowsItAndStaysLegibleOverAnyPage() {
        for (colors in schemes) {
            for (tint in listOf(colors.glassThickTint, colors.glassFallbackTint)) {
                for (page in worstCasePages + colors.background) {
                    for (site in List(24) { Color.hsv(it * 15f, 1f, 1f) } + Color.White) {
                        val glass = fetchSiteWash(site, colors).compositeOver(tint.compositeOver(page))
                        val group = colors.glassGroup.compositeOver(glass)
                        val over = "over ${page.toHex()}, tinted by ${site.toHex()}"
                        for ((name, ground) in listOf("in a group" to group, "on the glass" to glass)) {
                            val selected = colors.accentSubtle.compositeOver(ground)
                            val pressed = colors.glassPress.compositeOver(selected)
                            colors.assertPair(1.1f, selected, pressed, "a press on what is selected $name $over")
                            colors.assertPair(4.5f, colors.content, pressed, "pressed and selected $name $over")
                        }
                        val row = colors.glassPress.compositeOver(group)
                        colors.assertPair(3.9f, colors.destructive, row, "a pressed error $over")
                        colors.assertPair(4.5f, colors.groups.amber, row, "a pressed warning $over")
                        colors.assertPair(4.2f, colors.groups.green, row, "a pressed request that went well $over")
                    }
                }
            }
            val button = colors.accentPress.compositeOver(colors.accent)
            colors.assertPair(1.1f, colors.accent, button, "a press on a filled button")
            colors.assertPair(4.5f, colors.onAccent, button, "lettering on a pressed button")
        }
    }

    /** What is selected in a window of thick glass: the dev console's chips. */
    @Test
    fun theAccentWashOnThickGlassKeepsContentLegibleOverAnyPage() {
        for (colors in schemes) {
            for (tint in listOf(colors.glassThickTint, colors.glassFallbackTint)) {
                for (page in worstCasePages + colors.background) {
                    val washed = colors.accentSubtle.compositeOver(tint.compositeOver(page))
                    colors.assertPair(7f, colors.content, washed, "content on washed thick glass over ${page.toHex()}")
                }
            }
        }
    }

    /**
     * WCAG 1.4.11: an accent fill that carries meaning without text (the tab count's filled
     * badge, the active tab's monogram, the load progress line) stands out 3:1 from the glass it
     * sits on, whatever page is behind it.
     */
    @Test
    fun accentIndicatorsStandOutFromGlassOverAnyPage() {
        for (colors in schemes) {
            for ((name, tint) in listOf("thin" to colors.glassTint, "fallback" to colors.glassFallbackTint)) {
                for (page in worstCasePages + colors.background) {
                    val glass = tint.compositeOver(page)
                    colors.assertPair(3f, colors.accent, glass, "accent on $name glass over ${page.toHex()}")
                    colors.assertPair(
                        3f,
                        colors.privateAccent,
                        glass,
                        "private accent on $name glass over ${page.toHex()}",
                    )
                }
            }
            colors.assertPair(3f, colors.privateAccent, colors.privateSurface, "private accent on private surface")
        }
    }

    /**
     * Sites draw their icons for a light ground, many of them near black: the plate behind one
     * is opaque and light in either theme, and an accent ring around it still reads.
     */
    @Test
    fun theIconPlateShowsADarkIconInEitherTheme() {
        for (colors in schemes) {
            assertEquals("nothing behind the plate shows through", 1f, colors.iconPlate.alpha)
            colors.assertPair(15f, Color.Black, colors.iconPlate, "a black icon on its plate")
        }
        for (dark in listOf(DarkFetchColors, BlackFetchColors)) {
            for (page in worstCasePages + dark.background) {
                val glass = dark.glassTint.compositeOver(page)
                dark.assertPair(3f, dark.iconPlate, glass, "plate on glass over ${page.toHex()}")
            }
        }
        // On dark the ring is as light as the plate, and stands out from the glass around both.
        LightFetchColors.assertPair(3f, LightFetchColors.accent, LightFetchColors.iconPlate, "accent ring on plate")
    }

    /** A group's label is lettering on its color; its lines and dots stand on glass, the active backing and surfaces. */
    @Test
    fun tabGroupColorsKeepTheirLabelsLegibleAndStandOutWhereverTheyAreDrawn() {
        for (colors in schemes) {
            val glass =
                (worstCasePages + colors.background).flatMap { page ->
                    val backing = colors.glassFallbackTint.compositeOver(page)
                    listOf(
                        colors.glassTint.compositeOver(page),
                        colors.glassThickTint.compositeOver(page),
                        backing,
                        colors.accentSubtle.compositeOver(backing),
                        colors.privateAccentSubtle.compositeOver(backing),
                    )
                }
            for (fill in colors.groups.fills) {
                colors.assertPair(4.5f, colors.groups.onGroup, fill, "lettering on a group's color")
                for (ground in glass + colors.surfaces().values + colors.privateSurface) {
                    colors.assertPair(3f, fill, ground, "a group's color")
                }
            }
            assertEquals(
                "every group color is its own",
                6,
                colors.groups.fills
                    .distinct()
                    .size,
            )
            assertTrue("none passes for the active tab", colors.accent !in colors.groups.fills)
        }
    }

    /** A group's tint lies on the switcher's background and on the strip's glass, with text straight on it. */
    @Test
    fun aGroupsTintKeepsTheTextOnItLegible() {
        for (colors in schemes) {
            for (fill in colors.groups.fills) {
                val tint = colors.groups.tint(fill)
                for (ground in listOf(colors.background, colors.privateSurface)) {
                    val card = tint.compositeOver(ground)
                    colors.assertPair(7f, colors.content, card, "content on a group's card")
                    colors.assertPair(4.5f, colors.groups.onGroup, fill, "a group's tag")
                    colors.assertPair(3f, fill, card, "a group's tag against its card")
                }
                for (page in worstCasePages) {
                    val glass = colors.glassTint.compositeOver(page)
                    colors.assertPair(4.5f, colors.content, tint.compositeOver(glass), "a grouped chip's title")
                }
            }
        }
    }

    /** The menu's tiles, each washed in a group's color, with an icon in it and a name. */
    @Test
    fun aGroupsTintOnThickGlassKeepsItsNameAndIconLegibleOverAnyPage() {
        for (colors in schemes) {
            for (glass in listOf(colors.glassThickTint, colors.glassFallbackTint)) {
                for (page in worstCasePages + colors.background) {
                    for (fill in colors.groups.fills) {
                        val tile = colors.groups.tint(fill).compositeOver(glass.compositeOver(page))
                        colors.assertPair(7f, colors.content, tile, "a tile's name over ${page.toHex()}")
                        colors.assertPair(3f, fill, tile, "a tile's icon over ${page.toHex()}")
                    }
                }
            }
        }
    }

    @Test
    fun privateSurfaceKeepsEveryTextRoleLegible() {
        for (colors in schemes) {
            val surface = colors.privateSurface
            colors.assertPair(7f, colors.content, surface, "content on private surface")
            colors.assertPair(4.5f, colors.contentMuted, surface, "muted on private surface")
            colors.assertPair(4.5f, colors.privateAccent, surface, "private accent on private surface")
            colors.assertPair(4.5f, colors.destructive, surface, "destructive on private surface")
            for ((name, regular) in colors.surfaces()) {
                colors.assertPair(4.5f, colors.privateAccent, regular, "private accent on $name")
            }
        }
    }

    @Test
    fun glassGetsMoreOpaqueAsItCarriesMoreText() {
        for (colors in schemes) {
            assertTrue(colors.glassTint.alpha < colors.glassThickTint.alpha)
            assertTrue(colors.glassThickTint.alpha < colors.glassFallbackTint.alpha)
            assertTrue("fallback glass stays glass, not a slab", colors.glassFallbackTint.alpha < 1f)
            for (overlay in listOf(
                colors.glassBorder,
                colors.glassHighlight,
                colors.glassShadow,
                colors.accentSubtle,
                colors.privateAccentSubtle,
            )) {
                assertTrue("${overlay.toHex()} is an overlay", overlay.alpha in 0.01f..0.95f)
            }
        }
    }

    @Test
    fun theScrimDimsAnyPageButNeverHidesIt() {
        for (colors in schemes) {
            assertTrue(colors.scrim.alpha in 0.3f..0.7f)
            val dimmed = colors.scrim.compositeOver(Color.White)
            assertTrue("a white page gives way", contrastRatio(Color.White, dimmed) > 2f)
            assertTrue(
                "and its text still shows",
                contrastRatio(colors.scrim.compositeOver(Color.Black), dimmed) > 3f,
            )
        }
    }

    @Test
    fun pureBlackIsTrueBlackWithSurfacesThatStillRiseFromIt() {
        val colors = BlackFetchColors
        assertEquals("#000000", colors.background.toHex())
        assertTrue(colors.isDark)
        val rising =
            listOf(
                colors.background,
                colors.surface,
                colors.surfaceElevated,
                colors.secondary,
                colors.border,
            ).map { it.luminance() }
        assertEquals("each step is lighter than the last", rising.sorted().distinct(), rising)
        // Warm like the graphite, and each darker than its own shade of it.
        for ((name, surface) in colors.surfaces() - "background") {
            assertTrue("$name is warm", surface.red > surface.blue)
            val graphite = DarkFetchColors.surfaces().getValue(name)
            assertTrue("$name is darker than graphite", surface.luminance() < graphite.luminance())
        }
        // Private browsing keeps its iris cast.
        assertTrue(colors.privateSurface.blue > colors.privateSurface.red)
    }

    @Test
    fun pureBlackOnlyChangesTheDarkTheme() {
        assertEquals(LightFetchColors, fetchColors(dark = false))
        assertEquals(LightFetchColors, fetchColors(dark = false, pureBlack = true))
        assertEquals(DarkFetchColors, fetchColors(dark = true))
        assertEquals(BlackFetchColors, fetchColors(dark = true, pureBlack = true))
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
        assertEquals(FetchPalette.RoyalIrisMid, LightFetchColors.accent)
        assertEquals(FetchPalette.RoyalIrisEnd, LightFetchColors.privateAccent)
    }

    @Test
    fun liftedIrisesKeepRoyalIrisHue() {
        val brandHue = FetchPalette.RoyalIrisMid.oklchHue()
        for (iris in listOf(FetchPalette.IrisOnDark, FetchPalette.PaleIrisOnDark)) {
            val drift = abs(iris.oklchHue() - brandHue)
            assertTrue("${iris.toHex()} drifts $drift° from Royal Iris", drift <= 12f)
        }
    }

    @Test
    fun contrastRatioMatchesWcagExtremes() {
        assertEquals(21f, contrastRatio(Color.Black, Color.White), 0.01f)
        assertEquals(1f, contrastRatio(Color.White, Color.White), 0.01f)
    }

    private fun FetchColors.surfaces() =
        mapOf(
            "background" to background,
            "surface" to surface,
            "surfaceElevated" to surfaceElevated,
            "secondary" to secondary,
        )

    /** Primary text at AAA, everything else at AA. */
    private fun FetchColors.assertText(
        background: Color,
        where: String,
    ) {
        assertPair(7f, content, background, "content $where")
        assertPair(4.5f, contentMuted, background, "muted $where")
        assertPair(4.5f, accent, background, "accent $where")
        assertPair(4.5f, destructive, background, "destructive $where")
    }

    private fun FetchColors.assertPair(
        minimum: Float,
        foreground: Color,
        background: Color,
        what: String,
    ) {
        val ratio = contrastRatio(foreground, background)
        val scheme = if (isDark) "dark" else "light"
        assertTrue(
            "$what: ${foreground.toHex()} on ${background.toHex()} is $ratio:1 in $scheme, below $minimum:1",
            ratio >= minimum,
        )
    }

    private fun Color.toHex() = "#%06X".format(toArgb() and 0xFFFFFF)

    private fun Color.oklchHue(): Float {
        fun linear(c: Float) = if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
        val (r, g, b) = listOf(red, green, blue).map(::linear)
        val l = cbrt(0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b)
        val m = cbrt(0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b)
        val s = cbrt(0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b)
        val a = 1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s
        val bb = 0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s
        return ((Math.toDegrees(atan2(bb, a).toDouble()) + 360) % 360).toFloat()
    }

    private fun brandRoot(): File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "branding") }
            .first { it.isDirectory }
}
