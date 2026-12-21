package org.iloni.fetch.updates

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.File

/**
 * [UpdateInstaller] over Android's package installer: the APK is shared read-only through
 * Fetch's [FileProvider], which exposes only the updater's cache directory
 * (`res/xml/update_file_paths.xml`). Android itself refuses an APK signed with another key.
 * [openPermissionScreen] starts the system's "install unknown apps" screen for Fetch, and
 * should report back (to [AppUpdater.onPermissionResult]) once the user returns.
 */
class AndroidUpdateInstaller(
    private val context: Context,
    private val openPermissionScreen: (Intent) -> Unit,
) : UpdateInstaller {
    override fun canRequestInstalls(): Boolean = context.packageManager.canRequestPackageInstalls()

    override fun requestPermission() {
        openPermissionScreen(permissionIntent(context.packageName))
    }

    override fun launch(apk: File) {
        val intent = installIntent(context, apk)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    companion object {
        /** The cache directory the updater downloads into, the one [FileProvider] shares. */
        const val DIRECTORY = "updates"

        private const val APK_TYPE = "application/vnd.android.package-archive"

        fun authority(packageName: String): String = "$packageName.updates"

        fun permissionIntent(packageName: String): Intent =
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:$packageName".toUri())

        fun installIntent(
            context: Context,
            apk: File,
        ): Intent {
            val uri = FileProvider.getUriForFile(context, authority(context.packageName), apk)
            return Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_TYPE)
                clipData = ClipData.newRawUri(null, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }
}
