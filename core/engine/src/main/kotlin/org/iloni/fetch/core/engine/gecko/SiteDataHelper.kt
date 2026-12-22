package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.core.engine.SiteData
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebExtension
import java.io.IOException

/**
 * Asks Fetch's built-in helper (`assets/extensions/sitedata`) which sites have cookies. GeckoView
 * can clear a site's data but not say which sites have any; the WebExtension `cookies` API can, and
 * `publicSuffix` names the site a host belongs to as GeckoView's clearing sees it.
 *
 * The helper is installed the first time something is asked. It opens a native port, again each
 * time it starts. Methods run on the main thread.
 */
internal class SiteDataHelper(
    private val install: (Connection) -> Unit,
) {
    constructor(runtime: () -> GeckoRuntime) : this(install = { installInto(runtime(), it) })

    /** The helper's side of the port, as it comes and goes. */
    internal interface Connection {
        fun onConnect(send: (JSONObject) -> Unit)

        fun onMessage(message: Any)

        fun onDisconnect()

        fun onFailure(error: Throwable?)
    }

    private var isInstalled = false
    private var port = CompletableDeferred<(JSONObject) -> Unit>()
    private var lastId = 0
    private val waiting = mutableMapOf<Int, CompletableDeferred<List<SiteData>>>()

    private val connection =
        object : Connection {
            override fun onConnect(send: (JSONObject) -> Unit) {
                if (port.isCompleted) port = CompletableDeferred()
                port.complete(send)
            }

            override fun onMessage(message: Any) {
                val reply = message as? JSONObject ?: return
                val asked = waiting.remove(reply.optInt("id")) ?: return
                val sites = reply.optJSONArray("sites")
                if (sites != null) {
                    asked.complete(sites.toSiteData())
                } else {
                    asked.completeExceptionally(IOException("The site data helper failed: ${reply.optString("error")}"))
                }
            }

            override fun onDisconnect() {
                port = CompletableDeferred()
                fail(IOException("The site data helper stopped"))
            }

            override fun onFailure(error: Throwable?) {
                // The next question tries again.
                isInstalled = false
                val failure = IOException("Could not install the site data helper", error)
                port.completeExceptionally(failure)
                port = CompletableDeferred()
            }
        }

    /** The sites of [hosts] and, with [all], every other site with cookies. */
    suspend fun sites(
        hosts: Collection<String>,
        all: Boolean,
    ): List<SiteData> {
        val id = ++lastId
        val answer = CompletableDeferred<List<SiteData>>()
        waiting[id] = answer
        try {
            // A helper whose process Android ended meanwhile never answers.
            return withTimeoutOrNull(TIMEOUT_MS) {
                connect()(
                    JSONObject().put("id", id).put("hosts", JSONArray(hosts.distinct())).put("all", all),
                )
                answer.await()
            } ?: throw IOException("The site data helper did not answer")
        } finally {
            waiting -= id
        }
    }

    private suspend fun connect(): (JSONObject) -> Unit {
        val opening = port
        if (!isInstalled) {
            isInstalled = true
            try {
                install(connection)
            } catch (e: Exception) {
                // Such as an engine that did not start: the next question tries again.
                isInstalled = false
                throw e
            }
        }
        return opening.await()
    }

    private fun fail(error: Exception) {
        val asked = waiting.values.toList()
        waiting.clear()
        asked.forEach { it.completeExceptionally(error) }
    }

    internal companion object {
        const val ID = "sitedata@fetch.iloni.org"
        const val LOCATION = "resource://android/assets/extensions/sitedata/"
        const val NATIVE_APP = "org.iloni.fetch.sitedata"
        const val TIMEOUT_MS = 10_000L

        private fun installInto(
            runtime: GeckoRuntime,
            connection: Connection,
        ) {
            var current: WebExtension.Port? = null
            val delegate =
                object : WebExtension.MessageDelegate {
                    override fun onConnect(port: WebExtension.Port) {
                        current = port
                        port.setDelegate(
                            object : WebExtension.PortDelegate {
                                override fun onPortMessage(
                                    message: Any,
                                    port: WebExtension.Port,
                                ) = connection.onMessage(message)

                                override fun onDisconnect(port: WebExtension.Port) {
                                    // A helper that started again may already have opened the next one.
                                    if (port === current) connection.onDisconnect()
                                }
                            },
                        )
                        connection.onConnect(port::postMessage)
                    }
                }
            runtime.webExtensionController.ensureBuiltIn(LOCATION, ID).accept(
                { installed -> installed?.setMessageDelegate(delegate, NATIVE_APP) ?: connection.onFailure(null) },
                { error -> connection.onFailure(error) },
            )
        }
    }
}

private fun JSONArray.toSiteData(): List<SiteData> =
    (0 until length()).mapNotNull { index ->
        val row = optJSONObject(index) ?: return@mapNotNull null
        val site = row.optString("site").ifEmpty { return@mapNotNull null }
        SiteData(site, row.optInt("cookies"))
    }
