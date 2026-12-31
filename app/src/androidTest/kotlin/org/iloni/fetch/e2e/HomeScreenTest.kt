package org.iloni.fetch.e2e

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutManager
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import org.iloni.fetch.MainActivity
import org.iloni.fetch.R
import org.iloni.fetch.appicon.AppIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.regex.Pattern

/** A page's icon on the real launcher: Android opens an activity for it that no other app can. */
@RunWith(AndroidJUnit4::class)
class HomeScreenTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val launcher = context.getSystemService(ShortcutManager::class.java)
    private val tabs get() = fetch.container.browser.tabs.value

    @Test
    fun theIconShowsThePagesTabAlsoOnceTheAppIconHasChanged() {
        val page = site.page("/pinned", NAME, "Pinned", style = "body { background: #1E8C50 }")
        val other = site.page("/other", "Other", "Other")
        fetch.open(page)
        val tab = tabs.activeTabId
        addToHomeScreen()
        fetch.open(other)
        val count = tabs.normalTabs.size

        fetch.leave()
        tapIcon()
        fetch.awaitPage(page)
        fetch.awaitPageShows(GREEN)
        assertEquals(tab, tabs.activeTabId)
        assertEquals(count, tabs.normalTabs.size)

        // Another launcher entry takes the place of the one the icon was made under.
        instrumentation.runOnMainSync { assertTrue(fetch.container.appIcons.select(AppIcon.Stable)) }
        try {
            fetch.open(other)
            fetch.leave()
            fetch.staysTrue("Android keeps the icon enabled", durationMs = 3_000) {
                launcher.pinnedShortcuts.singleOrNull()?.isEnabled == true
            }
            tapIcon()
            fetch.awaitPage(page)
            assertEquals(tab, tabs.activeTabId)
        } finally {
            instrumentation.runOnMainSync { fetch.container.appIcons.select(AppIcon.Dev) }
        }
    }

    @Test
    fun noOtherAppCanOpenWhatTheIconDoes() {
        val page = site.page("/pinned", NAME, "Pinned")
        fetch.open(page)
        val count = tabs.normalTabs.size
        // The shell is another app to Android.
        val said =
            fetch.shell(
                "am start -a ${Intent.ACTION_VIEW} -d $page -n ${context.packageName}/org.iloni.fetch.PageShortcut",
            )
        fetch.staysTrue("nothing opens", durationMs = 1_000) { tabs.normalTabs.size == count }
        assertFalse(said, said.contains("Status: ok"))

        // What any app may do opens a tab, and doesn't tell that there is one.
        fetch.shell(
            "am start -a ${Intent.ACTION_VIEW} -d $page -n ${context.packageName}/${MainActivity::class.java.name}",
        )
        fetch.await("another tab") { tabs.normalTabs.size == count + 1 }

        // Nor does a link it shares, which Android itself finds Fetch for. `am` takes no spaces here.
        fetch.shell(
            "am start -a ${Intent.ACTION_SEND} -t text/plain --es ${Intent.EXTRA_TEXT} Look:$page. -p ${context.packageName}",
        )
        fetch.await("a tab for the shared link") { tabs.normalTabs.size == count + 2 }
        fetch.awaitPage(page)
    }

    private fun addToHomeScreen() {
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.described(R.string.action_home_screen))
        val add =
            By
                .clickable(
                    true,
                ).text(Pattern.compile("add( automatically| to home screen)?", Pattern.CASE_INSENSITIVE))
        fetch.tap(add)
        fetch.await("the icon is on the home screen") { launcher.pinnedShortcuts.size == 1 }
        fetch.awaitShown(fetch.described(R.string.bar_menu))
    }

    private fun tapIcon() {
        // UI Automator may take another package for the launcher. Fetch is out of sight.
        fetch.tap(By.text(NAME))
    }

    private companion object {
        const val NAME = "Pinned page"
        val GREEN = Color.rgb(0x1E, 0x8C, 0x50)
    }
}
