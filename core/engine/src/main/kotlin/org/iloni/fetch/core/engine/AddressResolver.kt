package org.iloni.fetch.core.engine

import java.net.URLEncoder

/**
 * Turns what was typed into the address bar into something the engine can load: a URL
 * as typed, a host given a scheme, or a search. Pure, so it is tested without the engine.
 *
 * A bare dotted name is a host when its suffix is one ([PublicSuffixes]), so `nodejs.org` loads
 * and `node.js` searches. File extensions that are also top-level domains (`README.md`,
 * `main.py`, `lib.rs`) load. A port or a trailing slash says "address" whatever the suffix.
 */
object AddressResolver {
    /**
     * Schemes passed to the engine as typed. Others become searches: `javascript:` above all,
     * and `data:` and `file:`, which could dress a local page up as any site.
     */
    private val passThroughSchemes = setOf("http", "https", "about", "view-source", "moz-extension")

    private val webUrl = Regex("^https?://\\S", RegexOption.IGNORE_CASE)

    private val schemePrefix = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):")
    private val hostPort = Regex("^[^\\s/:?#]+:\\d{1,5}([/?#].*)?$")

    // Labels may be internationalized (münchen.de), with combining marks (.भारत); Gecko converts
    // them to punycode.
    private val domain =
        Regex(
            "^((?:[\\p{L}\\p{N}](?:[\\p{L}\\p{M}\\p{N}-]{0,61}[\\p{L}\\p{M}\\p{N}])?\\.)+" +
                "\\p{L}[\\p{L}\\p{M}\\p{N}-]{1,62}\\.?)(:\\d{1,5})?(/[^?#]*)?(?:[?#].*)?$",
        )
    private val ipv4 = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}(?::\\d{1,5})?(?:[/?#].*)?$")
    private val localhost = Regex("^localhost(?::\\d{1,5})?(?:[/?#].*)?$", RegexOption.IGNORE_CASE)

    private val whitespace = Regex("\\s+")
    private const val MAX_QUERY = 1_000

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
        if (text.any(Char::isWhitespace)) {
            // A pasted web URL with spaces in its path is still that URL.
            return if (webUrl.containsMatchIn(text)) text.replace(Regex("\\s"), "%20") else search(text, searchTemplate)
        }

        when {
            localhost.matches(text) || ipv4.matches(text) -> return "http://$text"

            isDomain(text) -> return "https://$text"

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

    /**
     * The search for [text] on [searchTemplate], even where it reads like an address; null when blank.
     * Text from a page comes with its line breaks and without a limit, so it is put on one line and cut to
     * what a search engine takes.
     */
    fun searchFor(
        text: String,
        searchTemplate: String,
    ): String? {
        val query = text.trim().replace(whitespace, " ")
        if (query.isEmpty()) return null
        // Not in the middle of an emoji.
        return search(
            query.take(MAX_QUERY).let { if (it.last().isHighSurrogate()) it.dropLast(1) else it },
            searchTemplate,
        )
    }

    private fun isDomain(text: String): Boolean {
        val (host, port, path) = domain.matchEntire(text)?.destructured ?: return false
        return port.isNotEmpty() || path.endsWith('/') || PublicSuffixes.isKnownHost(host)
    }

    private fun search(
        query: String,
        template: String,
    ): String = template.replace("%s", URLEncoder.encode(query, "UTF-8"))
}
