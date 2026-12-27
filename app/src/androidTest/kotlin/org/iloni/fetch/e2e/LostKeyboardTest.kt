package org.iloni.fetch.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.BySelector
import org.iloni.fetch.R
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * A field of the bar that is open without a keyboard, as after Android has dropped the request for one on a busy
 * device: Fetch's window counts it as requested. That cannot be brought about, but a keyboard that Android holds
 * back beside the emulator's hardware one leaves the window the same way.
 */
@RunWith(AndroidJUnit4::class)
class LostKeyboardTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()
    private lateinit var ownKeyboard: String

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    /** The emulator's own shows itself beside a hardware keyboard, too. */
    @Before
    fun useAKeyboardThatAndroidHoldsBack() {
        ownKeyboard = fetch.shell("settings get secure default_input_method").trim()
        fetch.shell("ime enable $PLAIN_KEYBOARD")
        fetch.shell("ime set $PLAIN_KEYBOARD")
    }

    @After
    fun useItsOwnAgain() {
        fetch.shell("settings put secure $BESIDE_HARDWARE 0")
        fetch.shell("ime set $ownKeyboard")
        fetch.shell("ime disable $PLAIN_KEYBOARD")
    }

    @Test
    fun aTapInTheOpenAddressFieldBringsItBack() {
        fetch.open(site.page("/", "Page", "Some words"))
        fetch.tap(fetch.labelled("localhost"))
        tapBringsItBack(fetch.described(R.string.address_field))
    }

    @Test
    fun aTapInFindInPageBringsItBack() {
        fetch.open(site.page("/", "Page", "Some words"))
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.described(R.string.menu_find))
        tapBringsItBack(fetch.described(R.string.find_field))
    }

    private fun tapBringsItBack(field: BySelector) {
        fetch.awaitShown(field)
        staysAway("beside a hardware keyboard")
        fetch.tap(field)
        staysAway("a tap changes nothing about that")

        fetch.shell("settings put secure $BESIDE_HARDWARE 1")
        staysAway("it does not come by itself once it may")
        fetch.tap(field)
        fetch.await("a tap brings it") { fetch.keyboardHeight() > 0 }
        fetch.tap(field)
        fetch.staysTrue("another tap leaves it up", 2_000) { fetch.keyboardHeight() > 0 }

        fetch.closeKeyboard()
        fetch.await("Back takes it away") { fetch.keyboardHeight() == 0 }
        fetch.tap(field)
        fetch.await("a tap brings it after that too") { fetch.keyboardHeight() > 0 }
    }

    private fun staysAway(why: String) =
        fetch.staysTrue("there is no keyboard: $why", 2_000) { fetch.keyboardHeight() == 0 }

    private companion object {
        const val PLAIN_KEYBOARD = "org.iloni.fetch.linkapps.owner/org.iloni.fetch.linkapps.PlainKeyboard"
        const val BESIDE_HARDWARE = "show_ime_with_hard_keyboard"
    }
}
