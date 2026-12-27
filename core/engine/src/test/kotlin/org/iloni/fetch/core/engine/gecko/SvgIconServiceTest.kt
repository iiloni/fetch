package org.iloni.fetch.core.engine.gecko

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** What is drawn. That a file cannot do harm in its process is in the end-to-end `SiteIconTest`. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SvgIconServiceTest {
    @Test
    fun aFileIsDrawnAtTheSizeShownWhateverSizeItSays() {
        val whole = "<rect width='100%' height='100%' fill='#00AA00'/>"
        for (size in listOf(
            "",
            "viewBox='0 0 8 8'",
            "width='30000' height='30000'",
            "width='1em' height='1em' viewBox='0 0 8 8'",
        )) {
            val icon = drawn("<svg xmlns='http://www.w3.org/2000/svg' $size>$whole</svg>")
            assertEquals(size, listOf(96, 96), listOf(icon.width, icon.height))
            for (at in listOf(1, 48, 94)) assertEquals("$size at $at", GREEN, icon.getPixel(at, at))
        }
    }

    @Test
    fun aFileThatIsNotSquareKeepsItsShape() {
        val wide = "<rect width='16' height='8' fill='#00AA00'/>"
        for (size in listOf("viewBox='0 0 16 8' preserveAspectRatio='none'", "width='16' height='8'")) {
            val icon = drawn("<svg xmlns='http://www.w3.org/2000/svg' $size>$wide</svg>")
            assertEquals(size, GREEN, icon.getPixel(1, 48))
            assertEquals(size, Color.TRANSPARENT, icon.getPixel(48, 10))
        }
    }

    @Test
    fun aFileWithStylesForBothThemesIsDrawnAsInALightOne() {
        val dark = "@media (prefers-color-scheme: dark) { rect { fill: #FF0000 } }"
        val light = "rect { fill: #00AA00 }"
        for (
        style in listOf(
            "$light $dark",
            "$dark $light",
            "$dark @media screen and (prefers-color-scheme:light) { $light }",
            "@media(prefers-color-scheme:light){$light}$dark",
            "@media not (prefers-color-scheme: dark) { $light } $dark",
            "$light @media not all and (prefers-color-scheme: light) { rect { fill: #FF0000 } }",
            "@media (prefers-reduced-motion: reduce) { rect { fill: #FF0000 } } $light",
            "@media screen and (min-width: 1px) and (max-width: 2px) { rect { fill: #FF0000 } } $light",
        )
        ) {
            val icon =
                drawn(
                    "<svg xmlns='http://www.w3.org/2000/svg'><style>$style</style><rect width='96' height='96'/></svg>",
                )
            assertEquals(style, GREEN, icon.getPixel(48, 48))
        }
    }

    @Test
    fun aFileThatCannotBeDrawnGivesNothing() {
        val nested = "<svg xmlns='http://www.w3.org/2000/svg'>${"<g>".repeat(100_000)}${"</g>".repeat(100_000)}</svg>"
        for (file in listOf(
            "",
            "not found",
            "<html></html>",
            "<svg xmlns='http://www.w3.org/2000/svg'><rect",
            nested,
        )) {
            assertNull(file.take(50), drawSvgIcon(file.toByteArray()))
        }
    }

    @Test
    fun aColorThatIsNotKnownLeavesTheOneBeforeIt() {
        val wide = "color(display-p3 0.5252 0.2300 1.0000)"
        for (rect in listOf(
            "<rect width='8' height='8' style='fill:#00AA00;fill:$wide;fill-opacity:1;'/>",
            "<style>rect { fill: #00AA00; fill: $wide }</style><rect width='8' height='8'/>",
            "<style>rect { fill: #00AA00; fill: $wide !important; }</style><rect width='8' height='8'/>",
            "<style>path{fill:$wide}rect{fill:#00AA00}</style><rect width='8' height='8'/>",
            "<rect width='8' height='8' style='fill:#00AA00;fill:$wide!important'/>",
        )) {
            val icon = drawn("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 8 8'>$rect</svg>")
            assertEquals(rect, GREEN, icon.getPixel(48, 48))
        }
    }

    @Test
    fun stylesForAGroupApply() {
        for (style in listOf("g{fill:#00AA00}", "svg > g { fill: #00AA00 }", "a,g.a rect{fill:#00AA00}")) {
            val group = "<g class='a'><rect width='8' height='8'/></g>"
            val icon =
                drawn(
                    "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 8 8' fill='none'>$group<style>$style</style></svg>",
                )
            assertEquals(style, GREEN, icon.getPixel(48, 48))
        }
    }

    private fun drawn(svg: String): Bitmap {
        val png = checkNotNull(drawSvgIcon(svg.toByteArray())) { "nothing drawn of $svg" }
        return BitmapFactory.decodeByteArray(png, 0, png.size)
    }

    private companion object {
        val GREEN = Color.rgb(0, 0xAA, 0)
    }
}
