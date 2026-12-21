package org.iloni.fetch.ui.splash

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.browser.NewTabPage
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SplashHandoffTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val handoff = SplashHandoff()
    private val splash = FakeSplash()

    private class FakeSplash(
        override val iconBounds: Rect? = Rect(100f, 500f, 260f, 660f),
    ) : SplashLayer {
        val backgrounds = mutableListOf<Float>()
        val icons = mutableListOf<Pair<Rect, Float>>()
        val fades = mutableListOf<Float>()
        var removals = 0

        override fun fadeBackground(alpha: Float) {
            backgrounds += alpha
        }

        override fun placeIcon(
            bounds: Rect,
            alpha: Float,
        ) {
            icons += bounds to alpha
        }

        override fun fade(alpha: Float) {
            fades += alpha
        }

        override fun remove() {
            removals++
        }
    }

    private fun show(
        toWordmark: Boolean = true,
        reducedMotion: Boolean = false,
        isPrivate: Boolean = false,
    ) {
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                NewTabPage(
                    appIcon = AppIcon.Stable,
                    shortcuts = FakeShortcutRepository(),
                    searchTemplate = "https://search.example/?q=%s",
                    onOpen = {},
                    modifier = Modifier.fillMaxSize(),
                    isPrivate = isPrivate,
                    splash = handoff,
                )
                SplashExit(handoff, toWordmark = toWordmark)
            }
        }
        compose.waitForIdle()
    }

    private fun exit(with: FakeSplash = splash) {
        compose.runOnIdle { handoff.begin(with) }
        compose.waitForIdle()
    }

    @Test
    fun theIconFliesFromTheSplashToTheWordmark() {
        show()
        val rest = checkNotNull(handoff.wordmarkBounds)
        exit()

        assertEquals(splash.iconBounds, splash.icons.first().first)
        assertEquals(rest, splash.icons.last().first)
        assertEquals("the wordmark's own icon is left", 0f, splash.icons.last().second)
        assertEquals("the page shows around it", 0f, splash.backgrounds.last())
        assertTrue(splash.fades.isEmpty())
        assertEquals(1, splash.removals)
        assertNull(handoff.layer)
        assertEquals(IconFlight.Rest, handoff.wordmarkFlight())
        assertNull("the tile is whole", handoff.wordmarkCorner())
        assertEquals(1f, handoff.letteringAlpha())
    }

    @Test
    fun theWordmarksIconMakesTheSameFlight() {
        compose.mainClock.autoAdvance = false
        show()
        compose.mainClock.advanceTimeBy(100)
        val rest = checkNotNull(handoff.wordmarkBounds)
        compose.runOnUiThread {
            handoff.begin(splash)
            Snapshot.sendApplyNotifications()
        }
        compose.mainClock.advanceTimeBy(160)

        val (icon, iconAlpha) = splash.icons.last()
        val flight = handoff.wordmarkFlight()
        assertTrue("under way", icon != rest && icon != splash.iconBounds)
        assertEquals(icon.width, rest.width * flight.scale, 0.01f)
        assertEquals(icon.center.x, rest.center.x + flight.translationX, 0.01f)
        assertEquals(icon.center.y, rest.center.y + flight.translationY, 0.01f)
        assertTrue("never both see-through", iconAlpha == 1f || flight.alpha == 1f)
        assertTrue("between a circle and the tile", checkNotNull(handoff.wordmarkCorner()) in 0.23f..0.49f)
    }

    @Test
    fun overAnythingElseTheSplashFades() {
        show(toWordmark = false)
        exit()
        assertFaded()
    }

    @Test
    fun aPageWithoutTheWordmarkGetsAFade() {
        show(isPrivate = true)
        assertNull(handoff.wordmarkBounds)
        exit()
        assertFaded()
    }

    @Test
    fun reducedMotionFadesInstead() {
        show(reducedMotion = true)
        exit()
        assertFaded()
    }

    @Test
    fun aSplashWithoutAnIconFades() {
        show()
        val plain = FakeSplash(iconBounds = null)
        exit(plain)
        assertFaded(plain)
    }

    private fun assertFaded(splash: FakeSplash = this.splash) {
        assertTrue(splash.icons.isEmpty())
        assertEquals(0f, splash.fades.last())
        assertEquals(1, splash.removals)
        assertNull(handoff.layer)
    }
}
