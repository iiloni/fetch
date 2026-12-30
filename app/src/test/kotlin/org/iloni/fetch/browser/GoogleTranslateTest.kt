package org.iloni.fetch.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.browser.GoogleTranslate.Caution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GoogleTranslateTest {
    private fun sent(url: String) = GoogleTranslate.addressFor(url, "en")?.removePrefix(ENTRY)

    @Test
    fun aPageIsNamedWhole() {
        assertEquals(
            "https%3A%2F%2Fde.wikipedia.org%2Fwiki%2FM%25C3%25BCnchen",
            sent("https://de.wikipedia.org/wiki/M%C3%BCnchen"),
        )
        assertEquals(
            "http%3A%2F%2Fexample.com%3A8080%2F%3Fa%3D1%26b%3Dx%2By%7C",
            sent("http://example.com:8080/?a=1&b=x+y|"),
        )
    }

    @Test
    fun whatIsNotForGoogleIsNotSent() {
        assertEquals("https%3A%2F%2Fexample.com%2F", sent("https://user:p%40ss@example.com/"))
        assertEquals("https%3A%2F%2Fexample.com%2F", sent("https://a@b@example.com/"))
        assertEquals(
            "the browser keeps what follows",
            "https%3A%2F%2Fexample.com%2F#token=1",
            sent("https://example.com/#token=1"),
        )
    }

    @Test
    fun onlyWebPagesAre() {
        listOf(
            "about:blank",
            "file:///sdcard/a.html",
            "content://a/b",
            "data:text/html,a",
            "blob:https://a.com/1",
            "https://",
            "",
        ).forEach { assertNull(it, GoogleTranslate.addressFor(it, "en")) }
    }

    @Test
    fun languagesGoByGooglesNames() {
        val address = GoogleTranslate.addressFor("https://example.com/", "zh-Hans").orEmpty()
        assertTrue(address, "&tl=zh-CN&" in address)
        assertEquals("zh-Hans", GoogleTranslate.languageOf(address))
        assertEquals("he", GoogleTranslate.languageOf("https://example-com.translate.goog/?_x_tr_tl=iw"))
        assertEquals("pt", GoogleTranslate.languageOf("https://example-com.translate.goog/?_x_tr_tl=pt-BR"))
        assertNull(GoogleTranslate.languageOf("https://example-com.translate.goog/?_x_tr_tl=nonsense"))
        assertNull(GoogleTranslate.languageOf("https://example.com/?_x_tr_tl=en"))
        assertEquals(GoogleTranslate.languages.size, GoogleTranslate.languages.toSet().size)
    }

    /** Each as Google's site answered it in December 2026. */
    @Test
    fun aCopyLeadsBackToItsPage() {
        val tail = "_x_tr_sl=auto&_x_tr_tl=en&_x_tr_hl=en-US"
        mapOf(
            "de-wikipedia-org.translate.goog/w/index.php?title=Berlin&a=%C3%A4&$tail#Geschichte" to
                "https://de.wikipedia.org/w/index.php?title=Berlin&a=%C3%A4#Geschichte",
            "example-com.translate.goog/?_x_tr_sch=http&$tail" to "http://example.com/",
            "www-muenchen-de.translate.goog?$tail" to "https://www.muenchen.de",
            "1-my--site-example-com.translate.goog/a?_x_tr_port=8443&_x_tr_enc=1&$tail" to
                "https://my-site.example.com:8443/a",
            "1-a----b-example-com.translate.goog/?_x_tr_enc=1&$tail" to "https://a--b.example.com/",
            "0-mnchen--3ya-de.translate.goog/?_x_tr_enc=0&$tail" to "https://xn--mnchen-3ya.de/",
            "www-xn----mnchen--3ya-de.translate.goog/?$tail" to "https://www.xn--mnchen-3ya.de/",
            "aaa-example-com.translate.goog/?_x_tr_hp=aaaaaaaaa&$tail" to "https://aaaaaaaaaaaa.example.com/",
            "1-1-1-1.translate.goog/?$tail" to "https://1.1.1.1/",
        ).forEach { (copy, page) -> assertEquals(page, GoogleTranslate.originalOf("https://$copy")) }
    }

    @Test
    fun soDoesOneOnItsWay() {
        val page = "https://example.com/a?b=c%20d#e"
        val address = GoogleTranslate.addressFor(page, "en").orEmpty()
        assertEquals(page, GoogleTranslate.originalOf(address))
        assertEquals(
            "in another language",
            GoogleTranslate.addressFor(page, "fr"),
            GoogleTranslate.addressFor(address, "fr"),
        )
    }

    @Test
    fun andWhereGoogleAsksWhetherTheUserIsARobot() {
        val copy = "https://de-wikipedia-org.translate.goog/wiki/M%25C3%25BCnchen%3F_x_tr_sl%3Dauto%26_x_tr_tl%3Dfr"
        val check = "https://www.google.com/sorry/index?continue=$copy&q=abc"
        assertEquals("https://de.wikipedia.org/wiki/M%C3%BCnchen", GoogleTranslate.originalOf(check))
        assertEquals("fr", GoogleTranslate.languageOf(check))
        assertTrue(GoogleTranslate.isRequest(check))
        assertNull(
            GoogleTranslate.originalOf("https://www.google.com/sorry/index?continue=https://www.google.com/search"),
        )
        assertNull(GoogleTranslate.originalOf("https://www.google.com/search?q=a"))
    }

    @Test
    fun otherPagesAreNoCopies() {
        listOf(
            "https://example.com/?_x_tr_tl=en",
            "https://translate.goog/",
            "https://a.example-com.translate.goog/",
            "https://example-com.translate.goog.evil.com/",
            "https://example-com.translate.goog@evil.com/",
            "https://localhost.translate.goog/",
            "https://example-com.translate.goog/?_x_tr_port=99999",
            "https://translate.google.com/",
            "https://translate.google.com/?u=https://example.com/",
            "https://translate.google.com/translate?u=javascript:alert(1)",
            "https://translate.google.com/translate?u=%zz",
        ).forEach { assertNull(it, GoogleTranslate.originalOf(it)) }
    }

    @Test
    fun theUserIsToldOfPrivateTabsAndTheirOwnNetwork() {
        listOf(
            "http://localhost:3000/",
            "http://user:pass@router/",
            "http://10.0.0.1/",
            "http://172.16.4.2/",
            "https://192.168.1.1:8443/",
            "http://127.0.0.1/",
            "http://[::1]:8080/",
            "http://[fd00::1]/",
            "http://printer.local/",
            "http://nas.lan/",
        ).forEach { assertEquals(it, setOf(Caution.LocalAddress), GoogleTranslate.cautions(it, isPrivate = false)) }
        assertEquals(emptySet<Caution>(), GoogleTranslate.cautions("https://example.com/", isPrivate = false))
        assertEquals(setOf(Caution.PrivateTab), GoogleTranslate.cautions("https://example.com/", isPrivate = true))
        assertEquals(
            setOf(Caution.LocalAddress, Caution.PrivateTab),
            GoogleTranslate.cautions("http://nas/", isPrivate = true),
        )
        val copy = "https://example-com.translate.goog/?_x_tr_tl=en"
        assertEquals("Google has it already", emptySet<Caution>(), GoogleTranslate.cautions(copy, isPrivate = true))
    }

    private companion object {
        const val ENTRY = "https://translate.google.com/translate?sl=auto&tl=en&u="
    }
}
