package org.iloni.fetch.core.engine

/** What happens when a site asks for something it needs permission for. */
enum class SitePermissionChoice {
    /** The user is asked. */
    Ask,

    /** The site gets it without asking. */
    Allow,

    /** The site is refused without asking. */
    Block,
}

/** What one site may do with one [kind] of permission. */
data class SitePermission(
    /** The site's address, as the engine writes it. */
    val url: String,
    val kind: SitePermissionKind,
    val choice: SitePermissionChoice,
    /** Private browsing's: apart from the regular ones, and forgotten with it. */
    val isPrivate: Boolean = false,
    /** The embedded site that may use its cookies here, for [SitePermissionKind.StorageAccess]. */
    val thirdPartyUrl: String? = null,
)

/**
 * The site permissions the engine remembers: everything a site can ask for but the camera and
 * microphone, which it asks about each time ([CapturePolicy]). They are enforced as sites ask: a
 * blocked one is refused without a request, and an allowed one is not asked about. A page that already
 * has what it asked for keeps it until it reloads.
 *
 * Reading them starts the engine if it was not running. Main thread only.
 */
interface SitePermissions {
    /** Every permission some site is allowed or refused, in regular browsing and private. */
    suspend fun all(): List<SitePermission>

    /**
     * What the site at [url] has asked for, answered or not: one it asked for and was not given is
     * [SitePermissionChoice.Ask]. The engine cannot answer for a site that never asked.
     */
    suspend fun of(
        url: String,
        isPrivate: Boolean,
    ): List<SitePermission>

    /** Makes [choice] the answer for [permission], as [all] or [of] returned it. */
    suspend fun set(
        permission: SitePermission,
        choice: SitePermissionChoice,
    )
}

/** What a site may do with the device's camera and microphone. */
data class CapturePermissions(
    val camera: SitePermissionChoice = SitePermissionChoice.Ask,
    val microphone: SitePermissionChoice = SitePermissionChoice.Ask,
)

/**
 * The app's answer for a site's camera and microphone, which the engine never remembers. Asked on
 * the main thread at each request, for the page and, if it differs, the frame that is asking.
 */
fun interface CapturePolicy {
    fun permissionsFor(
        url: String,
        isPrivate: Boolean,
    ): CapturePermissions
}
