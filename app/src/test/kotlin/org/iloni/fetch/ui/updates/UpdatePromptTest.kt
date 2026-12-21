package org.iloni.fetch.ui.updates

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.ui.FetchAppTheme
import org.iloni.fetch.updates.AppUpdater
import org.iloni.fetch.updates.FakeUpdateClient
import org.iloni.fetch.updates.PackageIdentity
import org.iloni.fetch.updates.PackageInspector
import org.iloni.fetch.updates.STABLE_ID
import org.iloni.fetch.updates.UpdateState
import org.iloni.fetch.updates.UpdateStore
import org.iloni.fetch.updates.UpdateUrls
import org.iloni.fetch.updates.identity
import org.iloni.fetch.updates.manifestJson
import org.iloni.fetch.updates.releaseJson
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** The prompt over the browser when the launch check finds a release. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class UpdatePromptTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store =
        object : UpdateStore {
            override var lastCheckMs = 0L
            override var announcedVersionCode = 0L
        }
    private var enabled by mutableStateOf(true)
    private var views = 0

    @After
    fun tearDown() = scope.cancel()

    /** A stable updater whose launch check finds 0.2.0, on the main thread like the app's. */
    private fun announcingUpdater(): AppUpdater {
        val client = FakeUpdateClient()
        client.texts[UpdateUrls.RELEASES_API] = "[" + releaseJson("v0.2.0") + "]"
        client.texts[UpdateUrls.asset("v0.2.0", "fetch-release.json")] = manifestJson()
        val packages =
            object : PackageInspector {
                override fun installed(): PackageIdentity = identity(versionName = "0.1.0", versionCode = 1_200_000_005)

                override fun archive(file: File): PackageIdentity? = null
            }
        return AppUpdater(
            channel = ReleaseChannel.Stable,
            supportedAbis = listOf("arm64-v8a"),
            directory = tmp.newFolder("updates"),
            client = client,
            packages = packages,
            store = store,
            scope = scope,
            io = Dispatchers.Main.immediate,
        )
    }

    private fun show(updater: AppUpdater) {
        compose.setContent {
            FetchAppTheme(mode = ThemeMode.Light) {
                UpdatePromptHost(updater = updater, enabled = enabled, onViewUpdate = { views++ })
            }
        }
    }

    @Test
    fun aReleaseFoundAtLaunchIsOfferedOnceAndViewOpensTheUpdatesPage() {
        val updater = announcingUpdater()
        show(updater)
        compose.onNodeWithTag(UPDATE_PROMPT_TAG).assertDoesNotExist()

        compose.runOnIdle { updater.checkOnLaunch() }
        compose.waitForIdle()

        compose.onNodeWithTag(UPDATE_PROMPT_TAG).assertIsDisplayed()
        compose.onNodeWithText("Update available").assertIsDisplayed()
        compose.onNodeWithText("Fetch 0.2.0 is ready to download", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(UPDATE_PROMPT_VIEW_TAG).assertTextContains("View update").performClick()

        compose.onNodeWithTag(UPDATE_PROMPT_TAG).assertDoesNotExist()
        assertEquals(1, views)
        assertNull(updater.announcement.value)
        assertTrue(updater.state.value is UpdateState.Available)
        compose.waitForIdle()
        assertEquals(1_200_000_012L, store.announcedVersionCode)
    }

    @Test
    fun laterDismissesItWithoutOpeningSettings() {
        val updater = announcingUpdater()
        show(updater)
        compose.runOnIdle { updater.checkOnLaunch() }

        compose.onNodeWithTag(UPDATE_PROMPT_LATER_TAG).performClick()

        compose.onNodeWithTag(UPDATE_PROMPT_TAG).assertDoesNotExist()
        assertEquals(0, views)
        assertNull(updater.announcement.value)
    }

    @Test
    fun itWaitsWhileSettingsIsOpen() {
        val updater = announcingUpdater()
        enabled = false
        show(updater)
        compose.runOnIdle { updater.checkOnLaunch() }
        compose.waitForIdle()

        compose.onNodeWithTag(UPDATE_PROMPT_TAG).assertDoesNotExist()

        enabled = true
        compose.onNodeWithTag(UPDATE_PROMPT_TAG).assertIsDisplayed()
    }
}
