package org.iloni.fetch.browser

import org.iloni.fetch.core.engine.EngineNavigation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The layout of each page a tab requests, and that a site's hosts cannot make it flip for ever. */
class SiteModeNavigationTest {
    private val navigation = SiteModeNavigation()

    private fun follow(
        url: String,
        choice: Boolean? = null,
        tier: Boolean = false,
    ) = navigation.decide(EngineNavigation(url, hasUserGesture = true), choice, tier)

    private fun redirect(
        url: String,
        choice: Boolean? = null,
        tier: Boolean = false,
    ) = navigation.decide(EngineNavigation(url, hasUserGesture = true, isRedirect = true), choice, tier)

    @Test
    fun aSitesChoiceWinsOverTheTier() {
        assertTrue(follow("https://a.example/", choice = true))
        assertFalse(follow("https://b.example/"))
        assertTrue(follow("https://b.example/", tier = true))
        assertFalse(follow("https://a.example/", choice = false, tier = true))
    }

    @Test
    fun beingSentToAnotherSiteTakesThatSitesMode() {
        assertFalse(follow("https://short.example/x"))
        assertTrue(redirect("https://a.test/", choice = true))
        assertTrue(follow("https://a.test/", choice = true))
        assertFalse("nor does a choice leak to where it leads", redirect("https://b.example/"))
    }

    @Test
    fun theLayoutHoldsAcrossTheHostsOfOneSite() {
        assertTrue(follow("https://m.shop.example/", choice = true))
        assertTrue(redirect("https://www.shop.example/"))
        assertTrue(redirect("https://m.shop.example/", choice = true))
    }

    @Test
    fun hostsWithOppositeChoicesChangeTheLayoutOnce() {
        assertTrue(follow("https://m.shop.example/", choice = true))
        assertFalse(redirect("https://www.shop.example/", choice = false))
        repeat(3) {
            assertFalse(redirect("https://m.shop.example/", choice = true))
            assertFalse(redirect("https://www.shop.example/", choice = false))
        }
        assertTrue("a link starts over", follow("https://m.shop.example/", choice = true))
    }

    @Test
    fun aSiteLeftForAnotherAndReturnedToByScriptGetsItsOwnLayoutBack() {
        assertTrue(follow("https://shop.example/", choice = true))
        assertFalse(redirect("https://pay.test/"))
        assertTrue(redirect("https://shop.example/done", choice = true))
    }

    @Test
    fun twoSitesSendingTheTabBackAndForthSettleOnOneLayout() {
        follow("https://shop.example/", choice = true)
        val layouts =
            (1..10).flatMap {
                listOf(redirect("https://pay.test/"), redirect("https://shop.example/", choice = true))
            }
        assertEquals(4, (listOf(true) + layouts).zipWithNext().count { (a, b) -> a != b })
    }

    @Test
    fun aHeldChoiceSurvivesRedirectsUntilTheUserMovesOn() {
        assertTrue(navigation.hold("https://m.shop.example/", desktop = true))
        assertTrue(redirect("https://www.shop.example/"))
        assertFalse(follow("https://www.shop.example/next"))
    }

    @Test
    fun aPageKeepsTheModeDecidedForItUntilThatIsReset() {
        follow("https://m.shop.example/", choice = true)
        redirect("https://www.shop.example/home")
        assertEquals(true, navigation.modeFor("https://www.shop.example"))
        assertNull("a page from history was not decided for", navigation.modeFor("https://other.example"))
        navigation.reset()
        assertNull(navigation.modeFor("https://www.shop.example"))
    }

    @Test
    fun afterAResetTheNextPageIsDecidedAfresh() {
        assertTrue(follow("https://m.shop.example/", choice = true))
        navigation.reset()
        assertFalse(redirect("https://www.shop.example/"))
    }
}
