package org.iloni.fetch.core.engine

import android.Manifest

/**
 * Something the engine needs permission for: an Android runtime permission Fetch must hold
 * first, or a site asking for a capability. Answered once; dismissing denies.
 */
sealed class EnginePermissionRequest(
    onDismiss: () -> Unit,
) : EngineRequest(onDismiss) {
    /**
     * The engine needs Android [permissions] (camera, microphone, location) to pass a
     * capability on to a site: location after the user allowed the site, camera and
     * microphone before the site is asked. These belong to the app, not a tab, so every
     * session shows them, whichever tab the engine asked from. The app asks Android and
     * reports what it granted with [onResult].
     */
    class AndroidPermissions(
        val permissions: List<String>,
        private val onAnswer: (granted: Boolean) -> Unit,
        onDismiss: () -> Unit = { onAnswer(false) },
    ) : EnginePermissionRequest(onDismiss) {
        /**
         * What Android answered for each permission; granted only when every one was.
         * Approximate location stands in for precise: the engine then locates with what the
         * user allowed, and refusing would make the engine block the site for good.
         */
        fun onResult(results: Map<String, Boolean>) =
            complete { onAnswer(permissions.all { permission -> satisfiedBy(permission) { results[it] == true } }) }

        /**
         * The permissions to ask Android for. Android 12 and later ignore a request for
         * precise location on its own, so coarse location is always asked with it; only the
         * permissions the engine asked for decide the answer.
         */
        val permissionsToRequest: List<String>
            get() =
                if (Manifest.permission.ACCESS_FINE_LOCATION in permissions) {
                    (permissions + Manifest.permission.ACCESS_COARSE_LOCATION).distinct()
                } else {
                    permissions
                }
    }

    /**
     * A site asks for [kinds] (usually one; camera and microphone together for a call).
     * [host] is the site the user sees in the address bar; [thirdPartyHost] the embedded
     * site asking for its cookies, for [SitePermissionKind.StorageAccess].
     *
     * Allowing is remembered for the site by the engine in a regular tab. In a private tab it
     * lasts only until the private session ends, and is never written to disk. Denying is not
     * remembered, so the site may ask again on a later visit. Either can be made to last, or taken
     * back, in the site's settings ([SitePermissions], [CapturePolicy]).
     */
    class ContentPermission(
        val host: String,
        val kinds: Set<SitePermissionKind>,
        val isPrivate: Boolean,
        val thirdPartyHost: String? = null,
        private val onResult: (allowed: Boolean) -> Unit,
        onDismiss: () -> Unit = { onResult(false) },
    ) : EnginePermissionRequest(onDismiss) {
        fun answer(allowed: Boolean) = complete { onResult(allowed) }
    }
}

/** What a site can ask to use. */
enum class SitePermissionKind {
    Location,
    Notifications,
    Camera,
    Microphone,

    /** Keep its stored data when the device runs low on space. */
    PersistentStorage,

    /** Play DRM-protected media (Widevine). */
    ProtectedMedia,

    /** Play media with sound before the user interacts with the page. */
    Autoplay,

    /** An embedded site asks to use its cookies here (the Storage Access API). */
    StorageAccess,

    /** Reach devices and services on the local network. */
    LocalNetwork,

    /** Reach apps and services on this device. */
    LocalDevice,
}

/**
 * Whether [permission] is covered by what [holds] says is granted: precise location is
 * covered by approximate location, every other permission only by itself.
 */
internal fun satisfiedBy(
    permission: String,
    holds: (String) -> Boolean,
): Boolean =
    holds(permission) ||
        (permission == Manifest.permission.ACCESS_FINE_LOCATION && holds(Manifest.permission.ACCESS_COARSE_LOCATION))
