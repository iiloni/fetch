package org.iloni.fetch.core.engine

import java.net.URLEncoder

/**
 * Turns what was typed into the address bar into something the engine can load: a URL
 * as typed, a host given a scheme, or a search. Pure, so it is tested without the engine.
 */
object AddressResolver {
    /** Schemes passed to the engine as typed. Others (`javascript:` above all) become searches. */
    private val passThroughSchemes = setOf("http", "https", "about", "view-source", "data", "file", "moz-extension")

    private val schemePrefix = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):")
    private val hostPort = Regex("^[^\\s/:?#]+:\\d{1,5}([/?#].*)?$")
    private val domain =
        Regex(
            "^(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\\.)+[a-zA-Z][a-zA-Z0-9-]{1,62}\\.?(?::\\d{1,5})?(?:[/?#].*)?$",
        )
    private val ipv4 = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}(?::\\d{1,5})?(?:[/?#].*)?$")
    private val localhost = Regex("^localhost(?::\\d{1,5})?(?:[/?#].*)?$", RegexOption.IGNORE_CASE)

    /**
     * @param searchTemplate a search URL with `%s` where the encoded query goes.
     * @return the URL to load, or null for blank input.
     */
    fun resolve(
        input: String,
        searchTemplate: String,
    ): String? {
        require("%s" in searchTemplate) { "searchTemplate must contain %s" }
        val text = input.trim()
        if (text.isEmpty()) return null
        if (text.any(Char::isWhitespace)) return search(text, searchTemplate)

        when {
            localhost.matches(text) || ipv4.matches(text) -> return "http://$text"

            domain.matches(text) -> return "https://$text"

            // A dotless host with a port is a machine on the local network.
            hostPort.matches(text) -> return "http://$text"
        }
        val scheme =
            schemePrefix
                .find(text)
                ?.groupValues
                ?.get(1)
                ?.lowercase()
        return if (scheme != null && scheme in passThroughSchemes) text else search(text, searchTemplate)
    }

    private fun search(
        query: String,
        template: String,
    ): String = template.replace("%s", URLEncoder.encode(query, "UTF-8"))
}
