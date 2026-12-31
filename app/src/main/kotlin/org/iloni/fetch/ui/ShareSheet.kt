package org.iloni.fetch.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import org.iloni.fetch.MainActivity

/** Android's share sheet for [send], without this Fetch, which takes shared links itself. */
internal fun shareSheet(
    context: Context,
    send: Intent,
    @StringRes title: Int,
): Intent =
    Intent
        .createChooser(send, context.getString(title))
        .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, MainActivity::class.java)))
