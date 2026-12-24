package org.iloni.fetch

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.testing.TestFetchApplication
import org.iloni.fetch.ui.library.ClearBrowsingDataScope
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Clearing browsing data takes the closed tabs along, with the app wired as it is. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestFetchApplication::class)
class ClearedClosedTabsTest {
    private val container = ApplicationProvider.getApplicationContext<TestFetchApplication>().container

    @Test
    fun noneOfThemCanBeReopenedAfterwards() =
        runBlocking {
            val browser = container.browser
            for (scope in ClearBrowsingDataScope.entries) {
                browser.closeTab(browser.openTab("https://visited.example/"))
                assertNotNull(browser.reopenable.value)
                container.library.cleaner.clear(scope)
                assertNull("$scope", browser.reopenable.value)
                assertFalse(browser.reopenTab())
            }
        }
}
