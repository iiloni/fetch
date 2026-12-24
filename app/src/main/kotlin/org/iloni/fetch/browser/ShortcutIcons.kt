package org.iloni.fetch.browser

import org.iloni.fetch.core.data.sites.siteOrigin

/**
 * The origins whose icon may stand for a shortcut to [url], best first.
 *
 * Icons are kept under the origin a page ended up on, while a shortcut has the address as it was
 * typed. Most sites send that on to `https`, to or from `www.`, or to `m.` on a phone, so those
 * names of the same host count too. Anywhere else a redirect may lead (a short link, a sign-in
 * page) does not: its icon could be another site's, and the shortcut keeps its letter.
 *
 * An `https` shortcut never takes the icon of an `http` page, which anyone on the network could
 * have sent, and an address with a port of its own is a site by itself.
 */
internal fun shortcutIconOrigins(url: String): List<String> {
    val origin = siteOrigin(url) ?: return emptyList()
    val scheme = origin.substringBefore("://")
    val host = origin.substringAfter("://")
    if (scheme != "http" && scheme != "https") return emptyList()
    if (':' in host) return listOf(origin)
    val bare = host.removePrefix(WWW).takeIf { '.' in it } ?: host
    return listOf(origin, "https://$host", "https://$bare", "https://$WWW$bare", "https://$MOBILE$bare").distinct()
}

private const val WWW = "www."
private const val MOBILE = "m."
