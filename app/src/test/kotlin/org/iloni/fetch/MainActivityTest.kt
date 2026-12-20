package org.iloni.fetch

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.engine.gecko.GeckoBrowserEngine
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun launchesIntoTheShell() {
        val engine = GeckoBrowserEngine.INFO
        compose.onNodeWithText("Fetch Dev").assertIsDisplayed()
        compose.onNodeWithText("${engine.name} ${engine.version}").assertIsDisplayed()
        compose.onNodeWithText("Search or type URL").assertIsDisplayed()
        compose.onNodeWithText("Dev").assertIsDisplayed()
    }

    @Test
    fun theAddressPillIsAFullTouchTarget() {
        compose
            .onNodeWithTag(ADDRESS_PILL_TAG)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun theBuildKnowsItsChannel() {
        assertEquals(ReleaseChannel.Dev, compose.activity.appContainer.channel)
        assertEquals(ReleaseChannel.Stable, ReleaseChannel.fromFlavor("stable"))
    }
}
