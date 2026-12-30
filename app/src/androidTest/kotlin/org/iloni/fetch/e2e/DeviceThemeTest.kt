package org.iloni.fetch.e2e

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** Pages follow the phone's light or dark theme (`prefers-color-scheme`), wherever Fetch is when it changes. */
@RunWith(AndroidJUnit4::class)
class DeviceThemeTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    @Before
    fun openAPageInTheLightTheme() {
        setPhoneDark(false)
        fetch.open(site.page("/themed", "Themed", "Themed", style = STYLE))
        fetch.awaitPageShows(LIGHT)
    }

    @After
    fun backToLight() = setPhoneDark(false)

    @Test
    fun aPageFollowsWhileItIsInFrontAndWhileFetchIsInTheBackground() {
        for ((isDark, color) in SWITCHES) {
            setPhoneDark(isDark)
            fetch.awaitPageShows(color)
        }
        for ((isDark, color) in SWITCHES) {
            fetch.leave()
            setPhoneDark(isDark)
            fetch.comeBack()
            fetch.awaitPageShows(color)
        }
        assertEquals("it never loaded again", 1, site.requestsFor("/themed").size)
    }

    /** As after Back out of Fetch: its process and its pages live on, and no view is there to tell the engine (FET-236). */
    @Test
    fun aPageFollowsASwitchMadeWhileFetchHasNoActivity() {
        for ((isDark, color) in SWITCHES) {
            fetch.leave()
            fetch.endActivity()
            setPhoneDark(isDark)
            fetch.comeBack()
            fetch.awaitPageShows(color)
        }
        assertEquals("it never loaded again", 1, site.requestsFor("/themed").size)
    }

    private fun setPhoneDark(isDark: Boolean) {
        fetch.shell("cmd uimode night ${if (isDark) "yes" else "no"}")
    }

    private companion object {
        val LIGHT = Color.rgb(0xF4, 0xD1, 0x9A)
        val DARK = Color.rgb(0x0F, 0x51, 0x32)
        val SWITCHES = listOf(true to DARK, false to LIGHT)
        const val STYLE =
            "body { background: #F4D19A } @media (prefers-color-scheme: dark) { body { background: #0F5132 } }"
    }
}
