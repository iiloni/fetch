package org.iloni.fetch.core.engine.gecko

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The packaged extension and the code that listens to it have to agree, and it must stay read-only. */
class PageIconHelperTest {
    private val directory = File("src/main/assets/extensions/favicons")
    private val manifest = JSONObject(File(directory, "manifest.json").readText())
    private val script = File(directory, "favicons.js").readText()

    @Test
    fun theExtensionIsWhereAndWhoTheAppExpects() {
        val gecko = manifest.getJSONObject("browser_specific_settings").getJSONObject("gecko")
        assertEquals(PageIconHelper.ID, gecko.getString("id"))
        assertTrue(PageIconHelper.LOCATION.endsWith("/assets/extensions/favicons/"))
        assertTrue(script.contains("\"${PageIconHelper.NATIVE_APP}\""))
    }

    @Test
    fun itMayOnlyTalkToTheApp() {
        val permissions = manifest.getJSONArray("permissions")
        assertEquals(
            setOf("geckoViewAddons", "nativeMessaging", "nativeMessagingFromContent"),
            (0 until permissions.length()).map(permissions::getString).toSet(),
        )
        // Nothing a page could load to tell that it is Fetch, and nothing running of its own.
        assertFalse(manifest.has("web_accessible_resources"))
        assertFalse(manifest.has("background"))
        for (call in listOf("fetch(", "XMLHttpRequest", "innerHTML", "eval(")) assertFalse(call, call in script)
    }
}
