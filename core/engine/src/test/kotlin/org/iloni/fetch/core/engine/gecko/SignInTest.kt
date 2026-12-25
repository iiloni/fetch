package org.iloni.fetch.core.engine.gecko

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SignInTest {
    private fun link(
        uri: String,
        from: String?,
        isRedirect: Boolean = false,
        isDirect: Boolean = false,
    ) = LinkRequest(uri, triggerUri = from, isRedirect = isRedirect, isDirectNavigation = isDirect)

    private val started = null.following(link(REQUEST, from = SHOP))

    @Test
    fun theStandardsRequestsAreKnownByWhatTheyCarry() {
        for (url in listOf(
            REQUEST,
            "https://id.example/authorize?client_id=1&request_uri=urn%3Ax",
            "https://id.example/authenticate?oauth_token=1",
            "https://id.example/openid/login?openid.mode=checkid_setup&openid.return_to=https%3A%2F%2Fshop.example%2F",
            "https://id.example/sso?SAMLRequest=abc",
        )) {
            assertTrue(url, asksToSignIn(url))
        }
        for (url in listOf(
            "https://id.example/",
            "https://id.example/watch?v=1",
            "https://id.example/app?client_id=1",
            "https://id.example/share?redirect_uri=https%3A%2F%2Fshop.example%2F",
            "https://id.example/#client_id=1&redirect_uri=x",
        )) {
            assertFalse(url, asksToSignIn(url))
        }
    }

    @Test
    fun itLastsUntilTheUserGoesOnFromTheSiteItWasFor() {
        val atAnotherHost = started.following(link("https://m.id.example/login", from = "https://id.example/"))
        assertNotNull(atAnotherHost)
        val back = atAnotherHost.following(link("https://shop.example/callback?code=1", from = "https://m.id.example/"))
        assertNotNull("the answer is a part of it", back)
        val home = back.following(link("https://www.example.org/", from = null, isRedirect = true))
        assertNotNull("and where it is sent on to", home)
        assertNull(home.following(link("https://video.example/", from = "https://www.example.org/")))
    }

    @Test
    fun aSignInTheUserGaveUpIsOver() {
        assertNull("back at the page", started.following(link("https://video.example/", from = SHOP)))
        assertNull("elsewhere", started.following(link("https://video.example/", from = null, isDirect = true)))
    }

    @Test
    fun aRequestPassedOnWithinTheSignInKeepsWhomItIsFor() {
        val passedOn = started.following(link("https://m.id.example/login?client_id=1&response_type=code", REQUEST))
        assertEquals(started, passedOn)
        assertNotNull(passedOn.following(link("https://id.example/consent", from = "https://m.id.example/")))
    }

    @Test
    fun whatIsNoWebPageChangesNothing() {
        assertEquals(started, started.following(link("mailto:help@id.example", from = REQUEST)))
        assertNull(null.following(link("https://video.example/", from = SHOP)))
    }

    private companion object {
        const val SHOP = "https://shop.example/"
        const val REQUEST =
            "https://id.example/authorize?client_id=1&response_type=code&redirect_uri=https%3A%2F%2Fshop.example%2Fcallback"
    }
}
