package org.iloni.fetch.core.engine.gecko

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import org.iloni.fetch.core.engine.CapturePolicy
import org.iloni.fetch.core.engine.EnginePermissionRequest
import org.iloni.fetch.core.engine.EngineRequestQueue
import org.iloni.fetch.core.engine.SitePermissionChoice
import org.iloni.fetch.core.engine.SitePermissionKind
import org.iloni.fetch.core.engine.satisfiedBy
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.MediaSource

/**
 * Turns GeckoView's permission requests into [EnginePermissionRequest]s on [queue]. Every
 * callback and [GeckoResult] is answered exactly once, by the user or by the session closing
 * (which denies the whole queue), so a page never waits forever.
 *
 * What Gecko remembers: an allowed site permission is stored by Gecko's permission manager,
 * for good in a regular session; for a private one GeckoView keeps it only for the private
 * browsing session, in memory (see `StorageController.setPrivateBrowsingPermanentPermission`,
 * which Fetch never calls). A denial is answered as "ask again", so nothing is remembered
 * against a site unless the user blocks it in its settings ([GeckoSitePermissions]). Gecko may ask
 * here whatever it has stored (it does for location) and stores the reply over it, so the stored
 * answer is looked up first ([storedChoice]) and given back. Gecko never
 * stores camera and microphone grants: each call asks again, unless [capturePolicy] has an answer.
 */
internal class GeckoPermissionDelegate(
    private val isPrivate: Boolean,
    private val queue: EngineRequestQueue<EnginePermissionRequest>,
    /**
     * Android permission requests, shared by every session: GeckoView asks for camera and
     * microphone from its most recently active window, which need not be the tab on screen.
     */
    private val appQueue: EngineRequestQueue<EnginePermissionRequest>,
    private val capturePolicy: CapturePolicy,
    /** Runs [storedChoice]; cancelled as the session closes, which answers what was waiting on it. */
    private val scope: CoroutineScope,
    private val storedChoice: suspend (PermissionQuestion) -> SitePermissionChoice,
    /** The address of the page the user sees, for requests that name only an embedded site. */
    private val pageUrl: () -> String,
    private val hasAndroidPermission: (String) -> Boolean,
) : PermissionDelegate {
    constructor(
        context: Context,
        isPrivate: Boolean,
        queue: EngineRequestQueue<EnginePermissionRequest>,
        appQueue: EngineRequestQueue<EnginePermissionRequest>,
        capturePolicy: CapturePolicy,
        scope: CoroutineScope,
        storedChoice: suspend (PermissionQuestion) -> SitePermissionChoice,
        pageUrl: () -> String,
    ) : this(
        isPrivate,
        queue,
        appQueue,
        capturePolicy,
        scope,
        storedChoice,
        pageUrl,
        { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED },
    )

    override fun onAndroidPermissionsRequest(
        session: GeckoSession,
        permissions: Array<out String>?,
        callback: PermissionDelegate.Callback,
    ) = requestAppPermissions(permissions.orEmpty().toList()) { granted ->
        if (granted) callback.grant() else callback.reject()
    }

    override fun onContentPermissionRequest(
        session: GeckoSession,
        perm: ContentPermission,
    ): GeckoResult<Int> {
        val result = GeckoResult<Int>()
        requestContentPermission(
            permission = perm.permission,
            uri = perm.uri,
            thirdPartyOrigin = perm.thirdPartyOrigin,
            privateMode = perm.privateMode,
        ) { value -> result.complete(value) }
        return result
    }

    override fun onMediaPermissionRequest(
        session: GeckoSession,
        uri: String,
        video: Array<out MediaSource>?,
        audio: Array<out MediaSource>?,
        callback: PermissionDelegate.MediaCallback,
    ) {
        val pick = pickMediaSources(video.orEmpty().toList(), audio.orEmpty().toList()) { it.source }
        if (pick == null) {
            // Screen sharing, or devices other than a camera and microphone: not offered.
            callback.reject()
            return
        }
        requestCapture(uri, pick.kinds) { allowed ->
            if (allowed) callback.grant(pick.video, pick.audio) else callback.reject()
        }
    }

    /**
     * Answers a request for [kinds] of capture from the document at [uri] by the site's settings,
     * or asks the user. An embedded site is held to the page's settings too: it is refused where
     * either is, and gets nothing unasked only because the page may have it.
     */
    internal fun requestCapture(
        uri: String,
        kinds: Set<SitePermissionKind>,
        answer: (Boolean) -> Unit,
    ) {
        val choices =
            setOf(uri, pageUrl()).map { capturePolicy.permissionsFor(it, isPrivate) }.flatMap { site ->
                kinds.map { if (it == SitePermissionKind.Camera) site.camera else site.microphone }
            }
        when {
            SitePermissionChoice.Block in choices -> {
                answer(false)
            }

            choices.all { it == SitePermissionChoice.Allow } -> {
                answer(true)
            }

            else -> {
                queue.add(
                    EnginePermissionRequest.ContentPermission(
                        host = displayHost(uri),
                        kinds = kinds,
                        isPrivate = isPrivate,
                        onResult = answer,
                    ),
                )
            }
        }
    }

    /**
     * Gecko wants [permissions] for a page. It asks for the camera and microphone before it asks
     * about the site, so a site blocked from them is refused here, or Android's dialog would show.
     */
    internal fun requestAppPermissions(
        permissions: List<String>,
        answer: (granted: Boolean) -> Unit,
    ) {
        val site = capturePolicy.permissionsFor(pageUrl(), isPrivate)
        val isBlocked =
            permissions.filterNot(hasAndroidPermission).any {
                when (it) {
                    Manifest.permission.CAMERA -> site.camera == SitePermissionChoice.Block
                    Manifest.permission.RECORD_AUDIO -> site.microphone == SitePermissionChoice.Block
                    else -> false
                }
            }
        if (isBlocked) answer(false) else requestAndroidPermissions(permissions, answer)
    }

    /** Grants at once what Fetch already holds; asks the user (through the app) for the rest. */
    internal fun requestAndroidPermissions(
        permissions: List<String>,
        answer: (granted: Boolean) -> Unit,
    ) {
        val missing = permissions.filterNot { satisfiedBy(it, hasAndroidPermission) }.distinct()
        if (missing.isEmpty()) {
            answer(true)
            return
        }
        appQueue.add(
            EnginePermissionRequest.AndroidPermissions(
                permissions = missing,
                onAnswer = answer,
            ),
        )
    }

    /** Answers [permission] by policy or by what is stored, or asks the user; [answer] gets Gecko's value. */
    internal fun requestContentPermission(
        permission: Int,
        uri: String?,
        thirdPartyOrigin: String?,
        privateMode: Boolean,
        answer: (Int) -> Unit,
    ) {
        when (val policy = contentPermissionPolicy(permission)) {
            is ContentPolicy.Answer -> {
                answer(policy.value)
            }

            is ContentPolicy.Ask -> {
                // For storage access Gecko names only the embedded site (`uri` and
                // `thirdPartyOrigin` both); the site it asks about is the page on screen.
                val storageAccess = policy.kind == SitePermissionKind.StorageAccess
                val question =
                    PermissionQuestion(
                        url = if (storageAccess) pageUrl() else uri.orEmpty(),
                        kind = policy.kind,
                        isPrivate = isPrivate || privateMode,
                        thirdPartyUrl = (thirdPartyOrigin ?: uri).takeIf { storageAccess },
                    )
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    val choice =
                        try {
                            storedChoice(question)
                        } catch (e: CancellationException) {
                            // The session closed: the page is gone, but Gecko still waits.
                            answer(ContentPermission.VALUE_PROMPT)
                            throw e
                        }
                    answerContentPermission(question, choice, answer)
                }
            }
        }
    }

    private fun answerContentPermission(
        question: PermissionQuestion,
        stored: SitePermissionChoice,
        answer: (Int) -> Unit,
    ) {
        when (stored) {
            SitePermissionChoice.Block -> {
                answer(ContentPermission.VALUE_DENY)
            }

            SitePermissionChoice.Allow -> {
                allow(question.kind, answer)
            }

            SitePermissionChoice.Ask -> {
                queue.add(
                    EnginePermissionRequest.ContentPermission(
                        host = displayHost(question.url),
                        kinds = setOf(question.kind),
                        isPrivate = question.isPrivate,
                        thirdPartyHost = question.thirdPartyUrl?.let(::displayHost),
                        onResult = { allowed ->
                            if (allowed) allow(question.kind, answer) else answer(ContentPermission.VALUE_PROMPT)
                        },
                    ),
                )
            }
        }
    }

    /**
     * Allows the site, once Fetch may use the device's location if that is what it asked for. Gecko
     * asks for that itself after this, but would block the site for good if the user refused it.
     */
    private fun allow(
        kind: SitePermissionKind,
        answer: (Int) -> Unit,
    ) {
        if (kind != SitePermissionKind.Location) {
            answer(ContentPermission.VALUE_ALLOW)
            return
        }
        requestAndroidPermissions(listOf(Manifest.permission.ACCESS_FINE_LOCATION)) { granted ->
            answer(if (granted) ContentPermission.VALUE_ALLOW else ContentPermission.VALUE_PROMPT)
        }
    }
}

/** What a site asks for, to look up whether that was answered before. */
internal data class PermissionQuestion(
    val url: String,
    val kind: SitePermissionKind,
    val isPrivate: Boolean,
    /** The embedded site, for [SitePermissionKind.StorageAccess]. */
    val thirdPartyUrl: String? = null,
)

/** How Fetch answers a kind of site permission: by asking the user, or by itself. */
internal sealed interface ContentPolicy {
    data class Ask(
        val kind: SitePermissionKind,
    ) : ContentPolicy

    /** Answered without asking, with one of [ContentPermission]'s values. */
    data class Answer(
        val value: Int,
    ) : ContentPolicy
}

/**
 * Fetch's policy per GeckoView permission. Silent autoplay plays; autoplay with sound waits
 * for the user to start it, as Firefox's default does, without a dialog on every video. Web
 * notifications and WebXR are not offered in v1, so they are refused without asking (and
 * without remembering, so they can be offered later). Everything a user can judge is asked.
 */
internal fun contentPermissionPolicy(permission: Int): ContentPolicy =
    when (permission) {
        PermissionDelegate.PERMISSION_GEOLOCATION -> ContentPolicy.Ask(SitePermissionKind.Location)
        PermissionDelegate.PERMISSION_PERSISTENT_STORAGE -> ContentPolicy.Ask(SitePermissionKind.PersistentStorage)
        PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS -> ContentPolicy.Ask(SitePermissionKind.ProtectedMedia)
        PermissionDelegate.PERMISSION_STORAGE_ACCESS -> ContentPolicy.Ask(SitePermissionKind.StorageAccess)
        PermissionDelegate.PERMISSION_LOCAL_NETWORK_ACCESS -> ContentPolicy.Ask(SitePermissionKind.LocalNetwork)
        PermissionDelegate.PERMISSION_LOCAL_DEVICE_ACCESS -> ContentPolicy.Ask(SitePermissionKind.LocalDevice)
        PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE -> ContentPolicy.Answer(ContentPermission.VALUE_ALLOW)
        else -> ContentPolicy.Answer(ContentPermission.VALUE_PROMPT)
    }

/** The camera and microphone to hand a page, and what to ask the user for. */
internal data class MediaPick<T>(
    val video: T?,
    val audio: T?,
) {
    val kinds: Set<SitePermissionKind>
        get() =
            buildSet {
                if (video != null) add(SitePermissionKind.Camera)
                if (audio != null) add(SitePermissionKind.Microphone)
            }
}

/**
 * The first camera among [video] and the first microphone among [audio]. Null when the page
 * asked for a kind of device with no camera or microphone among it (a screen, a window), or
 * for nothing: Fetch then refuses rather than hand over half of what was asked.
 */
internal fun <T> pickMediaSources(
    video: List<T>,
    audio: List<T>,
    sourceOf: (T) -> Int,
): MediaPick<T>? {
    val camera = video.firstOrNull { sourceOf(it) == MediaSource.SOURCE_CAMERA }
    val microphone = audio.firstOrNull { sourceOf(it) == MediaSource.SOURCE_MICROPHONE }
    if (video.isNotEmpty() && camera == null) return null
    if (audio.isNotEmpty() && microphone == null) return null
    if (camera == null && microphone == null) return null
    return MediaPick(camera, microphone)
}
