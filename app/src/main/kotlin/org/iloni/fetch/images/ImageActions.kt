package org.iloni.fetch.images

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.ImageProblem
import org.iloni.fetch.core.engine.PageImage
import org.iloni.fetch.core.engine.PageImageResult

/** What the screen tells the user about an image they asked for. */
sealed interface ImageNotice {
    /** It is taking a moment. */
    data object Loading : ImageNotice

    data object Copied : ImageNotice

    data class Failed(
        val problem: ImageProblem,
    ) : ImageNotice
}

/**
 * Saves, copies and shares the picture of an image held in a page (spec: Images). It lives above any
 * activity, so a fold does not lose a picture on its way, and outlives the tab it is from, but for a
 * private one's: what private browsing has not handed over by its end never is.
 *
 * Saving is a download like any other, from [onDownload] on. Copying and sharing go through [handover];
 * a new one takes the place of one still on its way. Methods must be called on the main thread, which
 * [scope] runs on too.
 */
class ImageActions(
    private val scope: CoroutineScope,
    private val handover: ImageHandover,
    private val copy: (HeldImage) -> Unit,
    private val onDownload: (DownloadRequest) -> Unit,
) {
    private val mutableNotices =
        MutableSharedFlow<ImageNotice>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val notices: SharedFlow<ImageNotice> = mutableNotices.asSharedFlow()

    private val mutableShare = MutableStateFlow<HeldImage?>(null)

    /** A picture ready to be shared, until the screen has taken it ([finishShare]). */
    val share: StateFlow<HeldImage?> = mutableShare.asStateFlow()

    private val privateJobs = mutableSetOf<Job>()
    private var handing: Job? = null
    private var handingIsPrivate = false

    /** The tab a share is on its way from. */
    private var sharingFrom: String? = null

    /** Downloads [image], held in [session]'s page. */
    fun save(
        session: EngineSession,
        image: PageImage,
    ) {
        run(session, image, onDownload)
    }

    /** Puts [image] on the clipboard. */
    fun copy(
        session: EngineSession,
        image: PageImage,
    ) = handOver(session, image) {
        copy(it)
        mutableNotices.tryEmit(ImageNotice.Copied)
    }

    /** Gets [image], held in the tab [tabId], ready to [share]. */
    fun share(
        session: EngineSession,
        image: PageImage,
        tabId: String,
    ) {
        handOver(session, image) { mutableShare.value = it }
        sharingFrom = tabId
    }

    fun finishShare(image: HeldImage) {
        if (mutableShare.value == image) mutableShare.value = null
        sharingFrom = null
    }

    /** [tabIds] are on screen now, two in split view: a share from another one would come out of nowhere. */
    fun onShown(tabIds: Set<String>) {
        if (sharingFrom == null || sharingFrom in tabIds) return
        callOff()
    }

    /**
     * Browsing data is being cleared, and the files of pictures with it. One still on its way would only
     * be written after that; a private tab's is not written at all.
     */
    suspend fun clear() {
        if (!handingIsPrivate) callOff()
        handover.clear()
    }

    /** Drops the copy or share on its way, and a share the screen has not taken yet. */
    private fun callOff() {
        handing?.cancel()
        mutableShare.value = null
        sharingFrom = null
    }

    /** Private browsing ended. */
    fun forgetPrivate() {
        privateJobs.toList().forEach { it.cancel() }
        if (mutableShare.value?.isPrivate == true) mutableShare.value = null
        handover.forgetPrivate()
    }

    private fun handOver(
        session: EngineSession,
        image: PageImage,
        onReady: (HeldImage) -> Unit,
    ) {
        callOff()
        handingIsPrivate = session.isPrivate
        handing =
            run(session, image) { request ->
                when (val result = handover.hold(request)) {
                    is HandoverResult.Ready -> onReady(result.image)
                    is HandoverResult.Failed -> mutableNotices.tryEmit(ImageNotice.Failed(result.problem))
                }
            }
    }

    private fun run(
        session: EngineSession,
        image: PageImage,
        onLoaded: suspend (DownloadRequest) -> Unit,
    ): Job {
        val job =
            scope.launch {
                val patience =
                    launch {
                        delay(PATIENCE_MS)
                        mutableNotices.tryEmit(ImageNotice.Loading)
                    }
                when (val result = session.loadImage(image)) {
                    is PageImageResult.Loaded -> onLoaded(result.request)
                    is PageImageResult.Failed -> mutableNotices.tryEmit(ImageNotice.Failed(result.problem))
                }
                patience.cancel()
            }
        if (session.isPrivate) {
            privateJobs += job
            job.invokeOnCompletion { privateJobs -= job }
        }
        return job
    }

    private companion object {
        /** Most pictures are here sooner; then there is nothing to say. */
        const val PATIENCE_MS = 1_000L
    }
}

/** Puts [image] on the clipboard. One from a private tab is marked sensitive, so previews leave it out. */
internal fun copyImage(
    context: Context,
    image: HeldImage,
) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    val clip = imageClip(context, image)
    if (image.isPrivate) {
        clip.description.extras =
            PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    clipboard.setPrimaryClip(clip)
}

/** Offers [image] to other apps; only the one the user picks may read it. */
internal fun shareImageIntent(
    context: Context,
    image: HeldImage,
): Intent {
    val send =
        Intent(Intent.ACTION_SEND).apply {
            type = image.mimeType
            putExtra(Intent.EXTRA_STREAM, image.uri)
            // Grants go by the clip, and the share sheet draws its preview from it.
            clipData = imageClip(context, image)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    return Intent.createChooser(send, context.getString(R.string.menu_share_chooser))
}

private fun imageClip(
    context: Context,
    image: HeldImage,
) = ClipData(context.getString(R.string.image_clip_label), arrayOf(image.mimeType), ClipData.Item(image.uri))
