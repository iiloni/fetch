package org.iloni.fetch.core.engine.testing

import org.iloni.fetch.core.engine.SitePermission
import org.iloni.fetch.core.engine.SitePermissionChoice
import org.iloni.fetch.core.engine.SitePermissions

/** [SitePermissions] in memory. A test plays sites asking, and the user answering, by filling [stored]. */
class FakeSitePermissions : SitePermissions {
    val stored = mutableListOf<SitePermission>()

    /** Thrown by every read, like an engine that cannot start. */
    var readFailure: Exception? = null

    override suspend fun all(): List<SitePermission> {
        readFailure?.let { throw it }
        return stored.filter { it.choice != SitePermissionChoice.Ask }
    }

    override suspend fun of(
        url: String,
        isPrivate: Boolean,
    ): List<SitePermission> {
        readFailure?.let { throw it }
        return stored.filter { it.url.trimEnd('/') == url.trimEnd('/') && it.isPrivate == isPrivate }
    }

    override suspend fun set(
        permission: SitePermission,
        choice: SitePermissionChoice,
    ) {
        val index = stored.indexOfFirst { it.copy(choice = permission.choice) == permission }
        if (index >= 0) stored[index] = permission.copy(choice = choice)
    }
}
