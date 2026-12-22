package org.iloni.fetch.core.engine

import java.net.IDN

/**
 * Whether a dotted name ends the way a host does, by the ICANN section of Mozilla's
 * [Public Suffix List](https://publicsuffix.org), so `node.js` is told from `nodejs.org`.
 *
 * Only the last label of each rule is bundled, because only that decides the question here:
 * - A suffix is an address too (`gov.uk`, `github.io`), so where the suffix ends and the
 *   registrable name starts makes no difference, and `co.uk` adds nothing to `uk`.
 * - Wildcards (`*.ck`) and their exceptions (`!www.ck`) both make every name below `ck` a host.
 * - The private section lists names below ICANN's own top-level domains (`github.io`), which
 *   already pass.
 *
 * It cannot say what a site's registrable domain is; that needs the whole list.
 * `scripts/update-public-suffixes.py` refreshes the data.
 */
internal object PublicSuffixes {
    /**
     * Names that are never in public DNS, so never in the list, but do name hosts: those reserved
     * by RFC 2606 and RFC 6761, `.local` (mDNS, RFC 6762), ICANN's `.internal`, the ones
     * RFC 6762 appendix G found in common use on private networks, `.localdomain` (many routers'
     * and Linux's default) and `.hole` (Pi-hole's own `pi.hole`). `home.arpa` is in the list,
     * under `arpa`.
     */
    private val localTopLevelDomains =
        setOf(
            "example",
            "invalid",
            "localhost",
            "test",
            "local",
            "internal",
            "corp",
            "hole",
            "home",
            "intranet",
            "lan",
            "localdomain",
            "private",
        )

    // Split on the first address typed, not at launch. It is about 10 KB, already in memory.
    private val topLevelDomains: Set<String> by lazy {
        PUBLIC_SUFFIX_TOP_LEVEL_DOMAINS.split(' ', '\n').filterTo(HashSet(), String::isNotEmpty)
    }

    /** @param host a dotted host without port or path, in Unicode or punycode, in any case. */
    fun isKnownHost(host: String): Boolean {
        val label = asciiLabel(host.removeSuffix(".").substringAfterLast('.')) ?: return false
        return label in localTopLevelDomains || label in topLevelDomains
    }

    private fun asciiLabel(label: String): String? =
        try {
            // Java's tables stop at Unicode 3.2; newer scripts are let through as they are.
            IDN.toASCII(label, IDN.ALLOW_UNASSIGNED).lowercase()
        } catch (_: IllegalArgumentException) {
            null
        }
}
