package org.iloni.fetch.core.engine.gecko

import android.util.Log
import kotlinx.coroutines.CancellationException
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.core.engine.SitePermission
import org.iloni.fetch.core.engine.SitePermissionChoice
import org.iloni.fetch.core.engine.SitePermissionKind
import org.iloni.fetch.core.engine.SitePermissions
import org.iloni.fetch.core.engine.webSiteOf
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.StorageController

/** One row of Gecko's permission manager. */
internal data class StoredPermission(
    val uri: String,
    val permission: Int,
    val value: Int,
    val privateMode: Boolean = false,
    val thirdPartyOrigin: String? = null,
    /** GeckoView's own object, which holds the site's identity it writes back with. */
    val source: ContentPermission? = null,
)

/** Gecko's permission manager, as GeckoView's [StorageController] opens it. */
internal interface PermissionStore {
    suspend fun all(): List<StoredPermission>

    suspend fun of(
        uri: String,
        privateMode: Boolean,
    ): List<StoredPermission>

    fun set(
        row: StoredPermission,
        value: Int,
    )

    /** Forgets every permission of [host] and its subdomains, and those naming it as a third party. */
    suspend fun clearHost(host: String)
}

internal class GeckoPermissionStore(
    private val controller: () -> StorageController,
) : PermissionStore {
    override suspend fun all(): List<StoredPermission> =
        controller()
            .allPermissions
            .await()
            .orEmpty()
            .map(::stored)

    override suspend fun of(
        uri: String,
        privateMode: Boolean,
    ): List<StoredPermission> =
        controller()
            .getPermissions(uri, privateMode)
            .await()
            .orEmpty()
            .map(::stored)

    // For a private site GeckoView keeps the new value for the private session alone.
    override fun set(
        row: StoredPermission,
        value: Int,
    ) = controller().setPermission(checkNotNull(row.source) { "Not a permission of the engine's" }, value)

    override suspend fun clearHost(host: String) {
        controller().clearDataFromHost(host, StorageController.ClearFlags.PERMISSIONS).await()
    }

    private fun stored(permission: ContentPermission) =
        StoredPermission(
            uri = permission.uri,
            permission = permission.permission,
            value = permission.value,
            privateMode = permission.privateMode,
            thirdPartyOrigin = permission.thirdPartyOrigin,
            source = permission,
        )
}

/**
 * [SitePermissions] over Gecko's own [PermissionStore], the only place they are kept. Only the
 * kinds Fetch asks about are shown ([contentPermissionPolicy]): Gecko also stores the answers
 * Fetch gives by policy, such as silent autoplay, which no one chose.
 */
internal class GeckoSitePermissions(
    private val store: PermissionStore,
) : SitePermissions {
    override suspend fun all(): List<SitePermission> =
        store.all().toSitePermissions().filter { it.choice != SitePermissionChoice.Ask }

    override suspend fun of(
        url: String,
        isPrivate: Boolean,
    ): List<SitePermission> = store.of(url, isPrivate).toSitePermissions()

    override suspend fun set(
        permission: SitePermission,
        choice: SitePermissionChoice,
    ) {
        val value = choice.toValue()
        val row = rowsOf(permission).firstOrNull() ?: return
        store.set(row, value)
        // Gecko lets some embedded sites use their cookies by itself (a sign-in window the page
        // opened), under a key GeckoView reads but cannot write. Only clearing the host removes it.
        if (permission.kind != SitePermissionKind.StorageAccess || choice == SitePermissionChoice.Allow) return
        if (rowsOf(permission).none { it.value == ContentPermission.VALUE_ALLOW }) return
        val before = store.all()
        store.clearHost(webSiteOf(row.uri) ?: return)
        val kept = store.all().map { it.key }.toSet()
        // What else the host lost comes back, in both kinds of browsing. Allowed cookies are asked for
        // again: Gecko's own passing grants look the same, and would come back for good.
        before
            .filter { it.key !in kept && it.kind != null }
            .filter { it.kind != SitePermissionKind.StorageAccess || it.value == ContentPermission.VALUE_DENY }
            .forEach { store.set(it, it.value) }
        store.set(row, value)
    }

    /** What was answered to [question] before, or [SitePermissionChoice.Ask] when Gecko cannot tell. */
    suspend fun choiceFor(question: PermissionQuestion): SitePermissionChoice =
        try {
            of(question.url, question.isPrivate)
                .filter {
                    it.kind == question.kind && it.choice != SitePermissionChoice.Ask &&
                        // Gecko writes the embedded site with or without its subdomain and private mark.
                        (question.thirdPartyUrl == null || sameHost(it.thirdPartyUrl, question.thirdPartyUrl))
                }
                // The answer closest to the embedded site is the one meant for it.
                .minWithOrNull(
                    compareBy(
                        { -(it.thirdPartyUrl?.let(::permissionHost)?.length ?: 0) },
                        { it.choice != SitePermissionChoice.Block },
                    ),
                )?.choice ?: SitePermissionChoice.Ask
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Could not read a site permission", e)
            SitePermissionChoice.Ask
        }

    private suspend fun rowsOf(permission: SitePermission): List<StoredPermission> =
        store.of(permission.url, permission.isPrivate).filter {
            it.kind == permission.kind &&
                (permission.kind != SitePermissionKind.StorageAccess || it.thirdPartyOrigin == permission.thirdPartyUrl)
        }

    /** One per site, kind and third party; of two rows for the same, the one that allows is in force. */
    private fun List<StoredPermission>.toSitePermissions(): List<SitePermission> =
        mapNotNull { row ->
            val kind = row.kind ?: return@mapNotNull null
            if (LinkKind.of(row.uri) != LinkKind.Web) return@mapNotNull null
            SitePermission(
                url = row.uri,
                kind = kind,
                choice = choiceOf(row.value),
                isPrivate = row.privateMode,
                thirdPartyUrl = row.thirdPartyOrigin.takeIf { kind == SitePermissionKind.StorageAccess },
            )
        }.sortedBy { it.choice != SitePermissionChoice.Allow }
            .distinctBy { it.copy(choice = SitePermissionChoice.Ask) }
}

private const val LOG_TAG = "FetchPermissions"

/** Whether [stored] is [asking] or a site it belongs to. */
private fun sameHost(
    stored: String?,
    asking: String,
): Boolean {
    val site = stored?.let(::permissionHost) ?: return false
    val host = permissionHost(asking) ?: return false
    return host == site || host.endsWith(".$site")
}

/** An origin's host, without the marks Gecko adds after a caret (`^privateBrowsingId=1`). */
private fun permissionHost(origin: String): String? = webSiteOf(origin.substringBefore('^'))

private val StoredPermission.key: StoredPermission get() = copy(value = 0, source = null)

private val StoredPermission.kind: SitePermissionKind?
    get() = (contentPermissionPolicy(permission) as? ContentPolicy.Ask)?.kind

private fun choiceOf(value: Int): SitePermissionChoice =
    when (value) {
        ContentPermission.VALUE_ALLOW -> SitePermissionChoice.Allow
        ContentPermission.VALUE_DENY -> SitePermissionChoice.Block
        else -> SitePermissionChoice.Ask
    }

private fun SitePermissionChoice.toValue(): Int =
    when (this) {
        SitePermissionChoice.Ask -> ContentPermission.VALUE_PROMPT
        SitePermissionChoice.Allow -> ContentPermission.VALUE_ALLOW
        SitePermissionChoice.Block -> ContentPermission.VALUE_DENY
    }
