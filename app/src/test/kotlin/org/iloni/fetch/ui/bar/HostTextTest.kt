package org.iloni.fetch.ui.bar

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HostTextTest {
    @get:Rule
    val compose = createComposeRule()

    private var boxWidth by mutableStateOf(400.dp)

    private fun show(host: String) {
        compose.setContent {
            FetchTheme(darkTheme = false, reducedMotion = false) {
                Column {
                    Box(Modifier.width(boxWidth).testTag("box")) {
                        HostText(
                            AddressLabel.Host(host),
                            FetchTheme.typography.address,
                            FetchTheme.colors.content,
                            Modifier.wrapContentWidth(Alignment.Start, unbounded = false),
                        )
                    }
                    // The site at its natural width, to compare against.
                    Text(
                        text = AddressLabel.Host(host).site,
                        modifier = Modifier.testTag("reference"),
                        style = FetchTheme.typography.address,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot()

    private fun assertNear(
        expected: Dp,
        actual: Dp,
    ) = assertTrue("expected $expected, was $actual", (expected - actual).value in -1f..1f)

    @Test
    fun aHostThatFitsReadsWholeFromItsStart() {
        show("en.wikipedia.org")
        compose.onNodeWithText("en.wikipedia.org").assertExists()
        val start = bounds(HOST_START_TAG)
        val site = bounds(HOST_SITE_TAG)
        assertNear(bounds("box").left, start.left)
        assertNear(start.right, site.left)
        assertNear(bounds("reference").width, site.width)
    }

    @Test
    fun aLongHostLosesTheMiddleAndKeepsItsStartAndItsWholeSite() {
        show("paypal.com.account-verify.evil.test")
        val site = bounds("reference").width
        boxWidth = site + 40.dp
        compose.waitForIdle()

        val box = bounds("box")
        val start = bounds(HOST_START_TAG)
        val shown = bounds(HOST_SITE_TAG)
        // The start is anchored to the left and cut short; the site is never cut.
        assertNear(box.left, start.left)
        assertTrue(start.width > 0.dp)
        assertNear(site, shown.width)
        assertNear(box.right, shown.right)
        // Assistive technology still hears the whole host.
        compose.onNodeWithText("paypal.com.account-verify.evil.test").assertExists()
    }

    @Test
    fun aSiteTooLongOnItsOwnIsAllThatShows() {
        show("a.very-long-registrable-domain-name-for-testing.example")
        boxWidth = 80.dp
        compose.waitForIdle()
        assertEquals(0f, bounds(HOST_START_TAG).width.value)
        assertNear(80.dp, bounds(HOST_SITE_TAG).width)
    }
}
