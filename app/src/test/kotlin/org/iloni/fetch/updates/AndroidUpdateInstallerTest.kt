package org.iloni.fetch.updates

import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.io.File

/** The handoff to Android's installer through Fetch's scoped FileProvider. */
@RunWith(AndroidJUnit4::class)
class AndroidUpdateInstallerTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val permissionScreens = mutableListOf<Intent>()
    private val installer = AndroidUpdateInstaller(context) { permissionScreens += it }

    // One test only: FileProvider caches its roots for the process, and each Robolectric test
    // has a new data directory.
    @Test
    fun theApkIsSharedReadOnlyFromTheUpdatesCacheDirectoryAndNothingElseIs() {
        val directory = File(context.cacheDir, AndroidUpdateInstaller.DIRECTORY).apply { mkdirs() }
        val apk = File(directory, "1-fetch-0.2.0-arm64-v8a.apk").apply { writeText("apk") }

        val intent = AndroidUpdateInstaller.installIntent(context, apk)

        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertEquals("content", intent.data?.scheme)
        assertEquals("${context.packageName}.updates", intent.data?.authority)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertFalse(intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0)
        assertEquals(intent.data, intent.clipData?.getItemAt(0)?.uri)

        val elsewhere = File(context.filesDir, "secret.db").apply { writeText("x") }
        assertThrows(IllegalArgumentException::class.java) { AndroidUpdateInstaller.installIntent(context, elsewhere) }
        val thumbnail =
            File(
                File(context.cacheDir, "tab_thumbnails").apply { mkdirs() },
                "a.png",
            ).apply { writeText("x") }
        assertThrows(IllegalArgumentException::class.java) { AndroidUpdateInstaller.installIntent(context, thumbnail) }

        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)
        assertTrue(installer.canRequestInstalls())
        installer.launch(apk)
        val started = shadowOf(context).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(intent.data, started.data)
        // Not an activity here, so the installer gets a task of its own.
        assertTrue(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test
    fun thePermissionScreenIsFetchsOwnUnknownSourcesEntry() {
        shadowOf(context.packageManager).setCanRequestPackageInstalls(false)
        assertFalse(installer.canRequestInstalls())

        installer.requestPermission()

        val intent = permissionScreens.single()
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, intent.action)
        assertEquals("package:${context.packageName}", intent.dataString)
    }
}
