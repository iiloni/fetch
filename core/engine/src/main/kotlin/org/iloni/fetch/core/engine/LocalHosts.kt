package org.iloni.fetch.core.engine

/** Whether [host] names this device or its network, by name or by address. */
fun isLocalHost(host: String): Boolean {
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
