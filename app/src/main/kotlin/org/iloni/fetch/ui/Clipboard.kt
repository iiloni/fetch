package org.iloni.fetch.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.annotation.StringRes

/**
 * Puts [text] on the clipboard, and says so with [done] where the system does not. What comes from private browsing is
 * marked as sensitive, so that no keyboard or clipboard shows or keeps it.
 */
internal fun copyText(
    context: Context,
    text: String,
    @StringRes label: Int,
    @StringRes done: Int,
    isPrivate: Boolean,
) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    val clip = ClipData.newPlainText(context.getString(label), text)
    if (isPrivate) {
        clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
    }
    clipboard.setPrimaryClip(clip)
    // From Android 13 on, the system says so itself.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, done, Toast.LENGTH_SHORT).show()
    }
}

/** `ClipDescription.EXTRA_IS_SENSITIVE`, which keyboards know on earlier versions too. */
private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
