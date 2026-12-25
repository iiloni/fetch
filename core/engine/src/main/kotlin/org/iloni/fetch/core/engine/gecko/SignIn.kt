package org.iloni.fetch.core.engine.gecko

import android.net.Uri
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.core.engine.webSiteOf

/**
 * The user signing in at one site for another ("Continue with …"), in the pages of one session. Its addresses are no
 * links to an app, even where one owns them: the app could not answer the page that asked, whose session, cookies and
 * window are here.
 */
internal data class SignIn(
    /**
     * The sites each request still to be answered is for: the one that asked, and the one to be told. The first is
     * the user's own, and any after it are of sites that sign in elsewhere themselves to answer it. None are
     * left once it is done, but where the answer redirects to is still a part of it.
     */
    val awaiting: List<Set<String>>,
    /** The sites it has led through. A link from any other is one the user found after leaving it. */
    val places: Set<String>,
)

/**
 * The sign-in under way once a session follows [request], or null when there is none. [previous] is the address the
 * session asked for before, which a redirect comes from.
 */
internal fun SignIn?.following(
    request: LinkRequest,
    previous: String? = null,
): SignIn? {
    if (LinkKind.of(request.uri) != LinkKind.Web) return this
    val from = (previous.takeIf { request.isRedirect } ?: request.triggerUri)?.let(::webSiteOf)
    val to = webSiteOf(request.uri) ?: return this
    val current = this?.leftBy(request, from)
    val awaiting = current?.awaiting.orEmpty()
    val places = current?.places.orEmpty() + to
    // First, as the answers of OAuth 1 and OpenID 2 look like their requests.
    val answered = awaiting.indexOfFirst { to in it }
    if (answered >= 0) return SignIn(awaiting.take(answered), places)
    if (asksToSignIn(request.uri)) {
        val sites = setOfNotNull(from, returnSiteOf(request.uri)) - to
        // With nobody to return to, nothing would tell when it is over.
        if (sites.isNotEmpty()) return SignIn(awaiting + listOf(sites), places)
    }
    return current?.copy(places = places)
}

/** What is left of it as the user goes on with [request], from a page of the site [from]. */
private fun SignIn.leftBy(
    request: LinkRequest,
    from: String?,
): SignIn? {
    if (request.isDirectNavigation) return null
    if (request.isRedirect) return this
    // Back at a page that asked, by the answer or without one.
    val left = awaiting.indexOfFirst { from in it }.let { if (it >= 0) awaiting.take(it) else awaiting }
    return takeIf { left.isNotEmpty() && (from == null || from in places) }?.copy(awaiting = left)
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
