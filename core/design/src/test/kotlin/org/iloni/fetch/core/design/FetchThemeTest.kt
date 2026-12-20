package org.iloni.fetch.core.design

import android.provider.Settings
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FetchThemeTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var colors: FetchColors
    private lateinit var scheme: ColorScheme
    private lateinit var typography: Typography
    private lateinit var shapes: Shapes

    @Test
    fun lightAndDarkReachFetchAndMaterialComponents() {
        var dark by mutableStateOf(false)
        compose.setContent {
            FetchTheme(darkTheme = dark) {
                colors = FetchTheme.colors
                scheme = MaterialTheme.colorScheme
            }
        }
        compose.runOnIdle {
            assertEquals(LightFetchColors, colors)
            assertEquals(LightFetchColors.accent, scheme.primary)
            assertEquals(LightFetchColors.background, scheme.background)
            assertEquals(LightFetchColors.destructive, scheme.error)
        }
        dark = true
        compose.runOnIdle {
            assertEquals(DarkFetchColors, colors)
            assertEquals(DarkFetchColors.accent, scheme.primary)
            assertEquals(DarkFetchColors.content, scheme.onSurface)
            assertEquals(DarkFetchColors.privateAccent, scheme.tertiary)
        }
    }

    @Test
    fun materialComponentsGetFetchTypeAndShapes() {
        compose.setContent {
            FetchTheme {
                typography = MaterialTheme.typography
                shapes = MaterialTheme.shapes
            }
        }
        compose.runOnIdle {
            assertEquals(FetchTypography.Default.body, typography.bodyLarge)
            assertEquals(FetchFonts.Figtree, typography.labelLarge.fontFamily)
            assertEquals(FetchFonts.BricolageGrotesque, typography.displaySmall.fontFamily)
            assertEquals(FetchShapes().dialog, shapes.extraLarge)
        }
    }

    @Test
    fun reducedMotionFollowsTheSystemSetting() {
        val resolver = ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver
        var motion = FetchMotion()
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        try {
            compose.setContent { FetchTheme { motion = FetchTheme.motion } }
            compose.runOnIdle { assertTrue(motion.reducedMotion) }
        } finally {
            Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }
    }

    @Test
    fun motionIsExpressiveByDefault() {
        var motion = FetchMotion(reducedMotion = true)
        compose.setContent { FetchTheme { motion = FetchTheme.motion } }
        compose.runOnIdle { assertFalse(motion.reducedMotion) }
    }

    @Test
    fun hapticsPlayThroughTheViewsFeedback() {
        val played = mutableListOf<HapticFeedbackType>()
        val feedback =
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    played += hapticFeedbackType
                }
            }
        lateinit var haptics: FetchHaptics
        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides feedback) {
                FetchTheme { haptics = FetchTheme.haptics }
            }
        }
        compose.runOnIdle {
            haptics.tabSwitch()
            haptics.reject()
        }
        assertEquals(listOf(HapticFeedbackType.SegmentTick, HapticFeedbackType.Reject), played)
    }

    @Test
    fun glassFollowsTheThemeAndItsSettings() {
        lateinit var glass: FetchGlass
        compose.setContent {
            FetchTheme(darkTheme = true, reducedTransparency = true) { glass = FetchTheme.glass }
        }
        compose.runOnIdle {
            assertEquals(FetchGlassMode.Solid, glass.mode)
            assertEquals(DarkFetchColors, glass.colors)
        }
    }
}
