package org.iloni.fetch.core.engine.gecko

import android.net.Uri
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.core.engine.webSiteOf

/**
 * The user signing in at one site for another ("Continue with …"), in the pages of one session. Its addresses are no
 * links to an app, even where one owns them: the app could not answer the page that asked, whose session, cookies and
 * window are here. It is over once the user goes on from a site it was for.
 */
internal data class SignIn(
    /** The sites it is for: the one that asked, and the one that is to be told. */
    val sites: Set<String>,
    /** Whether it has come back to one of them, where further redirects may still be a part of it. */
    val hasReturned: Boolean = false,
)

/** The sign-in under way once a session follows [request], or null when there is none. */
internal fun SignIn?.following(request: LinkRequest): SignIn? {
    if (LinkKind.of(request.uri) != LinkKind.Web) return this
    val from = request.triggerUri?.let(::webSiteOf)
    val current =
        this?.takeUnless {
            request.isDirectNavigation || (!request.isRedirect && (hasReturned || from in sites))
        }
    val to = webSiteOf(request.uri)
    if (asksToSignIn(request.uri)) {
        val asking = from.takeIf { current == null && it != to }
        return SignIn(current?.sites.orEmpty() + setOfNotNull(asking, returnSiteOf(request.uri)))
    }
    return if (to in current?.sites.orEmpty()) current?.copy(hasReturned = true) else current
}

/**
 * Whether [url] is a site's request to another to sign the user in, by what the standards have it carry: OAuth 2 and
 * OpenID Connect, OAuth 1, OpenID 2 and SAML.
 */
internal fun asksToSignIn(url: String): Boolean {
    val names =
        Uri
            .parse(url)
            .takeIf { it.isHierarchical }
            ?.queryParameterNames
            .orEmpty()
    return ("client_id" in names && names.any { it in OAUTH_REQUEST }) || names.any { it in OTHER_REQUESTS }
}

/** Where the answer goes, if the request says so. */
private fun returnSiteOf(url: String): String? {
    val uri = Uri.parse(url)
    return RETURN_ADDRESSES.firstNotNullOfOrNull { uri.getQueryParameter(it) }?.let(::webSiteOf)
}

private val OAUTH_REQUEST = setOf("redirect_uri", "response_type", "request_uri")
private val OTHER_REQUESTS = setOf("oauth_token", "openid.return_to", "SAMLRequest")
private val RETURN_ADDRESSES = listOf("redirect_uri", "openid.return_to")
