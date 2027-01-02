package org.iloni.fetch.ai

import org.iloni.fetch.core.engine.isLocalHost
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URI
import java.net.URISyntaxException
import java.net.UnknownHostException

/** What the user typed as a provider's address. */
internal sealed interface AiAddress {
    /** Usable, as [url]: without a slash at its end. */
    data class Valid(
        val url: String,
    ) : AiAddress {
        /** Whether what is sent there can be read on the way. */
        val isPlain: Boolean get() = isPlainAddress(url)
    }

    /** Plain HTTP to somewhere that is not the user's own network. */
    data object NeedsHttps : AiAddress

    data object Invalid : AiAddress

    companion object {
        /**
         * Reads [typed], HTTPS unless it says otherwise. Providers give the address up to `/v1`, which is added
         * where there is no path, and what comes after it in a copied address is dropped.
         */
        fun parse(typed: String): AiAddress {
            val text = typed.trim()
            if (text.length > MAX_LENGTH) return Invalid
            val uri =
                try {
                    URI(if ("://" in text) text else "https://$text")
                } catch (_: URISyntaxException) {
                    return Invalid
                }
            val scheme = uri.scheme?.lowercase()
            val host = uri.host?.lowercase()
            val isPlainText = text.all { it in '!'..'~' }
            val hasMore = uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null
            if (!isPlainText || hasMore || host.isNullOrEmpty() || uri.port == 0 || uri.port > MAX_PORT) return Invalid
            if (scheme != "https" && scheme != "http") return Invalid
            if (scheme == "http" && !isOwnNetworkHost(host)) return NeedsHttps
            val path =
                uri.rawPath
                    .orEmpty()
                    .trimEnd('/')
                    .removeSuffix("/chat/completions")
                    .trimEnd('/')
                    .ifEmpty { "/v1" }
            val port = if (uri.port > 0) ":${uri.port}" else ""
            return Valid("$scheme://$host$port$path")
        }

        private const val MAX_LENGTH = 500
        private const val MAX_PORT = 65_535
    }
}

/** Whether requests to [address] are sent without encryption. */
internal fun isPlainAddress(address: String): Boolean = address.startsWith("http://")

/** The host in [address], as the user knows it. */
internal fun hostOf(address: String): String = address.substringAfter("://").substringBefore('/').ifEmpty { address }

/**
 * Whether [host] is written as a place in the user's own network. Unlike [isLocalHost], which is there to keep pages
 * away from that network and takes whatever is odd for a part of it, this takes only what is plainly one.
 */
internal fun isOwnNetworkHost(host: String): Boolean {
    val name = host.lowercase().removeSuffix(".")
    if (name.startsWith("[")) {
        val address = name.removeSurrounding("[", "]")
        return IPV6.matches(address) && literal(address)?.isOwnNetwork == true
    }
    if (!NAME.matches(name)) return false
    if (IPV4.matches(name)) return literal(name)?.isOwnNetwork == true
    // A last part that begins with a digit is a number to some, such as `0x08080808`.
    return name.substringAfterLast('.').first().isLetter() && isLocalHost(name)
}

/** This phone, or an address that is not handed out on the internet, those of Tailscale and the like included. */
internal val InetAddress.isOwnNetwork: Boolean
    get() {
        if (isLoopbackAddress || isSiteLocalAddress || isLinkLocalAddress) return true
        val first = address[0].toInt() and BYTE
        val second = address[1].toInt() and BYTE
        return if (this is Inet4Address) first == 100 && second in 64..127 else first == 0xfc || first == 0xfd
    }

/** Never asks the network: [text] is made of an address's characters. */
private fun literal(text: String): InetAddress? =
    try {
        InetAddress.getByName(text)
    } catch (_: UnknownHostException) {
        null
    }

private val NAME = Regex("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*")
private val OCTET = "(25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])"
private val IPV4 = Regex("$OCTET(\\.$OCTET){3}")
private val IPV6 = Regex("[0-9a-f:.]*:[0-9a-f:.]*")
private const val BYTE = 0xff
