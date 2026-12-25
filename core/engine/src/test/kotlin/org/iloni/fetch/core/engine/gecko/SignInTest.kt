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
        val home = back.following(link("https://m.shop.example/", from = null, isRedirect = true))
        assertNotNull("and where it is sent on to", home)
        assertNull(home.following(link(VIDEO, from = "https://m.shop.example/")))
        assertNull(back.following(link(VIDEO, from = SHOP)))
    }

    @Test
    fun aSignInTheUserGaveUpIsOver() {
        assertNull("back at the page", started.following(link(VIDEO, from = SHOP)))
        assertNull("back before that", started.following(link(VIDEO, from = "https://news.example/")))
        assertNull("elsewhere", started.following(link(VIDEO, from = null, isDirect = true)))
    }

    /** As most sites do: their own address for signing in sends the user on. */
    @Test
    fun aRedirectAsksForTheSiteItComesFrom() {
        val request = link("https://id.example/sso?SAMLRequest=abc", from = null, isRedirect = true)
        val sent = null.following(request, previous = "https://shop.example/login")
        assertNotNull(sent)
        val back = sent.following(link("https://shop.example/acs", from = "https://id.example/"))
        assertNull(back.following(link(VIDEO, from = SHOP)))
    }

    /** It could never be told to be over. */
    @Test
    fun aRequestNobodyIsKnownToWaitForIsNone() {
        assertNull(null.following(link("https://id.example/sso?SAMLRequest=abc", from = null, isDirect = true)))
        val app = "https://id.example/authorize?client_id=1&response_type=code&redirect_uri=com.example.app%3A%2Fback"
        assertNull(null.following(link(app, from = null, isDirect = true)))
    }

    @Test
    fun aSiteThatSignsInElsewhereToAnswerIsNotTheEndOfIt() {
        val broker = "https://broker.example/authorize?client_id=1&redirect_uri=https%3A%2F%2Fshop.example%2Fcallback"
        val inner = "https://id.example/authorize?client_id=2&redirect_uri=https%3A%2F%2Fbroker.example%2Fcallback"
        val atBroker =
            null
                .following(link(broker, from = SHOP))
                .following(link(inner, from = "https://broker.example/"))
                .following(link("https://broker.example/callback?code=1", from = "https://id.example/"))
        val back = atBroker.following(link("https://shop.example/callback?code=2", from = "https://broker.example/"))
        assertNotNull("the answer to the shop is a part of it", back)
        assertNull(back.following(link(VIDEO, from = SHOP)))
    }

    @Test
    fun anAnswerThatLooksLikeARequestIsAnAnswer() {
        val back = "https%3A%2F%2Fshop.example%2Freturn"
        val asked = null.following(link("https://id.example/openid?openid.return_to=$back", from = SHOP))
        val answer = "https://shop.example/return?openid.mode=id_res&openid.return_to=$back"
        val home =
            asked
                .following(link(answer, from = "https://id.example/"))
                .following(link("https://m.shop.example/home", from = null, isRedirect = true), previous = answer)
        assertNotNull(home)
        assertNull(home.following(link(VIDEO, from = "https://m.shop.example/")))
    }

    @Test
    fun aRequestPassedOnWithinTheSignInKeepsWhomItIsFor() {
        val passedOn = started.following(link("https://m.id.example/login?client_id=1&response_type=code", REQUEST))
        val consent = passedOn.following(link("https://id.example/consent", from = "https://m.id.example/"))
        assertNotNull(consent)
        val back = consent.following(link("https://shop.example/callback?code=1", from = "https://id.example/"))
        assertNotNull(back)
        assertNull(back.following(link(VIDEO, from = SHOP)))
    }

    /** The engine asks once for a new window and once more in it. */
    @Test
    fun followingTheSameRequestAgainChangesNothing() {
        assertEquals(started, started.following(link(REQUEST, from = SHOP)))
        val choice = link("https://m.id.example/choose", from = "https://id.example/")
        val inWindow = started.following(choice)
        assertEquals(inWindow, inWindow.following(choice))
    }

    @Test
    fun whatIsNoWebPageChangesNothing() {
        assertEquals(started, started.following(link("mailto:help@id.example", from = REQUEST)))
        assertNull(null.following(link(VIDEO, from = SHOP)))
        assertNull(null.following(link("http:nothing", from = SHOP)))
    }

    private companion object {
        const val VIDEO = "https://video.example/"
        const val SHOP = "https://shop.example/"
        const val REQUEST =
            "https://id.example/authorize?client_id=1&response_type=code&redirect_uri=https%3A%2F%2Fshop.example%2Fcallback"
    }
}
