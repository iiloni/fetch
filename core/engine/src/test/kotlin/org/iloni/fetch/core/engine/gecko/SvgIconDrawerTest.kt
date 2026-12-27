package org.iloni.fetch.core.engine.gecko

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What is given to the engine and taken from it. How it copes with bad files is in the end-to-end `SiteIconTest`. */
@RunWith(AndroidJUnit4::class)
class SvgIconDrawerTest {
    @Test
    fun nothingInAFileCanLeaveTheStringItIsIn() {
        val page = svgIconPage("""</script><script>alert("x")</script>"; alert(1); "`${'$'}{alert(2)}""".toByteArray())
        assertEquals("only the page's own script", 2, page.split("<script>").size)
        assertFalse(page, "alert(1)" in page || "alert(2)" in page || "alert(\"x\")" in page)
    }

    @Test
    fun thePageMayLoadNothingButInlineImages() {
        val policy =
            Regex(
                "Content-Security-Policy\" content=\"([^\"]+)",
            ).find(svgIconPage(ByteArray(0)))!!.groupValues[1]
        assertEquals("default-src 'none'; img-src data:; style-src 'unsafe-inline'; script-src 'unsafe-inline'", policy)
    }

    @Test
    fun theLargestFileFitsInTheAddressTheEngineTakes() {
        val page = svgIconPage(ByteArray(MAX_ICON_BYTES)).toByteArray()
        val address = "data:text/html;base64," + Base64.encodeToString(page, Base64.NO_WRAP)
        // GeckoSession.DATA_URI_MAX_LENGTH, beyond which it throws.
        assertTrue(address.length.toString(), address.length <= 2 * 1_024 * 1_024)
    }

    @Test
    fun onlyAnInlinePngOfAnIconsSizeIsAnAnswer() {
        val bytes = byteArrayOf(1, 2, 3)
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        assertArrayEquals(bytes, drawnIcon("data:image/png;base64,$encoded"))
        for (answer in listOf("", "data:image/svg+xml;base64,$encoded", "https://example.com/a.png")) {
            assertNull(answer, drawnIcon(answer))
        }
        assertNull("too long", drawnIcon("data:image/png;base64," + "A".repeat(300_000)))
    }
}
