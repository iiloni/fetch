package org.iloni.fetch.ui.updates

import androidx.activity.ComponentActivity
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.engine.EngineInfo
import org.iloni.fetch.ui.FetchAppTheme
import org.iloni.fetch.ui.settings.AboutInfo
import org.iloni.fetch.updates.AvailableUpdate
import org.iloni.fetch.updates.ReleaseApk
import org.iloni.fetch.updates.UpdateProblem
import org.iloni.fetch.updates.UpdateState
import org.iloni.fetch.updates.UpdateUrls
import org.iloni.fetch.updates.parsedManifest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Settings' Updates page, state by state: what it says and which buttons it offers. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class UpdatesPageTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val update: AvailableUpdate by lazy {
        val manifest = parsedManifest()
        val apk = ReleaseApk("arm64-v8a", "fetch-0.2.0-arm64-v8a.apk", "0".repeat(64), 200_000_000)
        AvailableUpdate(
            manifest.copy(apks = listOf(apk)),
            apk,
            notes =
                "### Features\n\n" +
                    "- **tabs:** reopen the last closed tab (FET-31) ([#24](https://github.com/iiloni/fetch/pull/24))",
        )
    }

    private val installed = AboutInfo("0.1.0", 1_200_000_005, ReleaseChannel.Stable, EngineInfo("GeckoView", "146.0"))
    private var state by mutableStateOf<UpdateState>(UpdateState.Idle)
    private var about by mutableStateOf(installed)
    private val calls = mutableListOf<String>()
    private val links = mutableListOf<String>()
    private val now = 1_766_400_000_000L

    private fun show(initial: UpdateState) {
        state = initial
        compose.setContent {
            FetchAppTheme(mode = ThemeMode.Light) {
                UpdatesPage(
                    state = state,
                    installed = about,
                    onCheck = { calls += "check" },
                    onDownload = { calls += "download" },
                    onCancel = { calls += "cancel" },
                    onInstall = { calls += "install" },
                    onOpenLink = { links += it },
                    nowMs = now,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }
    }

    private fun status() = compose.onNodeWithTag(UPDATES_STATUS_TAG)

    private fun primary() = compose.onNodeWithTag(UPDATES_PRIMARY_TAG).performScrollTo()

    private fun secondary() = compose.onNodeWithTag(UPDATES_SECONDARY_TAG).performScrollTo()

    private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    @Test
    fun devBuildsSayTheyDoNotUpdateAndPointToTheReleases() {
        about = installed.copy(channel = ReleaseChannel.Dev)
        show(UpdateState.Unsupported)

        status().assertTextContains("Dev builds don’t update themselves", substring = true)
        compose.onNodeWithTag(UPDATES_PRIMARY_TAG).assertDoesNotExist()
        secondary().assertTextContains("Open GitHub Releases").assert(isButton).performClick()

        assertEquals(listOf(UpdateUrls.RELEASES_PAGE), links)
    }

    @Test
    fun checkingIsTheButtonUntilACheckRuns() {
        show(UpdateState.Idle)

        primary()
            .assertTextContains("Check for updates")
            .assert(isButton)
            .assertIsEnabled()
            .performClick()
        assertEquals(listOf("check"), calls)

        state = UpdateState.Checking
        primary().assertTextContains("Checking…").assertIsNotEnabled()
        compose.onNodeWithTag(UPDATES_PROGRESS_TAG).assertIsDisplayed()

        state = UpdateState.UpToDate(now - 2 * 60_000)
        status().assertTextContains("Fetch is up to date", substring = true)
        status().assertTextContains("Version 0.1.0 · Checked 2 minutes ago", substring = true)
        compose.onNodeWithTag(UPDATES_PRIMARY_TAG).assertDoesNotExist()
        secondary().assertTextContains("Check for updates").performClick()
        assertEquals(listOf("check", "check"), calls)
    }

    @Test
    fun anUpdateOffersOneButtonToUpdateWithItsNotes() {
        show(UpdateState.Available(update))

        status().assertTextContains("Version 0.2.0 is available", substring = true)
        status().assertTextContains("200 MB download", substring = true)
        primary().assertTextContains("Update to 0.2.0").assert(isButton).performClick()
        compose.onNodeWithText("Android asks you to confirm the install", substring = true).assertExists()
        secondary().assertTextContains("Check for updates")

        // The notes are shown without their Markdown, links or issue keys.
        compose.onNodeWithTag(UPDATES_NOTES_TAG).performScrollTo()
        compose.onNodeWithText("What’s new in 0.2.0").assertExists()
        compose.onNodeWithText("Tabs  Reopen the last closed tab").assertExists()
        compose.onNodeWithText("(FET-31)", substring = true).assertDoesNotExist()
        compose
            .onNodeWithTag(UPDATES_FULL_NOTES_TAG)
            .performScrollTo()
            .assert(isButton)
            .performClick()

        assertEquals(listOf("download"), calls)
        assertEquals(listOf("https://github.com/iiloni/fetch/releases/tag/v0.2.0"), links)
    }

    @Test
    fun aDownloadShowsItsProgressAndCanBeCancelled() {
        show(UpdateState.Downloading(update, bytes = 100_000_000))

        status().assertTextContains("Downloading 0.2.0", substring = true)
        status().assertTextContains("50%", substring = true)
        compose.onNodeWithTag(UPDATES_PROGRESS_TAG).assertIsDisplayed()
        compose.onNodeWithTag(UPDATES_PRIMARY_TAG).assertDoesNotExist()
        compose
            .onNodeWithTag(UPDATES_CANCEL_TAG)
            .assertTextContains("Cancel download")
            .assert(isButton)
            .performClick()

        state = UpdateState.Verifying(update)
        status().assertTextContains("Checking the download", substring = true)
        compose.onNodeWithTag(UPDATES_CANCEL_TAG).performClick()

        assertEquals(listOf("cancel", "cancel"), calls)
    }

    @Test
    fun aVerifiedDownloadInstallsInOneTapOrAsksForThePermissionFirst() {
        show(UpdateState.Ready(update))

        status().assertTextContains("Version 0.2.0 is ready to install", substring = true)
        primary().assertTextContains("Install update").performClick()

        state = UpdateState.Ready(update, needsPermission = true)
        status().assertTextContains("Allow Fetch to install updates", substring = true)
        primary().assertTextContains("Allow installing updates").performClick()

        state = UpdateState.Ready(update, problem = UpdateProblem.Installer)
        compose.onNodeWithTag(UPDATES_PROBLEM_TAG).assertTextContains("Android’s installer couldn’t be opened.")
        primary().assertTextContains("Install update").performClick()

        assertEquals(listOf("install", "install", "install"), calls)
    }

    @Test
    fun aFailedDownloadRetriesTheDownloadAndAFailedCheckTheCheck() {
        show(UpdateState.Failed(UpdateProblem.ChecksumMismatch, update))

        status().assertTextContains("The update didn’t download", substring = true)
        compose
            .onNodeWithTag(
                UPDATES_PROBLEM_TAG,
            ).assertTextContains("didn’t match the published checksum", substring = true)
        primary().assertTextContains("Try again").performClick()

        state = UpdateState.Failed(UpdateProblem.Network)
        status().assertTextContains("Couldn’t check for updates", substring = true)
        compose.onNodeWithTag(UPDATES_PROBLEM_TAG).assertTextContains("Couldn’t reach GitHub", substring = true)
        compose.onNodeWithTag(UPDATES_NOTES_TAG).assertDoesNotExist()
        secondary().performClick()

        assertEquals(listOf("download", "check"), calls)
    }

    @Test
    fun nothingPublishedOrADifferentKeyIsExplainedRatherThanAnError() {
        show(UpdateState.Failed(UpdateProblem.NoRelease))
        status().assertTextContains("Nothing to update to yet", substring = true)
        compose.onNodeWithTag(UPDATES_PROBLEM_TAG).assertDoesNotExist()

        state = UpdateState.Failed(UpdateProblem.SignatureMismatch)
        status().assertTextContains("This build can’t update itself", substring = true)
        compose.onNodeWithTag(UPDATES_PROBLEM_TAG).assertDoesNotExist()
    }

    @Test
    fun theInstalledVersionAndTheReleasesAreListed() {
        show(UpdateState.Idle)

        compose
            .onNodeWithTag(
                UPDATES_INSTALLED_TAG,
            ).performScrollTo()
            .assertTextContains("0.1.0 (1200000005)", substring = true)
        compose.onNodeWithTag(UPDATES_RELEASES_TAG).performScrollTo().performClick()

        assertEquals(listOf(UpdateUrls.RELEASES_PAGE), links)
    }

    @Test
    fun everyProblemHasAMessage() {
        show(UpdateState.Idle)
        UpdateProblem.entries.forEach { assert(compose.activity.getString(it.messageRes).isNotBlank()) }
    }
}
