package org.iloni.fetch.core.engine.gecko

import android.net.Uri
import org.json.JSONObject
import kotlin.math.abs

/** An icon a page declares: a `<link rel="icon">` or an `apple-touch-icon`. */
internal data class DeclaredIcon(
    val url: String,
    val rel: String = "icon",
    /** The `sizes` attribute as written: `32x32`, several of them, `any`, or empty. */
    val sizes: String = "",
    val type: String = "",
    /** The `media` attribute: some sites have an icon for each theme. */
    val media: String = "",
)

/** An address to try for a page's icon. */
internal data class IconChoice(
    val url: String,
    /** Android cannot decode it: Gecko has to draw it first ([SvgIconDrawer]). */
    val isSvg: Boolean = false,
)

/**
 * The icons in a [message] from the favicon helper's content script, or null if it is not one.
 * It comes from the page's own process, so it is only as good as the page: read defensively
 * here, and every address checked by [isLoadableIcon] before anything is fetched.
 */
internal fun declaredIcons(message: Any?): List<DeclaredIcon>? {
    val icons = (message as? JSONObject)?.optJSONArray("icons") ?: return null
    return (0 until minOf(icons.length(), MAX_DECLARED_ICONS)).mapNotNull { index ->
        val icon = icons.optJSONObject(index) ?: return@mapNotNull null
        val url = icon.optString("href")
        val limit = if (isDataUri(url)) MAX_DATA_URI_LENGTH else MAX_URL_LENGTH
        if (url.isEmpty() || url.length > limit) return@mapNotNull null
        DeclaredIcon(
            url = url,
            rel = icon.optString("rel").take(MAX_ATTRIBUTE_LENGTH),
            sizes = icon.optString("sizes").take(MAX_ATTRIBUTE_LENGTH),
            type = icon.optString("type").take(MAX_ATTRIBUTE_LENGTH),
            media = icon.optString("media").take(MAX_ATTRIBUTE_LENGTH),
        )
    }
}

/**
 * Which addresses to try for [pageUrl]'s icon, best first: the few [declared] icons closest to
 * the size Fetch shows, then the site's `/favicon.ico`, as every browser asks for, and only then
 * the SVGs, which take a page of the engine's to draw. Empty for anything but a web page.
 */
internal fun iconChoices(
    pageUrl: String,
    declared: List<DeclaredIcon>,
): List<IconChoice> {
    val page = Uri.parse(pageUrl)
    if (!page.isWeb || page.host.isNullOrEmpty()) return emptyList()
    val fallback = "${page.scheme!!.lowercase()}://${page.encodedAuthority!!.substringAfterLast('@')}/favicon.ico"
    val (svgs, images) =
        declared
            .filter { isLoadableIcon(it.url, pageUrl) }
            // Stable, so among equals the page's last one is tried first, as browsers do.
            .reversed()
            .sortedWith(compareByDescending<DeclaredIcon> { it.tier }.thenBy { abs(it.size - WANTED_SIZE) })
            .distinctBy { it.url }
            .partition { it.isSvg }
    return images
        .take(MAX_DECLARED_TRIES)
        .map { IconChoice(it.url) }
        .plus(IconChoice(fallback))
        // One for a dark theme is often white, and icons stand on a light plate in either theme.
        .plus(svgs.sortedBy { it.isForDark }.take(MAX_DECLARED_TRIES).map { IconChoice(it.url, isSvg = true) })
        // Not by address alone: an SVG may be at `/favicon.ico`.
        .distinct()
}

/**
 * Whether Fetch may fetch [iconUrl] for [pageUrl]. The fetch is the app's, outside the page's
 * own limits, so it keeps the ones that matter: only web addresses and inline images, never an
 * unencrypted icon for an encrypted page, and never an address on this device or its network
 * for a page from anywhere else.
 */
internal fun isLoadableIcon(
    iconUrl: String,
    pageUrl: String,
): Boolean {
    if (isDataUri(iconUrl)) return iconUrl.startsWith("data:image/", ignoreCase = true)
    val icon = Uri.parse(iconUrl)
    val page = Uri.parse(pageUrl)
    val host = icon.host?.lowercase()
    return when {
        !icon.isWeb || host.isNullOrEmpty() -> false
        page.scheme.equals("https", ignoreCase = true) && !icon.scheme.equals("https", ignoreCase = true) -> false
        else -> host == page.host?.lowercase() || !isLocalHost(host)
    }
}

/** Whether [host] names this device or its network, by name or by address. */
internal fun isLocalHost(host: String): Boolean {
    val name = host.lowercase().removeSuffix(".")
    if (':' in name) {
        val address = name.removeSurrounding("[", "]")
        // Loopback, unspecified and IPv4-mapped (`::…`), unique local and link-local.
        return address.startsWith("::") || address.startsWith("fc") || address.startsWith("fd") ||
            LINK_LOCAL_V6.containsMatchIn(address)
    }
    // Gecko hands over a page's addresses in ASCII; a redirect's, which comes as the server wrote
    // it, may use characters Gecko would fold into digits or dots.
    if (name.any { it.code > MAX_ASCII }) return true
    if (LOCAL_SUFFIXES.any { name.endsWith(it) }) return true
    // A name without a dot is looked up on the local network. This also takes in an address
    // written as one number, which Gecko reads as IPv4.
    if ('.' !in name) return true
    val parts = name.split('.')
    if (!parts.all { part -> part.isNotEmpty() && part.first().isDigit() }) return false
    // Only four plain decimal numbers are read as an address. Any other spelling is refused,
    // such as `0177`, which Gecko reads as octal.
    if (parts.any { it.length > 1 && it.startsWith('0') }) return true
    val octets = parts.map { it.toIntOrNull() ?: return true }
    if (octets.size != 4) return true
    val (first, second) = octets
    return when (first) {
        0, 10, 127 -> true
        100 -> second in 64..127
        169 -> second == 254
        172 -> second in 16..31
        192 -> second == 168
        else -> false
    }
}

internal fun isDataUri(url: String): Boolean = url.startsWith("data:", ignoreCase = true)

private val Uri.isWeb: Boolean
    get() = scheme.equals("https", ignoreCase = true) || scheme.equals("http", ignoreCase = true)

private val DeclaredIcon.isSvg: Boolean
    get() =
        type.contains("svg", ignoreCase = true) ||
            url.startsWith("data:image/svg", ignoreCase = true) ||
            url.substringBefore('?').substringBefore('#').endsWith(".svg", ignoreCase = true)

private val DeclaredIcon.isForDark: Boolean get() = DARK_THEME.containsMatchIn(media)

private val DeclaredIcon.isTouchIcon: Boolean get() = rel.contains("apple-touch-icon", ignoreCase = true)

/** The declared size nearest the one wanted, or what such an icon usually is. */
private val DeclaredIcon.size: Int
    get() =
        SIZE
            .findAll(sizes)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .minByOrNull { abs(it - WANTED_SIZE) }
            ?: if (isTouchIcon) TOUCH_ICON_SIZE else PLAIN_ICON_SIZE

/**
 * A site's own icon when it is big enough to be crisp, else its home screen icon (always big,
 * but drawn as a tile), else its small icon.
 */
private val DeclaredIcon.tier: Int
    get() =
        when {
            isTouchIcon -> 1
            size >= CRISP_SIZE -> 2
            else -> 0
        }

private val SIZE = Regex("(\\d{1,4})[xX]\\d{1,4}")
private val DARK_THEME = Regex("prefers-color-scheme\\s*:\\s*dark", RegexOption.IGNORE_CASE)
private val LINK_LOCAL_V6 = Regex("^fe[89ab]")

/** Reserved for, or commonly given to, names on a private network. */
private val LOCAL_SUFFIXES =
    listOf(
        ".localhost",
        ".local",
        ".localdomain",
        ".lan",
        ".home",
        ".home.arpa",
        ".internal",
        ".intranet",
        ".private",
        ".corp",
    )

private const val MAX_ASCII = 127

private const val WANTED_SIZE = 96
private const val CRISP_SIZE = 48
private const val TOUCH_ICON_SIZE = 180
private const val PLAIN_ICON_SIZE = 32

private const val MAX_DECLARED_ICONS = 32
private const val MAX_DECLARED_TRIES = 2
private const val MAX_URL_LENGTH = 4_096
private const val MAX_DATA_URI_LENGTH = 256 * 1_024
private const val MAX_ATTRIBUTE_LENGTH = 256
