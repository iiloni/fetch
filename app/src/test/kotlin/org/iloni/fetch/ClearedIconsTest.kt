package org.iloni.fetch

import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.testing.TestFetchApplication
import org.iloni.fetch.testing.solidIcon
import org.iloni.fetch.ui.library.ClearBrowsingDataScope
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Which sites' icons outlast clearing browsing data, with the app wired as it is. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestFetchApplication::class)
class ClearedIconsTest {
    private val container = ApplicationProvider.getApplicationContext<TestFetchApplication>().container

    @Test
    fun aShortcutsIconStaysUntilItIsUnpinned() =
        runBlocking {
            val icons = container.browser.favicons
            val id = container.shortcuts.pin("Pinned", "http://pinned.example/")
            // Where the shortcut's address leads.
            icons.save("https://www.pinned.example/", isPrivate = false, solidIcon(Color.RED))
            icons.save("https://visited.example/", isPrivate = false, solidIcon(Color.RED))

            container.library.cleaner.clear(ClearBrowsingDataScope.History)
            assertNotNull(icons.load("https://www.pinned.example/", isPrivate = false))
            assertNull(icons.load("https://visited.example/", isPrivate = false))

            container.shortcuts.unpin(id)
            container.library.cleaner.clear(ClearBrowsingDataScope.History)
            assertNull(icons.load("https://www.pinned.example/", isPrivate = false))
        }
}
