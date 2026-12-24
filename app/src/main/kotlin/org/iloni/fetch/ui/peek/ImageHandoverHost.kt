package org.iloni.fetch.ui.peek

import android.content.ActivityNotFoundException
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.core.engine.ImageProblem
import org.iloni.fetch.images.ImageActions
import org.iloni.fetch.images.ImageNotice
import org.iloni.fetch.images.shareImageIntent

/**
 * Says how it went with an image the user copied, shared or saved, and opens Android's share sheet once
 * one to share is here, as long as the tab it is from is still showing ([shownTabIds]). Away from the
 * screen nothing is said, and a share waits.
 */
@Composable
internal fun ImageHandoverHost(
    images: ImageActions,
    shownTabIds: Set<String>,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(images, shownTabIds) { images.onShown(shownTabIds) }
    LaunchedEffect(images, context, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch { images.notices.collect { notice -> noticeText(notice)?.let(context::toast) } }
            images.share.filterNotNull().collect { image ->
                images.finishShare(image)
                try {
                    context.startActivity(shareImageIntent(context, image))
                } catch (_: ActivityNotFoundException) {
                    context.toast(R.string.menu_share_none)
                }
            }
        }
    }
}

@StringRes
private fun noticeText(notice: ImageNotice): Int? =
    when (notice) {
        ImageNotice.Loading -> {
            R.string.image_loading
        }

        // From Android 13 on, the system says so itself.
        ImageNotice.Copied -> {
            R.string.image_copied.takeIf { Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU }
        }

        is ImageNotice.Failed -> {
            when (notice.problem) {
                ImageProblem.Unreachable -> R.string.image_unreachable
                ImageProblem.Refused -> R.string.image_refused
                ImageProblem.NotAnImage -> R.string.image_not_an_image
                ImageProblem.TooLarge -> R.string.image_too_large
            }
        }
    }

private fun Context.toast(
    @StringRes text: Int,
) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
