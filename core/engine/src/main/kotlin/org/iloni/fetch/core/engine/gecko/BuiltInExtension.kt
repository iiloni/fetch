package org.iloni.fetch.core.engine.gecko

import android.util.Log
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

/** One of Fetch's built-in extensions that is only there while it is needed, as far as its helper has to know. */
internal interface OptionalExtension {
    /** Looks for one that an earlier run of the app has left installed. */
    fun find(onDone: (isInstalled: Boolean) -> Unit)

    fun install(onDone: (isInstalled: Boolean) -> Unit)

    fun uninstall(onDone: () -> Unit)

    /** Has [delegate] hear from the pages [session] shows, while the extension is installed. */
    fun listen(
        session: GeckoSession,
        delegate: WebExtension.MessageDelegate?,
    )
}

/** The one with this [id], packaged at [location], whose pages speak to [nativeApp]. */
internal class BuiltInExtension(
    private val runtime: GeckoRuntime,
    private val id: String,
    private val location: String,
    private val nativeApp: String,
    private val logTag: String,
) : OptionalExtension {
    private var installed: WebExtension? = null

    override fun find(onDone: (Boolean) -> Unit) {
        runtime.webExtensionController.list().accept(
            { extensions ->
                installed = extensions?.firstOrNull { it.id == id }
                onDone(installed != null)
            },
            { error ->
                Log.w(logTag, "Could not look for $id", error)
                onDone(false)
            },
        )
    }

    override fun install(onDone: (Boolean) -> Unit) {
        runtime.webExtensionController.ensureBuiltIn(location, id).accept(
            { extension ->
                installed = extension
                onDone(extension != null)
            },
            { error ->
                Log.w(logTag, "Could not install $id", error)
                onDone(false)
            },
        )
    }

    override fun uninstall(onDone: () -> Unit) {
        val extension = installed ?: return onDone()
        installed = null
        runtime.webExtensionController.uninstall(extension).accept(
            { onDone() },
            { error ->
                // It stays idle: nothing answers its pages any more.
                Log.w(logTag, "Could not remove $id", error)
                onDone()
            },
        )
    }

    override fun listen(
        session: GeckoSession,
        delegate: WebExtension.MessageDelegate?,
    ) {
        installed?.let { session.webExtensionController.setMessageDelegate(it, delegate, nativeApp) }
    }
}
