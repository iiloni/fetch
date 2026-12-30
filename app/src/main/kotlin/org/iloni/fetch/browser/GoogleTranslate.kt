package org.iloni.fetch.browser

import org.iloni.fetch.core.engine.closestLanguage
import org.iloni.fetch.core.engine.isLocalHost
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * The addresses of Google's site for translated pages, which loads a page itself and shows a copy of it at an address of its
 * own, `https://de-wikipedia-org.translate.goog/…` (ADR 0010). Everything Fetch knows of that site is here, as Google
 * documents only how to read such an address, and may change the rest.
 */
object GoogleTranslate {
    /** What the user is to be told before the address of a page goes to Google. */
    enum class Caution { PrivateTab, LocalAddress }

    /** Google's languages, each as a BCP 47 tag; one is the first of its kind to stand for all (`pt` before `pt-PT`). */
    val languages: List<String> by lazy { CODES.split(' ', '\n').filter { it.isNotEmpty() }.map(::tagOf) }

    /**
     * Where Google translates the page at [pageUrl], or the page that one is Google's copy of, to [language]; null for
     * anything but a web page. Google is not sent a user name and password in the address. The part after the `#` is in no
     * request: the browser hands it on to the copy by itself, as it does with every redirect.
     */
    fun addressFor(
        pageUrl: String,
        language: String,
    ): String? {
        val page = WebAddress.of(originalOf(pageUrl) ?: pageUrl) ?: return null
        val sent = URLEncoder.encode(page.copy(fragment = "").toString(), UTF_8).replace("+", "%20")
        val target = URLEncoder.encode(codeOf(language), UTF_8)
        return "https://$ENTRY_HOST/translate?sl=auto&tl=$target&u=$sent${page.fragment}"
    }

    /** The address of the page that [url] is Google's copy of, or null if it is none. */
    fun originalOf(url: String): String? {
        val address = asked(url) ?: return null
        if (address.host == ENTRY_HOST) {
            // On its way there, or where that failed.
            if (address.path !in ENTRY_PATHS) return null
            val page = address.parameter("u")?.let(WebAddress::of) ?: return null
            return (if (page.fragment.isEmpty()) page.copy(fragment = address.fragment) else page).toString()
        }
        val label = address.host.removeSuffix(COPY_SUFFIX)
        if (label == address.host || '.' in label) return null
        val host = hostOf(label, address) ?: return null
        val port = address.parameter("_x_tr_port")
        if (port != null && port.toIntOrNull() !in 1..MAX_PORT) return null
        return address
            .copy(
                scheme = if (address.parameter("_x_tr_sch") == "http") "http" else "https",
                host = host,
                port = port?.let { ":$it" }.orEmpty(),
                query = address.query.filterNot { it.startsWith(PARAMETERS) },
            ).toString()
    }

    /** Whether [url] is where Google was asked for a copy: a page that stays there has not become one. */
    fun isRequest(url: String): Boolean =
        WebAddress.of(url)?.host.let { it == ENTRY_HOST || it == CHECK_HOST } && originalOf(url) != null

    /** The language that Google's copy at [url] is in, where its address says so. */
    fun languageOf(url: String): String? {
        if (originalOf(url) == null) return null
        val address = asked(url) ?: return null
        val code = address.parameter(if (address.host == ENTRY_HOST) "tl" else "_x_tr_tl") ?: return null
        return closestLanguage(tagOf(code), languages)
    }

    /** What to tell before the page at [url] is translated. A copy of Google's own is nothing new to it. */
    fun cautions(
        url: String,
        isPrivate: Boolean,
    ): Set<Caution> {
        if (originalOf(url) != null) return emptySet()
        val host = WebAddress.of(url)?.host
        return setOfNotNull(
            Caution.LocalAddress.takeIf { host != null && isLocalHost(host) },
            Caution.PrivateTab.takeIf { isPrivate },
        )
    }

    /** [url], or where it leads to once the user has shown Google that they are no robot, which it asks for at times. */
    private fun asked(url: String): WebAddress? {
        val address = WebAddress.of(url) ?: return null
        if (address.host != CHECK_HOST || !address.path.startsWith(CHECK_PATH)) return address
        return address.parameter("continue")?.let(WebAddress::of)
    }

    /**
     * Google's own way back from the first part of a copy's host: a single hyphen was a dot and two were one. `1-` or `0-` in
     * front, where the parameters say so, is a mark, the latter for a name in punycode without its `xn--`. What did not fit
     * is a parameter.
     */
    private fun hostOf(
        label: String,
        copy: WebAddress,
    ): String? {
        val marks = copy.parameter("_x_tr_enc").orEmpty().split(',')
        var rest = copy.parameter("_x_tr_hp").orEmpty() + label
        if ("1" in marks) rest = rest.removePrefix("1-")
        val isPunycode = "0" in marks && rest.startsWith("0-")
        if (isPunycode) rest = rest.removePrefix("0-")
        val host = rest.replace(SINGLE_HYPHEN, ".").replace("--", "-")
        return (if (isPunycode) "xn--$host" else host).takeIf { HOST.matches(it) }
    }

    private fun codeOf(language: String): String = OWN_CODES[language] ?: language

    private fun tagOf(code: String): String = OWN_CODES.entries.firstOrNull { it.value == code }?.key ?: code

    /**
     * A web address in its parts, each as it was written, but for a user name and password, which are left out. Read by hand, as
     * `java.net.URI` refuses characters that Gecko leaves unescaped.
     */
    private data class WebAddress(
        val scheme: String,
        val host: String,
        /** With its colon, or empty. */
        val port: String,
        val path: String,
        val query: List<String>,
        /** With its `#`, or empty. */
        val fragment: String,
    ) {
        fun parameter(name: String): String? =
            query.firstOrNull { it.substringBefore('=') == name }?.substringAfter('=', "")?.let {
                try {
                    URLDecoder.decode(it, UTF_8)
                } catch (_: IllegalArgumentException) {
                    null
                }
            }

        override fun toString(): String =
            "$scheme://$host$port$path" + (if (query.isEmpty()) "" else query.joinToString("&", "?")) + fragment

        companion object {
            fun of(url: String): WebAddress? {
                val match = WEB_ADDRESS.matchEntire(url.trim()) ?: return null
                val (scheme, authority, path, query, fragment) = match.destructured
                val site = authority.substringAfterLast('@')
                val port = PORT.find(site)?.value.orEmpty()
                val host = site.removeSuffix(port).lowercase()
                if (host.isEmpty()) return null
                return WebAddress(
                    scheme = scheme.lowercase(),
                    host = host,
                    port = port,
                    path = path,
                    query = if (query.isEmpty()) emptyList() else query.drop(1).split('&'),
                    fragment = fragment,
                )
            }
        }
    }

    private const val UTF_8 = "UTF-8"
    private const val ENTRY_HOST = "translate.google.com"
    private val ENTRY_PATHS = setOf("/translate", "/website")
    private const val CHECK_HOST = "www.google.com"
    private const val CHECK_PATH = "/sorry/"
    private const val COPY_SUFFIX = ".translate.goog"
    private const val PARAMETERS = "_x_tr_"
    private const val MAX_PORT = 65_535

    private val WEB_ADDRESS =
        Regex(
            "(https?)://([^/?#\\\\]*)([^?#]*)(\\?[^#]*)?(#.*)?",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
    private val PORT = Regex(":\\d*$")
    private val SINGLE_HYPHEN = Regex("(?<!-)-(?!-)")
    private val HOST = Regex("[a-z0-9_-]+(\\.[a-z0-9_-]+)+")

    /** Where Google writes a language in another way than the engine and Android do. */
    private val OWN_CODES =
        mapOf("zh-Hans" to "zh-CN", "zh-Hant" to "zh-TW", "he" to "iw", "jv" to "jw", "fil" to "tl", "nb" to "no")

    /** As translate.google.com lists them (December 2026). */
    private const val CODES =
        """
ab ace ach aa af sq alz am ar hy as av awa ay az ban bal bm bci ba eu btx bts bbc be bem bn bew bho bik bs br bg bua yue ca
ceb ch ce ny zh-CN zh-TW chk cv co crh crh-Latn hr cs da fa dv din doi dov nl dyu dz en eo et ee fo fj tl fi fon fr fr-CA fy
fur ff gaa gl ka de el gn gu ht cnh ha haw iw hil hi hmn hu hrx iba is ig ilo id iu iu-Latn ga it jam ja jw kac kl kn kr pam
kk kha km cgg kg rw ktu trp kv gom ko kri ku ckb ky lo ltg la lv lij li ln lt lmo lg luo lb mk mad mai mak mg ms ms-Arab ml
mt mam gv mi mr mh mwr mfe chm mni-Mtei min lus mn my nhe ndc-ZW nr new ne bm-Nkoo no nus oc or om os pag pap ps fa-AF pl pt
pt-PT pa pa-Arab qu kek rom ro rn ru se sm sg sa sat sat-Latn gd nso sr st crs shn sn scn szl sd si sk sl so es su sus sw ss
sv ty tg ber ber-Latn ta tt te tet th bo ti tiv tpi to lua ts tn tcy tum tr tk tyv ak udm uk ur ug uz ve vec vi war cy wo xh
sah yi yo yua zap zu
"""
}
