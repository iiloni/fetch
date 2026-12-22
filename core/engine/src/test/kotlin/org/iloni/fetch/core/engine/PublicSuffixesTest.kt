package org.iloni.fetch.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.IDN

class PublicSuffixesTest {
    private val bundled = PUBLIC_SUFFIX_TOP_LEVEL_DOMAINS.trim().split(Regex("\\s+"))

    @Test
    fun theBundledListIsWholeAndInAsciiForm() {
        assertTrue("${bundled.size} labels", bundled.size > 1_000)
        assertEquals(bundled.sorted().distinct(), bundled)
        val label = Regex("[a-z][a-z0-9-]*[a-z0-9]")
        assertEquals(emptyList<String>(), bundled.filterNot(label::matches))
    }

    @Test
    fun everyBundledSuffixIsKnownInBothItsForms() {
        val unknown =
            bundled.filterNot {
                PublicSuffixes.isKnownHost("name.$it") &&
                    PublicSuffixes.isKnownHost("name.${IDN.toUnicode(it, IDN.ALLOW_UNASSIGNED)}")
            }
        assertEquals(emptyList<String>(), unknown)
    }

    @Test
    fun wildcardOnlyTopLevelDomainsAreKnown() {
        listOf("ck", "er", "fk", "jm", "mm", "np", "pg", "za").forEach {
            assertTrue(it, PublicSuffixes.isKnownHost("name.co.$it"))
        }
    }

    @Test
    fun otherNamesAreNot() {
        listOf("node.js", "main.kt", "v1.2", "js.", "node.-", "node.com-", "node.${"x".repeat(64)}").forEach {
            assertFalse(it, PublicSuffixes.isKnownHost(it))
        }
    }
}
