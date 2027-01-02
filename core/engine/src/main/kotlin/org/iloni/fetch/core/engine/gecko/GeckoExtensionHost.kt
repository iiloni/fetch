package org.iloni.fetch.core.engine.gecko

import android.net.Uri
import kotlinx.coroutines.suspendCancellableCoroutine
import org.iloni.fetch.core.engine.extensions.ExtensionHost
import org.iloni.fetch.core.engine.extensions.InstallPostponedException
import org.iloni.fetch.core.engine.extensions.InstalledExtension
import org.iloni.fetch.core.engine.extensions.UBlockOrigin
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * [ExtensionHost] on GeckoView's [WebExtensionController]. It also becomes the controller's
 * prompt delegate: uBlock Origin is Fetch's built-in ad blocker, so its own install passes
 * the permission prompt silently (private tabs included), and every other prompt is denied,
 * since v1 installs no other add-on (spec: Not in v1). Call it on the main thread.
 */
internal class GeckoExtensionHost(
    private val controller: WebExtensionController,
    /** Told of uBlock Origin whenever the engine has a new object for it. */
    private val onAdBlocker: (WebExtension) -> Unit = {},
) : ExtensionHost {
    private val known = mutableMapOf<String, WebExtension>()

    /** Whether an install this host started is in progress, so its prompt is expected. */
    private var installing = false

    init {
        controller.promptDelegate = PromptDelegate()
    }

    override suspend fun list(): List<InstalledExtension> =
        controller
            .list()
            .await()
            .orEmpty()
            .map(::remember)

    override suspend fun install(xpi: File): InstalledExtension {
        installing = true
        try {
            return remember(controller.install(Uri.fromFile(xpi).toString()).await().orFail("install"))
        } catch (error: WebExtension.InstallException) {
            throw installFailure(error)
        } finally {
            installing = false
        }
    }

    override suspend fun enable(id: String): InstalledExtension =
        remember(controller.enable(extension(id), WebExtensionController.EnableSource.APP).await().orFail("enable"))

    override suspend fun setAllowedInPrivateBrowsing(
        id: String,
        allowed: Boolean,
    ): InstalledExtension =
        remember(controller.setAllowedInPrivateBrowsing(extension(id), allowed).await().orFail("setAllowedInPrivate"))

    private fun WebExtension?.orFail(call: String): WebExtension = this ?: error("$call returned no add-on")

    private fun extension(id: String): WebExtension = known[id] ?: error("Add-on $id is not known to the controller")

    private fun remember(extension: WebExtension): InstalledExtension {
        known[extension.id] = extension
        if (extension.id == UBlockOrigin.ID) onAdBlocker(extension)
        return InstalledExtension(
            id = extension.id,
            version = extension.metaData.version,
            enabled = extension.metaData.enabled,
            allowedInPrivateBrowsing = extension.metaData.allowedInPrivateBrowsing,
        )
    }

    private inner class PromptDelegate : WebExtensionController.PromptDelegate {
        override fun onInstallPromptRequest(
            extension: WebExtension,
            permissions: Array<String>,
            origins: Array<String>,
            dataCollectionPermissions: Array<String>,
        ): GeckoResult<WebExtension.PermissionPromptResponse> {
            val allow = allowsExtensionPrompt(extension.id, installing)
            return GeckoResult.fromValue(
                WebExtension.PermissionPromptResponse(
                    // isPermissionsGranted
                    allow,
                    // isPrivateModeGranted: private tabs get ad blocking too.
                    allow,
                    // isTechnicalAndInteractionDataGranted: Fetch sends no data anywhere.
                    false,
                ),
            )
        }

        override fun onUpdatePrompt(
            extension: WebExtension,
            newPermissions: Array<String>,
            newOrigins: Array<String>,
            newDataCollectionPermissions: Array<String>,
        ): GeckoResult<AllowOrDeny> = allowOrDeny(allowsExtensionPrompt(extension.id, installing))

        override fun onOptionalPrompt(
            extension: WebExtension,
            permissions: Array<String>,
            origins: Array<String>,
            dataCollectionPermissions: Array<String>,
        ): GeckoResult<AllowOrDeny> = allowOrDeny(extension.id == UBlockOrigin.ID)

        private fun allowOrDeny(allow: Boolean): GeckoResult<AllowOrDeny> =
            if (allow) GeckoResult.allow() else GeckoResult.deny()
    }
}

/** [error] as [ExtensionHost.install] reports it: a postponed install is no failure. */
internal fun installFailure(error: WebExtension.InstallException): Exception =
    if (error.code == WebExtension.InstallException.ErrorCodes.ERROR_POSTPONED) {
        InstallPostponedException(error)
    } else {
        error
    }

/**
 * Whether an install or update prompt for [extensionId] passes: only uBlock Origin, and only
 * during an install Fetch itself started. A page can never get another add-on installed.
 */
internal fun allowsExtensionPrompt(
    extensionId: String?,
    installInProgress: Boolean,
): Boolean = installInProgress && extensionId == UBlockOrigin.ID

/**
 * Waits for a [GeckoResult] on its own looper thread. GeckoView may complete it with null.
 * A failure arrives as an [Exception] ([geckoFailure]), so callers' `catch (Exception)` holds.
 */
internal suspend fun <T> GeckoResult<T>.await(onUnclaimed: (T) -> Unit = {}): T? =
    suspendCancellableCoroutine { continuation ->
        accept(
            { value -> continuation.resume(value) { _, unclaimed, _ -> unclaimed?.let(onUnclaimed) } },
            { error -> continuation.resumeWithException(geckoFailure(error)) },
        )
    }

/**
 * GeckoView fails some results with a bare [Throwable] (a screenshot of a view with no size
 * fails with `Throwable("Failed to create bitmap")`), which slips past `catch (Exception)` and
 * crashed the app. Wrapped in an exception; an [Error] stays as it is.
 */
internal fun geckoFailure(error: Throwable?): Throwable =
    when (error) {
        null -> IllegalStateException("GeckoResult failed")
        is Exception, is Error -> error
        else -> IllegalStateException(error.message, error)
    }
