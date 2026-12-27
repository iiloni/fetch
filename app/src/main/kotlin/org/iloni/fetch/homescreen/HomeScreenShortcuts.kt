package org.iloni.fetch.homescreen

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import org.iloni.fetch.MainActivity
import org.iloni.fetch.browser.FaviconStore
import org.iloni.fetch.browser.shortcutIconOrigins
import org.iloni.fetch.core.engine.LinkKind
import java.security.MessageDigest

/**
 * Icons on Android's home screen that open a page in Fetch (spec: Pages on the home screen). Each is a link, not a web
 * app. Its intent goes to the manifest's `.PageShortcut`, which is not exported: Android starts it for the launcher as
 * Fetch itself, and no other app can, so none can have an open tab shown or learn that there is one.
 */
internal object HomeScreenShortcuts {
    private const val LOG_TAG = "FetchHomeScreen"

    // The alias's class name takes the manifest's namespace, which the application ID extends.
    private const val ENTRY = "org.iloni.fetch.PageShortcut"

    /**
     * The activity a shortcut is said to belong to, the first that Android takes: one that is never turned off. Left
     * to Android (null) it is the launcher entry showing, and the launcher deletes the page's icon once a change of
     * app icon turns that entry off.
     */
    private val OWNERS = listOf(MainActivity::class.java.name, null)

    /** Whether the launcher in use takes icons from apps. */
    fun isSupported(context: Context): Boolean =
        try {
            ShortcutManagerCompat.isRequestPinShortcutSupported(context)
        } catch (error: IllegalStateException) {
            // While the user is locked.
            Log.w(LOG_TAG, "The launcher could not be asked", error)
            false
        }

    /**
     * Has Android ask the user to put the page at [url] on the home screen, named [title], with its site's icon from
     * [favicons] or its first letter. False if that could not be asked.
     */
    suspend fun request(
        context: Context,
        title: String,
        url: String,
        favicons: FaviconStore,
    ): Boolean {
        if (LinkKind.of(url) != LinkKind.Web) return false
        val siteIcon = shortcutIconOrigins(url).firstNotNullOfOrNull { favicons.load(it, isPrivate = false) }
        val icon = homeScreenIcon(context, siteIcon, title)
        for (owner in OWNERS) {
            try {
                val shortcut = shortcut(context, title, url, icon, owner)
                return ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
            } catch (error: RuntimeException) {
                // This Android refuses that owner, or Fetch or the launcher has just left the screen.
                Log.w(LOG_TAG, "The home screen could not be asked for $owner", error)
            }
        }
        return false
    }

    internal fun shortcut(
        context: Context,
        title: String,
        url: String,
        icon: Bitmap,
        owner: String?,
    ): ShortcutInfoCompat =
        ShortcutInfoCompat
            .Builder(context, idOf(url))
            .setShortLabel(title)
            .setLongLabel(title)
            .setIcon(IconCompat.createWithAdaptiveBitmap(icon))
            .setIntent(
                Intent(Intent.ACTION_VIEW, url.toUri()).setComponent(ComponentName(context.packageName, ENTRY)),
            ).apply { owner?.let { setActivity(ComponentName(context.packageName, it)) } }
            .build()

    /** Whether [intent], which started [MainActivity], is one of these icons'. */
    fun isFrom(intent: Intent): Boolean = intent.component?.className == ENTRY

    /** One icon's for each address. A hash, as launchers see it and an address can be long. */
    private fun idOf(url: String): String =
        "page-" + MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).toHexString()
}
