package org.iloni.fetch.core.design

import android.content.Context
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FetchTypographyTest {
    @get:Rule
    val compose = createComposeRule()

    private val type = FetchTypography.Default
    private val styles =
        mapOf(
            "displayLarge" to type.displayLarge,
            "display" to type.display,
            "title" to type.title,
            "address" to type.address,
            "addressInput" to type.addressInput,
            "tabTitle" to type.tabTitle,
            "body" to type.body,
            "bodySmall" to type.bodySmall,
            "label" to type.label,
            "caption" to type.caption,
            "code" to type.code,
        )

    @Test
    fun everyBundledFontLoadsOffline() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fonts =
            listOf(
                R.font.figtree_regular,
                R.font.figtree_medium,
                R.font.figtree_semibold,
                R.font.figtree_bold,
                R.font.bricolage_grotesque_semibold,
                R.font.bricolage_grotesque_bold,
                R.font.bricolage_grotesque_extrabold,
            )
        for (font in fonts) {
            assertNotNull(context.resources.getResourceEntryName(font), context.resources.getFont(font))
        }
    }

    @Test
    fun displayIsBricolageAndInterfaceIsFigtree() {
        for (name in listOf("displayLarge", "display", "title")) {
            assertEquals(name, FetchFonts.BricolageGrotesque, styles.getValue(name).fontFamily)
        }
        for (name in styles.keys - setOf("displayLarge", "display", "title", "code")) {
            assertEquals(name, FetchFonts.Figtree, styles.getValue(name).fontFamily)
        }
        assertEquals("the device's own", FontFamily.Monospace, type.code.fontFamily)
    }

    @Test
    fun everyWeightInUseIsBundled() {
        val figtree = setOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)
        val bricolage = setOf(FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold)
        for ((name, style) in styles - "code") {
            val bundled = if (style.fontFamily == FetchFonts.Figtree) figtree else bricolage
            assertTrue("$name uses ${style.fontWeight}", style.fontWeight in bundled)
        }
    }

    @Test
    fun textStaysReadableOnSmallScreens() {
        for ((name, style) in styles) {
            assertTrue("$name is ${style.fontSize}", style.fontSize.value >= 12f)
            assertTrue("$name's line height is tighter than its size", style.lineHeight.value >= style.fontSize.value)
        }
        assertTrue("running text has room to breathe", type.body.lineHeight.value >= type.body.fontSize.value * 1.4f)
    }

    @Test
    fun textRendersInTheBundledFaces() {
        compose.setContent {
            FetchTheme {
                Text("Fetch", style = FetchTheme.typography.displayLarge)
                Text("example.org", style = FetchTheme.typography.address)
            }
        }
        compose.onNodeWithText("Fetch").assertIsDisplayed()
        compose.onNodeWithText("example.org").assertIsDisplayed()
    }
}
