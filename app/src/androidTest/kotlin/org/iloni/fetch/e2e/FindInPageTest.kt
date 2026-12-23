package org.iloni.fetch.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FindInPageTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    @Test
    fun findInPageCountsTheMatchesAndStepsThroughThem() {
        val body = "<p>A needle.</p><p>Another needle.</p><p style='margin-top: 8000px'>The last needle.</p>"
        fetch.open(site.page("/", "Haystack", body))

        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.labelled(R.string.menu_find))
        fetch.type(fetch.described(R.string.find_field), "needle")
        awaitMatch(1)

        fetch.tap(fetch.described(R.string.find_next))
        awaitMatch(2)
        assertEquals("the second match was in view already", 0, fetch.session?.scroll?.value?.scrollY)

        fetch.tap(fetch.described(R.string.find_next))
        awaitMatch(3)
        fetch.await("the page scrolled to the last match") { (fetch.session?.scroll?.value?.scrollY ?: 0) > 0 }

        // Past the last one it starts over, and before the first it ends up at the last.
        fetch.tap(fetch.described(R.string.find_next))
        awaitMatch(1)
        fetch.tap(fetch.described(R.string.find_previous))
        awaitMatch(3)

        fetch.type(fetch.described(R.string.find_field), "thread")
        fetch.awaitShown(fetch.described(R.string.find_no_matches))
    }

    private fun awaitMatch(number: Int) = fetch.awaitShown(fetch.described(R.string.find_matches, number, 3))
}
