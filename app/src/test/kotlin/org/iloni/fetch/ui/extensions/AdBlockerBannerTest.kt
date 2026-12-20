package org.iloni.fetch.ui.extensions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.extensions.AdBlockerProblem
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AdBlockerBannerTest {
    @get:Rule
    val compose = createComposeRule()

    private var status by mutableStateOf<AdBlockerStatus>(AdBlockerStatus.NotInstalled)
    private var retries = 0

    private fun showBanner(initial: AdBlockerStatus) {
        status = initial
        compose.setContent {
            FetchTheme {
                AdBlockerBanner(status = status, onRetry = { retries++ })
            }
        }
    }

    @Test
    fun hiddenWhileFineOrBusy() {
        showBanner(AdBlockerStatus.NotInstalled)
        listOf(
            AdBlockerStatus.NotInstalled,
            AdBlockerStatus.Checking,
            AdBlockerStatus.Downloading,
            AdBlockerStatus.Installing,
            AdBlockerStatus.Installed("1.77.4", enabledInPrivate = true),
        ).forEach { state ->
            status = state
            compose.onNodeWithTag(AD_BLOCKER_BANNER_TAG).assertDoesNotExist()
        }
    }

    @Test
    fun offlineShowsTheWaitingNoteWithRetry() {
        showBanner(AdBlockerStatus.OfflineRetry(AdBlockerProblem.Network))

        compose.onNodeWithTag(AD_BLOCKER_BANNER_TAG).assertIsDisplayed()
        compose.onNodeWithText("Ad blocking is waiting for a connection").assertIsDisplayed()
        compose.onNodeWithText("Tracking Protection still guards every page", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Retry").assertHasClickAction().assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun failureShowsWhatWentWrong() {
        showBanner(AdBlockerStatus.Failed(AdBlockerProblem.HashMismatch))

        compose.onNodeWithText("Ad blocking couldn’t be set up").assertIsDisplayed()
        compose.onNodeWithText("didn’t match the reviewed uBlock Origin release", substring = true).assertIsDisplayed()
    }

    @Test
    fun retryCallsBackAndStaysWhileTheRetryRuns() {
        showBanner(AdBlockerStatus.OfflineRetry(AdBlockerProblem.Network))

        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)

        status = AdBlockerStatus.Checking
        compose.onNodeWithText("Retrying…").assertIsDisplayed().assertIsNotEnabled()

        status = AdBlockerStatus.Installed("1.77.4", enabledInPrivate = true)
        compose.onNodeWithTag(AD_BLOCKER_BANNER_TAG).assertDoesNotExist()
    }

    @Test
    fun aRetryThatFailsAgainOffersRetryAgain() {
        showBanner(AdBlockerStatus.OfflineRetry(AdBlockerProblem.Network))

        compose.onNodeWithText("Retry").performClick()
        status = AdBlockerStatus.Downloading
        compose.waitForIdle()
        status = AdBlockerStatus.OfflineRetry(AdBlockerProblem.Network)

        compose.onNodeWithText("Retry").assertIsDisplayed().performClick()
        assertEquals(2, retries)
    }

    @Test
    fun aRetryThatFailsBeforeAnyProgressShowsEndsRetrying() {
        showBanner(AdBlockerStatus.OfflineRetry(AdBlockerProblem.Network, attempt = 1))

        compose.onNodeWithText("Retry").performClick()
        // Offline, the run can fail within one frame: no in-progress state is ever composed.
        status = AdBlockerStatus.OfflineRetry(AdBlockerProblem.Network, attempt = 2)

        compose.onNodeWithText("Retry").assertIsEnabled().performClick()
        assertEquals(2, retries)
    }

    @Test
    fun aBusyServerIsNotCalledOffline() {
        showBanner(AdBlockerStatus.OfflineRetry(AdBlockerProblem.ServerBusy))

        compose.onNodeWithText("Ad blocking will be set up a little later").assertIsDisplayed()
        compose.onNodeWithText("Ad blocking is waiting for a connection").assertDoesNotExist()
    }

    @Test
    fun anotherProblemReplacesTheTextOnScreen() {
        showBanner(AdBlockerStatus.OfflineRetry(AdBlockerProblem.Network))

        status = AdBlockerStatus.Failed(AdBlockerProblem.HashMismatch)

        compose.onNodeWithText("Ad blocking couldn’t be set up").assertIsDisplayed()
        compose.onNodeWithText("Ad blocking is waiting for a connection").assertDoesNotExist()
    }

    @Test
    fun dismissHidesTheBanner() {
        showBanner(AdBlockerStatus.OfflineRetry(AdBlockerProblem.Network))

        compose.onNodeWithContentDescription("Dismiss").assertHeightIsAtLeast(48.dp).performClick()

        compose.onNodeWithTag(AD_BLOCKER_BANNER_TAG).assertDoesNotExist()
        assertEquals(0, retries)
    }

    @Test
    fun aDifferentProblemAfterDismissShowsAgain() {
        showBanner(AdBlockerStatus.OfflineRetry(AdBlockerProblem.Network))
        compose.onNodeWithContentDescription("Dismiss").performClick()

        status = AdBlockerStatus.OfflineRetry(AdBlockerProblem.Network)
        compose.onNodeWithTag(AD_BLOCKER_BANNER_TAG).assertDoesNotExist()

        status = AdBlockerStatus.Failed(AdBlockerProblem.InstallRejected)
        compose.onNodeWithTag(AD_BLOCKER_BANNER_TAG).assertIsDisplayed()
    }

    @Test
    fun statusCardDescribesEachState() {
        status = AdBlockerStatus.Installed("1.77.4", enabledInPrivate = true)
        compose.setContent {
            FetchTheme {
                AdBlockerStatusCard(status = status, onRetry = { retries++ })
            }
        }

        compose.onNodeWithText("uBlock Origin").assertIsDisplayed()
        compose.onNodeWithText("Version 1.77.4 · Blocks ads in private tabs too").assertIsDisplayed()
        compose.onNodeWithText("Retry").assertDoesNotExist()

        status = AdBlockerStatus.Installed("1.77.4", enabledInPrivate = false)
        compose.onNodeWithText("Version 1.77.4 · Regular tabs only").assertIsDisplayed()

        status = AdBlockerStatus.Downloading
        compose.onNodeWithText("Downloading from addons.mozilla.org…").assertIsDisplayed()

        status = AdBlockerStatus.Failed(AdBlockerProblem.BadResponse)
        compose.onNodeWithText("Couldn’t install").assertIsDisplayed()
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
    }
}
