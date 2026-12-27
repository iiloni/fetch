package org.iloni.fetch.core.engine.gecko

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val PAGE = "https://example.com/article?id=1"
private const val FALLBACK = "https://example.com/favicon.ico"

@RunWith(AndroidJUnit4::class)
class PageIconMessagesTest {
    private fun choices(vararg icons: DeclaredIcon) = iconChoices(PAGE, icons.toList()).map { it.url }

    @Test
    fun readsTheIconsAPageDeclares() {
        val message =
            JSONObject(
                """{"icons":[{"href":"https://example.com/a.png","rel":"icon","sizes":"32x32","type":"image/png"},
                    "junk",{"rel":"icon"},{"href":"https://example.com/b.png"}]}""",
            )
        assertEquals(
            listOf(
                DeclaredIcon("https://example.com/a.png", "icon", "32x32", "image/png"),
                DeclaredIcon("https://example.com/b.png", "", "", ""),
            ),
            declaredIcons(message),
        )
    }

    @Test
    fun aMessageThatIsNotAboutIconsIsNothing() {
        assertNull(declaredIcons(null))
        assertNull(declaredIcons("icons"))
        assertNull(declaredIcons(JSONObject("""{"icons":"https://example.com/a.png"}""")))
        assertEquals(emptyList<DeclaredIcon>(), declaredIcons(JSONObject("""{"icons":[]}""")))
    }

    @Test
    fun aPageCannotFloodTheAppWithIconsOrEndlessAddresses() {
        val many = (0 until 500).joinToString(",") { """{"href":"https://example.com/$it.png"}""" }
        assertEquals(32, declaredIcons(JSONObject("""{"icons":[$many]}"""))?.size)
        val long = "https://example.com/" + "a".repeat(5_000)
        assertEquals(emptyList<DeclaredIcon>(), declaredIcons(JSONObject("""{"icons":[{"href":"$long"}]}""")))
    }

    @Test
    fun aPageWithoutIconsGetsItsSitesFavicon() {
        assertEquals(listOf(FALLBACK), choices())
        assertEquals(
            listOf("http://example.com:8080/favicon.ico"),
            iconChoices("http://user:secret@example.com:8080/x", emptyList()).map { it.url },
        )
    }

    @Test
    fun onlyWebPagesHaveIcons() {
        for (page in listOf("", "about:blank", "file:///sdcard/a.html", "resource://android/x", "data:text/html,x")) {
            assertEquals(
                page,
                emptyList<IconChoice>(),
                iconChoices(page, listOf(DeclaredIcon("https://example.com/a.png"))),
            )
        }
    }

    @Test
    fun theIconNearestTheSizeShownIsTriedFirst() {
        val small = DeclaredIcon("https://example.com/16.png", sizes = "16x16")
        val right = DeclaredIcon("https://example.com/96.png", sizes = "96x96")
        val huge = DeclaredIcon("https://example.com/512.png", sizes = "512x512")
        val touch = DeclaredIcon("https://example.com/touch.png", rel = "apple-touch-icon")
        assertEquals(listOf(right.url, huge.url, FALLBACK), choices(small, huge, touch, right))
        assertEquals("a small icon is blurry; the home screen's is not", touch.url, choices(small, touch).first())
        assertEquals(
            "the best of several sizes counts",
            "https://example.com/multi.ico",
            choices(huge, DeclaredIcon("https://example.com/multi.ico", sizes = "16x16 48x48 96x96")).first(),
        )
    }

    @Test
    fun anSvgIsTheLastThingTriedHoweverItSaysItIsOne() {
        val file = "https://example.com/icon.svg?v=2"
        val typed = "https://example.com/icon"
        val inline = "data:image/svg+xml,%3Csvg/%3E"
        val image = "https://example.com/16.png"
        for (svg in listOf(
            DeclaredIcon(file, sizes = "any"),
            DeclaredIcon(typed, type = "image/svg+xml"),
            DeclaredIcon(inline),
        )) {
            assertEquals(
                listOf(IconChoice(image), IconChoice(FALLBACK), IconChoice(svg.url, isSvg = true)),
                iconChoices(PAGE, listOf(svg, DeclaredIcon(image, sizes = "16x16"))),
            )
        }
    }

    @Test
    fun anSvgForADarkThemeComesAfterTheOthers() {
        val light = DeclaredIcon("https://example.com/light.svg", media = "(prefers-color-scheme: light)")
        val dark = DeclaredIcon("https://example.com/dark.svg", media = "(prefers-color-scheme:dark)")
        assertEquals(listOf(FALLBACK, light.url, dark.url), choices(light, dark))
        assertEquals(listOf(FALLBACK, light.url, dark.url), choices(dark, light))
        val message = JSONObject("""{"icons":[{"href":"${dark.url}","rel":"icon","media":"${dark.media}"}]}""")
        assertEquals(listOf(dark), declaredIcons(message))
    }

    @Test
    fun anSvgAtTheUsualPlaceIsTriedAsBoth() {
        assertEquals(
            listOf(IconChoice(FALLBACK), IconChoice(FALLBACK, isSvg = true)),
            iconChoices(PAGE, listOf(DeclaredIcon(FALLBACK, type = "image/svg+xml"))),
        )
    }

    @Test
    fun svgsAreFewAndHeldToTheSameRulesAsOtherIcons() {
        val many = (1..9).map { DeclaredIcon("https://example.com/$it.svg") }
        assertEquals(2, iconChoices(PAGE, many).count { it.isSvg })
        assertEquals(
            listOf(FALLBACK),
            choices(DeclaredIcon("http://example.com/a.svg"), DeclaredIcon("https://192.168.1.1/a.svg")),
        )
    }

    @Test
    fun onlyWebAddressesAndInlineImagesAreLoaded() {
        assertTrue(isLoadableIcon("https://cdn.example.net/a.png", PAGE))
        assertTrue(isLoadableIcon("data:image/png;base64,AAAA", PAGE))
        for (icon in listOf(
            "data:text/html,x",
            "file:///data/data/org.iloni.fetch/databases/fetch.db",
            "resource://android/assets/a.png",
            "content://media/1",
            "javascript:alert(1)",
            "/relative.png",
        )) {
            assertFalse(icon, isLoadableIcon(icon, PAGE))
        }
    }

    @Test
    fun anEncryptedPagesIconIsNeverFetchedInTheClear() {
        assertFalse(isLoadableIcon("http://example.com/a.png", PAGE))
        assertTrue(isLoadableIcon("http://example.com/a.png", "http://example.com/"))
    }

    @Test
    fun aPageCannotReachTheLocalNetworkThroughItsIcon() {
        for (host in listOf(
            "localhost",
            "router",
            "printer.local",
            "app.localhost",
            "127.0.0.1",
            "10.0.0.1",
            "172.16.4.4",
            "192.168.1.1",
            "169.254.169.254",
            "100.100.1.1",
            "0.0.0.0",
            "2130706433",
            "0x7f.0.0.1",
            "127.1",
            "0177.0.0.1",
            "0300.0250.1.1",
            "012.0.0.1",
            "\u2460\u2461\u2466.0.0.1",
            "127\u30020\u30020\u30021",
            "router.lan",
            "nas.home.arpa",
            "host.internal",
            "wiki.corp",
            "[::1]",
            "[::ffff:192.168.1.1]",
            "[fd00::1]",
            "[fe80::1]",
        )) {
            assertFalse(host, isLoadableIcon("https://$host/a.png", PAGE))
            assertTrue("$host for its own page", isLoadableIcon("https://$host/a.png", "https://$host/"))
        }
        for (host in listOf(
            "1password.com",
            "8.8.8.8",
            "172.32.0.1",
            "0.pool.example",
            "[2606:4700::1111]",
            "fd.example",
        )) {
            assertTrue(host, isLoadableIcon("https://$host/a.png", PAGE))
        }
    }
}
