package org.iloni.fetch.browser

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.iloni.fetch.core.data.sites.SiteOverride
import org.iloni.fetch.core.data.sites.siteOrigin
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.CapturePermissions
import org.iloni.fetch.core.engine.SitePermission
import org.iloni.fetch.core.engine.SitePermissionChoice
import org.iloni.fetch.core.engine.SitePermissionKind

/** What Fetch and its engine remember about one site, in regular or in private browsing. */
data class SiteInfo(
    /** The site's [siteOrigin]. */
    val origin: String,
    val isPrivate: Boolean = false,
    /** Desktop (true) or mobile (false) pages, or null to follow the screen. */
    val desktop: Boolean? = null,
    /** Darkened pages (true) or never (false), or null to follow the Dark web pages setting. */
    val dark: Boolean? = null,
    /** The camera, the microphone, then whatever else the site has asked for. */
    val permissions: List<SitePermission> = emptyList(),
    /** What a reset leaves [desktop] at: in private browsing, the regular choice. */
    val inheritedDesktop: Boolean? = null,
    /** What a reset leaves [dark] at. */
    val inheritedDark: Boolean? = null,
) {
    /** The permissions the site need not ask for, or may not have. */
    val answeredPermissions: List<SitePermission> get() = permissions.filter { it.choice != SitePermissionChoice.Ask }

    /** Whether there is anything to reset. */
    val hasChoices: Boolean
        get() = desktop != inheritedDesktop || dark != inheritedDark || answeredPermissions.isNotEmpty()

    companion object {
        /** By host, whatever its scheme or `www.`. */
        val byName: Comparator<SiteInfo> =
            compareBy({ it.origin.substringAfter("://").removePrefix("www.") }, { it.origin })
    }
}

/**
 * Every site's settings in one place, for the site sheet and Settings: the layout, dark pages,
 * camera and microphone choices Fetch keeps, and the permissions the engine keeps
 * ([org.iloni.fetch.core.engine.SitePermissions]). Reading the engine's starts it.
 *
 * Private browsing's are apart and stay in memory: a private tab starts from the regular layout and
 * dark page choices, but no permission carries over, in either direction.
 *
 * [BrowserController] owns the one instance; main thread only.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SiteSettings internal constructor(
    private val engine: BrowserEngine,
    private val desktop: SiteChoices,
    private val dark: SiteChoices,
    private val camera: SiteChoices,
    private val microphone: SiteChoices,
    private val scope: CoroutineScope,
    /**
     * Applies a changed layout choice, null for none; the page on screen reloads in it if it
     * is of the site given.
     */
    private val onDesktopChanged: (reload: SiteInfo?, choice: Boolean?) -> Unit,
    private val onError: (String, Throwable) -> Unit,
) {
    private val choices = listOf(desktop, dark, camera, microphone)

    /** Counts up with each change to the engine's permissions, which it does not report itself. */
    private val permissionChanges = MutableStateFlow(0)

    /** Keeps changes to the engine's permissions in the order they were made. */
    private val permissionWrites = Mutex()

    init {
        engine.setCapturePolicy { url, isPrivate ->
            val origin = siteOrigin(url)
            CapturePermissions(
                camera = camera.of(origin, isPrivate).asPermission(),
                microphone = microphone.of(origin, isPrivate).asPermission(),
            )
        }
    }

    /** One site's settings, whether or not it has any, following each change. */
    fun site(
        origin: String,
        isPrivate: Boolean,
    ): Flow<SiteInfo> =
        combine(
            combine(choices.map { it.sites }) {},
            permissionChanges.mapLatest { read { engine.sitePermissions.of(origin, isPrivate) } },
        ) { _, permissions -> infoOf(origin, isPrivate, permissions) }

    /** Every site with settings in regular browsing, by name. Private browsing's are never listed. */
    fun sites(): Flow<List<SiteInfo>> =
        combine(
            combine(choices.map { it.sites }) {},
            permissionChanges.mapLatest { read { engine.sitePermissions.all() } },
        ) { _, permissions ->
            val byOrigin = permissions.filterNot { it.isPrivate }.groupBy { siteOrigin(it.url) }
            val origins = choices.flatMap { it.sites.value.regular.keys } + byOrigin.keys.filterNotNull()
            origins
                .distinct()
                .map { infoOf(it, isPrivate = false, byOrigin[it].orEmpty()) }
                .sortedWith(SiteInfo.byName)
        }

    /**
     * Desktop or mobile pages for the site from its next navigation; null follows the screen. With
     * [reloadPage] the site's page on screen, if it is in the other layout, reloads at once.
     */
    fun setDesktop(
        site: SiteInfo,
        choice: Boolean?,
        reloadPage: Boolean = false,
    ) {
        desktop.set(site.origin, site.isPrivate, choice)
        onDesktopChanged(site.takeIf { reloadPage }, choice)
    }

    /** Darkens the site's pages or never does, at once; null follows the setting. */
    fun setDark(
        site: SiteInfo,
        choice: Boolean?,
    ) = dark.set(site.origin, site.isPrivate, choice)

    fun setPermission(
        site: SiteInfo,
        permission: SitePermission,
        choice: SitePermissionChoice,
    ) {
        when (permission.kind) {
            SitePermissionKind.Camera -> camera.set(site.origin, site.isPrivate, choice.asChoice())
            SitePermissionKind.Microphone -> microphone.set(site.origin, site.isPrivate, choice.asChoice())
            else -> changePermissions { engine.sitePermissions.set(permission, choice) }
        }
    }

    /** Forgets everything chosen for the site; in private browsing, only what was chosen there. */
    fun reset(
        site: SiteInfo,
        reloadPage: Boolean = false,
    ) {
        choices.forEach { it.reset(site.origin, site.isPrivate) }
        onDesktopChanged(site.takeIf { reloadPage }, null)
        changePermissions {
            // Read again: the sheet may have shown them a while ago.
            ask(engine.sitePermissions.of(site.origin, site.isPrivate))
        }
    }

    /** Forgets every site's settings in regular browsing. */
    fun resetAll() {
        choices.forEach { kind ->
            kind.sites.value.regular.keys
                .forEach { kind.reset(it, isPrivate = false) }
        }
        onDesktopChanged(null, null)
        changePermissions { ask(engine.sitePermissions.all().filterNot { it.isPrivate }) }
    }

    private suspend fun ask(permissions: List<SitePermission>) =
        permissions
            .filter { it.choice != SitePermissionChoice.Ask }
            .forEach { engine.sitePermissions.set(it, SitePermissionChoice.Ask) }

    private fun changePermissions(change: suspend () -> Unit) {
        scope.launch {
            permissionWrites.withLock {
                try {
                    change()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError("Could not change the site's permissions", e)
                }
            }
            permissionChanges.update { it + 1 }
        }
    }

    /** The engine's permissions, or none when it cannot tell: Fetch's own choices still show. */
    private suspend fun read(permissions: suspend () -> List<SitePermission>): List<SitePermission> =
        try {
            permissions()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError("Could not read the site's permissions", e)
            emptyList()
        }

    private fun infoOf(
        origin: String,
        isPrivate: Boolean,
        permissions: List<SitePermission>,
    ): SiteInfo {
        fun capture(
            kind: SitePermissionKind,
            choices: SiteChoices,
        ) = SitePermission(origin, kind, choices.of(origin, isPrivate).asPermission(), isPrivate)
        return SiteInfo(
            origin = origin,
            isPrivate = isPrivate,
            desktop = desktop.of(origin, isPrivate),
            dark = dark.of(origin, isPrivate),
            permissions =
                listOf(capture(SitePermissionKind.Camera, camera), capture(SitePermissionKind.Microphone, microphone)) +
                    permissions.sortedWith(compareBy({ it.kind }, { it.thirdPartyUrl })),
            inheritedDesktop = desktop.inherited(origin, isPrivate),
            inheritedDark = dark.inherited(origin, isPrivate),
        )
    }
}

/** The sites whose [choice] is made, by origin. */
internal fun List<SiteOverride>.choices(choice: (SiteOverride) -> Boolean?): Map<String, Boolean> =
    mapNotNull { row -> choice(row)?.let { row.origin to it } }.toMap()

private fun Boolean?.asPermission(): SitePermissionChoice =
    when (this) {
        null -> SitePermissionChoice.Ask
        true -> SitePermissionChoice.Allow
        false -> SitePermissionChoice.Block
    }

private fun SitePermissionChoice.asChoice(): Boolean? =
    when (this) {
        SitePermissionChoice.Ask -> null
        SitePermissionChoice.Allow -> true
        SitePermissionChoice.Block -> false
    }
