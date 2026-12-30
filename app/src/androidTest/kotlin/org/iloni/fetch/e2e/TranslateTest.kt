package org.iloni.fetch.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Translating with the real engine as far as that goes offline, where it cannot even fetch the list of its languages:
 * that it answers at all, and says why. A translation itself needs the network.
 */
@RunWith(AndroidJUnit4::class)
class TranslateTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    @Test
    fun offlineItSaysThatTheLanguagesCannotBeLoaded() {
        val body = "<p>El perro come y el gato duerme en la casa.</p>".repeat(20)
        fetch.open(site.page("/", "Una casa", body))

        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.described(R.string.translate_page))
        fetch.awaitShown(fetch.labelled(R.string.translate_problem_languages))
        fetch.tap(fetch.labelled(R.string.translate_retry))
        fetch.awaitShown(fetch.labelled(R.string.translate_problem_languages))
        assertEquals("the page was left alone", 1, site.requestsFor("/").size)
    }
}
