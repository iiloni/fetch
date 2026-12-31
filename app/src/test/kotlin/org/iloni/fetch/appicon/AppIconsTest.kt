package org.iloni.fetch.appicon

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.MainActivity
import org.iloni.fetch.R
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.testing.FakeLauncherEntries
import org.iloni.fetch.testing.TestFetchApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The app icon switcher: what each channel may wear, and the launcher entries it switches. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestFetchApplication::class)
class AppIconsTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    /** What the launcher lists for Fetch, by alias. */
    private fun launcherEntries(): List<String> =
        context.packageManager
            .queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName),
                0,
            ).map { it.activityInfo.name.substringAfterLast('.') }

    @Test
    fun aBuildOffersItsChannelsIconAndThoseReleasedAfterIt() {
        assertEquals(listOf(AppIcon.Stable), AppIcon.choicesFor(ReleaseChannel.Stable))
        assertEquals(listOf(AppIcon.Stable, AppIcon.Preview), AppIcon.choicesFor(ReleaseChannel.Preview))
        assertEquals(AppIcon.entries, AppIcon.choicesFor(ReleaseChannel.Dev))
    }

    @Test
    fun eachChannelStartsWithItsOwnIcon() {
        for (channel in ReleaseChannel.entries) {
            val icons = AppIcons(channel, FakeLauncherEntries(AppIcon.defaultFor(channel)))
            assertEquals(channel.name, icons.current.value.name)
        }
    }

    @Test
    fun anIconOfAnEarlierChannelIsRefused() {
        val refused =
            listOf(
                ReleaseChannel.Stable to AppIcon.Preview,
                ReleaseChannel.Stable to AppIcon.Dev,
                ReleaseChannel.Preview to AppIcon.Dev,
            )
        for ((channel, icon) in refused) {
            val entries = FakeLauncherEntries(AppIcon.defaultFor(channel))
            assertThrows(IllegalArgumentException::class.java) { AppIcons(channel, entries).select(icon) }
            assertEquals(listOf(AppIcon.defaultFor(channel)), entries.shown)
        }
    }

    @Test
    fun switchingLeavesOnlyTheChosenEntryInTheLauncher() {
        val icons = AppIcons(context, ReleaseChannel.Dev)
        assertEquals(listOf("DevIcon"), launcherEntries())
        assertEquals(AppIcon.Dev, icons.current.value)

        for (icon in listOf(AppIcon.Stable, AppIcon.Preview, AppIcon.Dev)) {
            assertTrue(icons.select(icon))
            assertEquals(listOf(icon.alias), launcherEntries())
            assertEquals(icon, icons.current.value)
            // Android keeps the choice: the next process reads it back.
            assertEquals(icon, AppIcons(context, ReleaseChannel.Dev).current.value)
        }
    }

    @Test
    @Config(sdk = [32])
    fun switchingWorksOneEntryAtATimeBeforeAndroid13() {
        val icons = AppIcons(context, ReleaseChannel.Dev)
        assertTrue(icons.select(AppIcon.Preview))
        assertEquals(listOf("PreviewIcon"), launcherEntries())
    }

    @Test
    fun linksSharesAndDirectLaunchesReachTheActivityWhicheverIconIsChosen() {
        val packages = context.packageManager
        val link =
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .setPackage(context.packageName)
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(context.packageName)
        // As `dev.sh android` starts it.
        val direct = Intent().setClassName(context.packageName, "org.iloni.fetch.MainActivity")
        for (icon in AppIcon.entries) {
            AppIcons(context, ReleaseChannel.Dev).select(icon)
            for (intent in listOf(link, share, direct)) {
                val activity = packages.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)!!.activityInfo
                assertEquals(MainActivity::class.java.name, activity.name)
                assertTrue(activity.exported)
            }
        }
    }

    @Test
    fun everyEntryShowsItsChannelsIconAndOpensTheActivity() {
        val expected =
            mapOf(
                AppIcon.Stable to R.mipmap.ic_launcher,
                AppIcon.Preview to R.mipmap.ic_launcher_preview,
                AppIcon.Dev to R.mipmap.ic_launcher_dev,
            )
        for ((icon, mipmap) in expected) {
            val entry =
                context.packageManager.getActivityInfo(
                    ComponentName(context.packageName, "org.iloni.fetch.${icon.alias}"),
                    PackageManager.MATCH_DISABLED_COMPONENTS,
                )
            assertEquals(mipmap, entry.icon)
            assertEquals(MainActivity::class.java.name, entry.targetActivity)
        }
        assertEquals(R.mipmap.ic_launcher_dev, context.applicationInfo.icon)
    }

    @Test
    fun choosingTheIconInUseChangesNothing() {
        val entries = FakeLauncherEntries(AppIcon.Dev)
        assertTrue(AppIcons(ReleaseChannel.Dev, entries).select(AppIcon.Dev))
        assertEquals(0, entries.writes)
    }

    @Test
    fun aFailedSwitchKeepsTheOldIconAndNeverLeavesNone() {
        // Fails at each step in turn; the entries are set one by one, as before Android 13.
        for (step in 1..AppIcon.entries.size) {
            val entries = FakeLauncherEntries(AppIcon.Dev, failAtWrite = step)
            val icons = AppIcons(ReleaseChannel.Dev, entries)

            assertFalse(icons.select(AppIcon.Stable))

            assertEquals(listOf(AppIcon.Dev), entries.shown)
            assertEquals(AppIcon.Dev, icons.current.value)
            assertTrue("never without an entry", entries.fewestShown >= 1)
            assertTrue("it can be tried again", icons.select(AppIcon.Stable))
            assertEquals(listOf(AppIcon.Stable), entries.shown)
        }
    }

    @Test
    fun aLauncherLeftWithoutAnEntryGetsOneBack() {
        val entries = FakeLauncherEntries(AppIcon.Preview)
        for (icon in AppIcon.entries) entries.states[icon] = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        val icons = AppIcons(ReleaseChannel.Preview, entries)
        assertEquals(AppIcon.Preview, icons.current.value)

        assertTrue(icons.select(AppIcon.Preview))
        assertEquals(listOf(AppIcon.Preview), entries.shown)
    }

    @Test
    fun theSplashIsToldTheIconOnlyWhenItIsNotTheApplications() {
        fun icons(channel: ReleaseChannel) = AppIcons(channel, FakeLauncherEntries(AppIcon.defaultFor(channel)))
        assertNull(icons(ReleaseChannel.Stable).splashOverride(AppIcon.Stable))
        assertNull(icons(ReleaseChannel.Preview).splashOverride(AppIcon.Stable))
        assertEquals(AppIcon.Preview, icons(ReleaseChannel.Preview).splashOverride(AppIcon.Preview))
        assertNull(icons(ReleaseChannel.Dev).splashOverride(AppIcon.Dev))
        assertEquals(AppIcon.Stable, icons(ReleaseChannel.Dev).splashOverride(AppIcon.Stable))
        assertEquals(AppIcon.Preview, icons(ReleaseChannel.Dev).splashOverride(AppIcon.Preview))
    }
}
