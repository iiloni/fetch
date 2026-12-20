package org.iloni.fetch.core.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.net.Uri
import android.os.Build
import android.util.Log
import java.net.URISyntaxException

/** Who can open an address a page navigates to. */
enum class LinkKind {
    /** `http` and `https`: the web. Loads in the tab unless an app verified the domain. */
    Web,

    /**
     * Addresses the engine resolves itself (`about:`, `data:`, `blob:`, `javascript:`,
     * `file:`, `content:` and Gecko's internal schemes). Never handed to another app.
     */
    Engine,

    /** Every other scheme (`mailto:`, `tel:`, `intent:`, `market:`, an app's own): apps only. */
    External,
    ;

    companion object {
        fun of(uri: String): LinkKind {
            val scheme = schemeOf(uri) ?: return Engine
            return when (scheme) {
                "http", "https" -> Web
                in ENGINE_SCHEMES -> Engine
                else -> External
            }
        }

        private val ENGINE_SCHEMES =
            setOf(
                "about",
                "blob",
                "chrome",
                "content",
                "data",
                "file",
                "jar",
                "javascript",
                "moz-extension",
                "moz-icon",
                "resource",
                "view-source",
                "ws",
                "wss",
            )
    }
}

/**
 * Finds the app a link the user followed opens in, when it should leave the browser (spec:
 * Links open where Android sends them). Called on the main thread for each such link.
 */
interface ExternalApps {
    /**
     * For an `http(s)` [url]: the native app or installed web app whose claim to the domain
     * Android honors (verified, or chosen by the user), so the system would open the link
     * there from any browser. Null when only browsers handle it: it loads in the tab.
     */
    fun forWebLink(url: String): ExternalLink?

    /**
     * For a [LinkKind.External] [uri]: the intent to start, made safe to start from a page.
     * Null when the link must open nothing (a malformed `intent:`, or one aimed at Fetch).
     * Whether an app accepts it is only known when it is started.
     */
    fun forExternalLink(uri: String): ExternalLink?

    /** Hands nothing to other apps. */
    object None : ExternalApps {
        override fun forWebLink(url: String): ExternalLink? = null

        override fun forExternalLink(uri: String): ExternalLink? = null
    }
}

/** Whether Android sends a host's links to an app. */
fun interface DomainApproval {
    fun approves(
        packageName: String,
        host: String,
    ): Boolean
}

/**
 * [ExternalApps] from the package manager. Web links go to an app only when the system's
 * domain verification says that app owns the host; browsers, and Fetch itself, never count.
 * Every intent asks for a non-browser target ([Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER]), so
 * a handoff can never reopen Fetch or another browser.
 */
class AndroidExternalApps(
    context: Context,
    private val domainApproval: DomainApproval = SystemDomainApproval(context),
) : ExternalApps {
    private val packageManager = context.packageManager
    private val ownPackage = context.packageName

    override fun forWebLink(url: String): ExternalLink? {
        if (LinkKind.of(url) != LinkKind.Web) return null
        return try {
            resolveWebLink(url)
        } catch (e: RuntimeException) {
            // A package manager failure must never break a page's navigation.
            Log.w(TAG, "Could not look up apps for a link", e)
            null
        }
    }

    private fun resolveWebLink(url: String): ExternalLink? {
        // Intent filters match schemes case-sensitively, and all declare them in lower case.
        val uri = Uri.parse(url).normalizeScheme()
        val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val view = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        val handlers = handlersOf(view)
        if (handlers.isEmpty()) return null
        // Apps that open any address of the scheme are browsers, whatever else they claim.
        val generic = Intent(Intent.ACTION_VIEW, Uri.parse("${uri.scheme}://")).addCategory(Intent.CATEGORY_BROWSABLE)
        val apps =
            appLinkCandidates(handlers, browsers = handlersOf(generic).toSet(), ownPackage = ownPackage)
                .filter { domainApproval.approves(it, host) }
        if (apps.isEmpty()) return null
        // One owner opens directly; several (rare) are the system's to choose between.
        apps.singleOrNull()?.let(view::setPackage)
        return ExternalLink(uri = url, intent = view.leavingTheBrowser(), fallbackUrl = url)
    }

    override fun forExternalLink(uri: String): ExternalLink? {
        if (LinkKind.of(uri) != LinkKind.External) return null
        if (schemeOf(uri) == "intent") return fromIntentUri(uri)
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
        return ExternalLink(uri = uri, intent = intent.leavingTheBrowser(), fallbackUrl = null)
    }

    /**
     * An `intent:` link names its own action, target and extras, so it is cut down to what
     * any page may ask: no explicit component (which could reach Fetch's own activities), no
     * flags of its own (which could grant access to Fetch's files), only activities that
     * accept links from browsers, and never Fetch.
     */
    private fun fromIntentUri(uri: String): ExternalLink? {
        val intent =
            try {
                Intent.parseUri(uri, Intent.URI_INTENT_SCHEME)
            } catch (_: URISyntaxException) {
                return null
            } catch (_: RuntimeException) {
                // A malformed extra (a number that is not one) throws from the parser.
                return null
            }
        val fallback = intent.getStringExtra(EXTRA_BROWSER_FALLBACK_URL)?.takeIf { LinkKind.of(it) == LinkKind.Web }
        val selector = intent.selector
        val targets = listOfNotNull(intent.`package`, intent.component?.packageName, selector?.`package`)
        if (ownPackage in targets) return null
        if (intent.scheme?.lowercase() in REFUSED_DATA_SCHEMES) return null
        val webData = intent.dataString?.takeIf { LinkKind.of(it) == LinkKind.Web }
        intent.component = null
        intent.clipData = null
        intent.removeExtra(EXTRA_BROWSER_FALLBACK_URL)
        selector?.apply {
            component = null
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        return ExternalLink(uri = uri, intent = intent.leavingTheBrowser(), fallbackUrl = fallback ?: webData)
    }

    private fun handlersOf(intent: Intent): List<String> {
        val matches =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }
        return matches.mapNotNull { it.activityInfo?.packageName }.distinct()
    }

    private companion object {
        const val TAG = "ExternalApps"

        /** Chrome's convention: where an `intent:` link goes when no app can open it. */
        const val EXTRA_BROWSER_FALLBACK_URL = "browser_fallback_url"

        /** Local data an `intent:` link must never point another app at. */
        val REFUSED_DATA_SCHEMES = setOf("file", "content")
    }
}

/** Android 12+'s record of which hosts each app may open: verified or chosen by the user. */
class SystemDomainApproval(
    context: Context,
) : DomainApproval {
    private val manager by lazy { context.getSystemService(DomainVerificationManager::class.java) }

    override fun approves(
        packageName: String,
        host: String,
    ): Boolean {
        val state =
            try {
                manager?.getDomainVerificationUserState(packageName)
            } catch (_: PackageManager.NameNotFoundException) {
                null
            } ?: return false
        return state.isLinkHandlingAllowed &&
            state.hostToStateMap.any { (declared, domainState) ->
                domainState != DomainVerificationUserState.DOMAIN_STATE_NONE && hostMatches(declared, host)
            }
    }
}

/**
 * Starting an external link: adds the browsable category and replaces every flag the page
 * may have set, URI permission grants included. No browser can receive it, Fetch included.
 */
private fun Intent.leavingTheBrowser(): Intent =
    apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER
    }

/** The packages that claim a link, less browsers and Fetch itself. */
internal fun appLinkCandidates(
    handlers: List<String>,
    browsers: Set<String>,
    ownPackage: String,
): List<String> = handlers.distinct().filter { it != ownPackage && it !in browsers }

/**
 * Whether a host an app declared ([declared], which may start with `*.`) covers [host], the
 * way Android's intent filters match: `*.example.com` covers subdomains, not `example.com`.
 */
internal fun hostMatches(
    declared: String,
    host: String,
): Boolean {
    val pattern = declared.lowercase()
    val candidate = host.lowercase()
    return if (pattern.startsWith("*.")) {
        val suffix = pattern.substring(1)
        candidate.length > suffix.length && candidate.endsWith(suffix)
    } else {
        pattern == candidate
    }
}

/** The lower-case scheme of [uri], or null when it does not start with a valid one. */
internal fun schemeOf(uri: String): String? {
    val end = uri.indexOf(':')
    if (end <= 0) return null
    val scheme = uri.substring(0, end)
    val valid = scheme[0].isAsciiLetter() && scheme.all { it.isAsciiLetter() || it.isDigit() || it in "+.-" }
    return scheme.lowercase().takeIf { valid }
}

/**
 * The host of an `http(s)` [url], lower-cased, without `www.`, credentials or port; null for
 * anything else. Read by hand, since `java.net.URI` rejects characters Gecko leaves unescaped.
 */
internal fun webSiteOf(url: String): String? {
    if (LinkKind.of(url) != LinkKind.Web) return null
    val authority =
        url
            .substringAfter("://", missingDelimiterValue = "")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('@')
    val host = if (authority.startsWith('[')) authority.substringBefore(']') + "]" else authority.substringBefore(':')
    return host.lowercase().removePrefix("www.").takeIf { it.isNotEmpty() }
}

private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'
