package org.iloni.fetch.ui.updates

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.ui.FetchAppTheme
import org.iloni.fetch.updates.AvailableUpdate
import org.iloni.fetch.updates.UpdateProblem
import org.iloni.fetch.updates.UpdateState
import org.iloni.fetch.updates.parsedManifest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The self-updater's rows on Settings' About page, state by state. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class UpdatesSectionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val update: AvailableUpdate by lazy {
        val manifest = parsedManifest()
        AvailableUpdate(manifest, manifest.apks.first(), notes = "## Changes\n- feat: something new")
    }

    private var state by mutableStateOf<UpdateState>(UpdateState.Idle)
    private val calls = mutableListOf<String>()

    private fun show(initial: UpdateState) {
        state = initial
        compose.setContent {
            FetchAppTheme(mode = ThemeMode.System) {
                UpdatesSection(
                    state = state,
                    onCheck = { calls += "check" },
                    onDownload = { calls += "download" },
                    onCancel = { calls += "cancel" },
                    onInstall = { calls += "install" },
                )
            }
        }
    }

    @Test
    fun devBuildsSayTheyDoNotUpdate() {
        show(UpdateState.Unsupported)

        compose
            .onNodeWithTag(
                UPDATES_STATUS_TAG,
            ).assertTextContains("Dev builds don’t update themselves", substring = true)
        compose.onNodeWithTag(UPDATES_ACTION_TAG).assertDoesNotExist()
    }

    @Test
    fun checkingIsOfferedUntilACheckRuns() {
        show(UpdateState.Idle)

        compose
            .onNodeWithTag(
                UPDATES_ACTION_TAG,
            ).assertTextContains("Check for updates")
            .assertIsEnabled()
            .performClick()
        assertEquals(listOf("check"), calls)

        state = UpdateState.Checking
        compose.onNodeWithTag(UPDATES_ACTION_TAG).assertTextContains("Checking for updates…").assertIsNotEnabled()

        state = UpdateState.UpToDate(0)
        compose.onNodeWithTag(UPDATES_ACTION_TAG).assertTextContains("Fetch is up to date").assertIsEnabled()
    }

    @Test
    fun anUpdateShowsItsVersionSizeAndNotesAndDownloads() {
        show(UpdateState.Available(update))

        compose.onNodeWithTag(UPDATES_STATUS_TAG).assertTextContains("Version 0.2.0 is available")
        compose
            .onNodeWithTag(
                UPDATES_NOTES_TAG,
                useUnmergedTree = true,
            ).assertTextContains("feat: something new", substring = true)
        compose.onNodeWithTag(UPDATES_ACTION_TAG).assertTextContains("Download update").performClick()

        assertEquals(listOf("download"), calls)
    }

    @Test
    fun aDownloadShowsItsProgressAndCanBeCancelled() {
        show(UpdateState.Downloading(update, bytes = update.apk.size / 2))

        compose.onNodeWithText("Downloading 0.2.0… 40%").assertIsDisplayed()
        compose.onNodeWithTag(UPDATES_PROGRESS_TAG).assertIsDisplayed()
        compose.onNodeWithTag(UPDATES_CANCEL_TAG).performClick()
        assertEquals(listOf("cancel"), calls)

        state = UpdateState.Verifying(update)
        compose.onNodeWithText("Checking the download…").assertIsDisplayed()
        compose.onNodeWithTag(UPDATES_CANCEL_TAG).assertIsDisplayed()
    }

    @Test
    fun aVerifiedDownloadInstallsInOneTapOrAsksForThePermissionFirst() {
        show(UpdateState.Ready(update))

        compose.onNodeWithTag(UPDATES_ACTION_TAG).assertTextContains("Install update").performClick()
        compose.onNodeWithText("Version 0.2.0 is downloaded and verified").assertIsDisplayed()

        state = UpdateState.Ready(update, needsPermission = true)
        compose.onNodeWithTag(UPDATES_ACTION_TAG).assertTextContains("Allow installing updates").performClick()
        compose.onNodeWithText("Allow Fetch to install apps", substring = true).assertIsDisplayed()

        state = UpdateState.Ready(update, problem = UpdateProblem.Installer)
        compose
            .onNodeWithTag(UPDATES_ACTION_TAG)
            .assertTextContains("Install update")
            .assertTextContains("Android’s installer couldn’t be opened.")
            .performClick()

        assertEquals(listOf("install", "install", "install"), calls)
    }

    @Test
    fun aFailedCheckRetriesTheCheckAndAFailedDownloadTheDownload() {
        show(UpdateState.Failed(UpdateProblem.Network))

        compose
            .onNodeWithTag(
                UPDATES_ACTION_TAG,
            ).assertTextContains("Couldn’t reach GitHub", substring = true)
            .performClick()

        state = UpdateState.Failed(UpdateProblem.ChecksumMismatch, update)
        compose.onNodeWithTag(UPDATES_STATUS_TAG).assertTextContains("Version 0.2.0 is available")
        compose
            .onNodeWithTag(UPDATES_ACTION_TAG)
            .assertTextContains("Download again")
            .assertTextContains("didn’t match the published checksum", substring = true)
            .performClick()

        assertEquals(listOf("check", "download"), calls)
    }

    @Test
    fun everyProblemHasAMessage() {
        show(UpdateState.Idle)
        val context = compose.activity
        UpdateProblem.entries.forEach { assert(context.getString(it.messageRes).isNotBlank()) }
    }
}
