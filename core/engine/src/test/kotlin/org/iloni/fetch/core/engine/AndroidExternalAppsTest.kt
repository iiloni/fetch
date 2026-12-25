package org.iloni.fetch.core.engine

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class AndroidExternalAppsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val own = context.packageName

    /** Packages and hosts Android sends links for, as domain verification would report them. */
    private val approved = mutableSetOf<Pair<String, String>>()
    private val apps = AndroidExternalApps(context) { pkg, host -> (pkg to host) in approved }

    private val leaving = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER

    // Web links

    @Test
    fun aLinkOnlyBrowsersOpenStaysInTheTab() {
        installBrowser("com.android.chrome")
        assertNull(apps.forWebLink("https://www.example.com/watch?v=1"))
    }

    @Test
    fun aLinkAVerifiedAppOwnsOpensThatApp() {
        installBrowser("com.android.chrome")
        installApp("com.example.app", "www.example.com")
        approved += "com.example.app" to "www.example.com"

        val link = assertNotNull(apps.forWebLink("https://www.example.com/watch?v=1"))
        assertEquals("com.example.app", link.intent.`package`)
        assertEquals(Intent.ACTION_VIEW, link.intent.action)
        assertEquals("https://www.example.com/watch?v=1", link.intent.dataString)
        assertEquals("never a browser, so never Fetch", leaving, link.intent.flags)
        assertTrue(link.intent.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertEquals("if the app cannot open it, the tab does", link.uri, link.fallbackUrl)
        assertTrue(link.isWebLink)
    }

    @Test
    fun anAppThatClaimsADomainWithoutVerifyingItIsIgnored() {
        installBrowser("com.android.chrome")
        installApp("com.example.claimer", "www.example.com")
        assertNull(apps.forWebLink("https://www.example.com/"))
    }

    @Test
    fun fetchNeverHandsALinkToItself() {
        installApp(own, "www.example.com")
        approved += own to "www.example.com"
        assertNull(apps.forWebLink("https://www.example.com/"))
    }

    @Test
    fun aBrowserThatAlsoVerifiedADomainStaysABrowser() {
        installBrowser("com.example.browser")
        installApp("com.example.browser", "www.example.com")
        approved += "com.example.browser" to "www.example.com"
        assertNull(apps.forWebLink("https://www.example.com/"))
    }

    /** As good as no host at all: Android opens every web address there too. */
    @Test
    fun aBrowserThatNamesEveryHostIsABrowser() {
        installApp("com.example.browser", "*")
        installApp("com.example.browser", "www.example.com")
        approved += "com.example.browser" to "www.example.com"
        assertNull(apps.forWebLink("https://www.example.com/"))
    }

    @Test
    fun severalOwnersAreTheSystemsToChooseBetween() {
        installApp("com.example.one", "www.example.com")
        installApp("com.example.two", "www.example.com")
        approved += "com.example.one" to "www.example.com"
        approved += "com.example.two" to "www.example.com"

        val link = assertNotNull(apps.forWebLink("https://www.example.com/"))
        assertNull(link.intent.`package`)
        assertEquals(leaving, link.intent.flags)
    }

    @Test
    fun onlyWebAddressesAreWebLinks() {
        assertNull(apps.forWebLink("mailto:someone@example.com"))
        assertNull(apps.forWebLink("javascript:alert(1)"))
    }

    // Other schemes

    @Test
    fun aMailOrPhoneLinkIsAViewIntentForAnAppThatAcceptsBrowserLinks() {
        val link = assertNotNull(apps.forExternalLink("mailto:someone@example.com"))
        assertEquals(Intent.ACTION_VIEW, link.intent.action)
        assertEquals("mailto:someone@example.com", link.intent.dataString)
        assertTrue(link.intent.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertEquals(leaving, link.intent.flags)
        assertNull(link.fallbackUrl)
        assertFalse(link.isWebLink)
    }

    @Test
    fun anIntentLinkLosesItsComponentAndFlags() {
        val link =
            assertNotNull(
                apps.forExternalLink(
                    "intent://scan/#Intent;scheme=zxing;package=com.example.scanner;" +
                        "component=com.example.scanner/.Internal;launchFlags=0x43;" +
                        "S.browser_fallback_url=https%3A%2F%2Fexample.com%2Fscanner;end",
                ),
            )
        with(link.intent) {
            assertNull("an explicit component could reach a private activity", component)
            assertEquals("com.example.scanner", `package`)
            assertEquals("zxing://scan/", dataString)
            assertEquals("URI permission grants and other flags are dropped", leaving, flags)
            assertTrue(hasCategory(Intent.CATEGORY_BROWSABLE))
            assertNull(getStringExtra("browser_fallback_url"))
        }
        assertEquals("https://example.com/scanner", link.fallbackUrl)
    }

    @Test
    fun anIntentLinksSelectorIsHeldToTheSameRules() {
        val link =
            assertNotNull(
                apps.forExternalLink("intent://open/#Intent;scheme=custom;SEL;component=com.example/.Hidden;end"),
            )
        val selector = assertNotNull(link.intent.selector)
        assertNull(selector.component)
        assertTrue(selector.hasCategory(Intent.CATEGORY_BROWSABLE))
    }

    @Test
    fun anIntentLinkAimedAtFetchIsRefused() {
        assertNull(apps.forExternalLink("intent://example.com/#Intent;scheme=https;package=$own;end"))
        assertNull(apps.forExternalLink("intent://x/#Intent;scheme=custom;component=$own/.MainActivity;end"))
        assertNull(apps.forExternalLink("intent://x/#Intent;scheme=custom;SEL;package=$own;end"))
    }

    @Test
    fun anIntentLinkNeverPointsAnAppAtLocalFiles() {
        assertNull(apps.forExternalLink("intent:///sdcard/secret.txt#Intent;scheme=file;package=com.example;end"))
        assertNull(apps.forExternalLink("intent://media/1#Intent;scheme=content;end"))
    }

    @Test
    fun aMalformedIntentLinkOpensNothing() {
        assertNull(apps.forExternalLink("intent://x/#Intent;i.count=not-a-number;end"))
        assertNull(apps.forExternalLink("intent://x/#Intent;scheme=custom"))
    }

    @Test
    fun onlyAWebFallbackIsKept() {
        val bad =
            apps.forExternalLink("intent://x/#Intent;scheme=custom;S.browser_fallback_url=javascript%3Aalert(1);end")
        assertNull(assertNotNull(bad).fallbackUrl)

        val web = apps.forExternalLink("intent://www.example.com/page#Intent;scheme=https;end")
        assertEquals("a web intent falls back to its own address", "https://www.example.com/page", web?.fallbackUrl)
    }

    @Test
    fun webAndEngineAddressesAreNotExternalLinks() {
        assertNull(apps.forExternalLink("https://example.com/"))
        assertNull(apps.forExternalLink("about:blank"))
        assertNull(apps.forExternalLink("file:///sdcard/x.html"))
    }

    private fun installBrowser(pkg: String) =
        install(pkg) {
            addDataScheme("https")
            addDataScheme("http")
        }

    private fun installApp(
        pkg: String,
        host: String,
    ) = install(pkg, suffix = "Links") {
        addDataScheme("https")
        addDataAuthority(host, null)
    }

    private fun install(
        pkg: String,
        suffix: String = "Main",
        data: IntentFilter.() -> Unit,
    ) {
        val component = ComponentName(pkg, "$pkg.$suffix")
        val packages = shadowOf(context.packageManager)
        packages.addActivityIfNotPresent(component)
        packages.addIntentFilterForActivity(
            component,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addCategory(Intent.CATEGORY_BROWSABLE)
                data()
            },
        )
    }

    private fun <T> assertNotNull(value: T?): T {
        org.junit.Assert.assertNotNull(value)
        return value!!
    }
}
