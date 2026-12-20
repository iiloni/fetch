package org.iloni.fetch.core.engine.gecko

import android.content.Context
import android.content.pm.PackageManager
import org.iloni.fetch.core.engine.EnginePermissionRequest
import org.iloni.fetch.core.engine.EngineRequestQueue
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
 * against a site until Fetch has site settings to undo it. Camera and microphone grants are
 * never stored: each call asks again.
 */
internal class GeckoPermissionDelegate(
    private val isPrivate: Boolean,
    private val queue: EngineRequestQueue<EnginePermissionRequest>,
    /**
     * Android permission requests, shared by every session: GeckoView asks for camera and
     * microphone from its most recently active window, which need not be the tab on screen.
     */
    private val appQueue: EngineRequestQueue<EnginePermissionRequest>,
    /** The address of the page the user sees, for requests that name only an embedded site. */
    private val pageUrl: () -> String,
    private val hasAndroidPermission: (String) -> Boolean,
) : PermissionDelegate {
    constructor(
        context: Context,
        isPrivate: Boolean,
        queue: EngineRequestQueue<EnginePermissionRequest>,
        appQueue: EngineRequestQueue<EnginePermissionRequest>,
        pageUrl: () -> String,
    ) : this(
        isPrivate,
        queue,
        appQueue,
        pageUrl,
        { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED },
    )

    override fun onAndroidPermissionsRequest(
        session: GeckoSession,
        permissions: Array<out String>?,
        callback: PermissionDelegate.Callback,
    ) = requestAndroidPermissions(permissions.orEmpty().toList(), callback)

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
        queue.add(
            EnginePermissionRequest.ContentPermission(
                host = displayHost(uri),
                kinds = pick.kinds,
                isPrivate = isPrivate,
                onResult = { allowed -> if (allowed) callback.grant(pick.video, pick.audio) else callback.reject() },
            ),
        )
    }

    /** Grants at once what Fetch already holds; asks the user (through the app) for the rest. */
    internal fun requestAndroidPermissions(
        permissions: List<String>,
        callback: PermissionDelegate.Callback,
    ) {
        val missing = permissions.filterNot { satisfiedBy(it, hasAndroidPermission) }.distinct()
        if (missing.isEmpty()) {
            callback.grant()
            return
        }
        appQueue.add(
            EnginePermissionRequest.AndroidPermissions(
                permissions = missing,
                onAnswer = { granted -> if (granted) callback.grant() else callback.reject() },
            ),
        )
    }

    /** Answers [permission] by policy, or asks the user; [answer] gets Gecko's value. */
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
                queue.add(
                    EnginePermissionRequest.ContentPermission(
                        host = displayHost(if (storageAccess) pageUrl() else uri.orEmpty()),
                        kinds = setOf(policy.kind),
                        isPrivate = isPrivate || privateMode,
                        thirdPartyHost = if (storageAccess) displayHost(thirdPartyOrigin ?: uri.orEmpty()) else null,
                        onResult = { allowed ->
                            answer(if (allowed) ContentPermission.VALUE_ALLOW else ContentPermission.VALUE_PROMPT)
                        },
                    ),
                )
            }
        }
    }
}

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
