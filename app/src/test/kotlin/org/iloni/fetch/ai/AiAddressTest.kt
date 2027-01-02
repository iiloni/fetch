package org.iloni.fetch.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class AiAddressTest {
    private fun url(typed: String) = (AiAddress.parse(typed) as AiAddress.Valid).url

    @Test
    fun anAddressIsHttpsUnlessItSaysOtherwise() {
        assertEquals("https://api.openai.com/v1", url("api.openai.com"))
        assertEquals("https://nas:11434/v1", url("nas:11434"))
        assertEquals("http://nas:11434/v1", url("http://nas:11434"))
    }

    @Test
    fun whatIsCopiedFromDocumentationIsTakenToItsBase() {
        assertEquals("https://openrouter.ai/api/v1", url(" https://openrouter.ai/api/v1/ "))
        assertEquals("https://a.example/v1", url("https://a.example/v1/chat/completions"))
        assertEquals("https://a.example/v1", url("HTTPS://A.example"))
    }

    @Test
    fun whatIsNoAddressIsRefused() {
        val not =
            listOf(
                "",
                "https://",
                "ftp://a.example",
                "file:///etc/hosts",
                "https://user:secret@a.example",
                "https://a.example/v1?key=secret",
                "https://a.example/v1#x",
                "https://a.example:99999",
                "https://a b.example",
                "https://ex\u00E4mple.example",
                "https://a.example/\nHost: b",
                "https://" + "a".repeat(600),
            )
        for (typed in not) assertEquals(typed, AiAddress.Invalid, AiAddress.parse(typed))
    }

    @Test
    fun plainHttpIsForTheUsersOwnNetwork() {
        val own =
            listOf(
                "localhost",
                "127.0.0.1",
                "10.0.0.7",
                "172.16.4.1",
                "192.168.1.20",
                "100.100.3.4",
                "169.254.1.1",
                "[::1]",
                "[fd12:3456::1]",
                "[fe80::1]",
                "nas",
                "nas.local",
                "server.home.arpa",
            )
        for (host in own) {
            val address = AiAddress.parse("http://$host:11434/v1")
            assertEquals(host, AiAddress.Valid("http://$host:11434/v1"), address)
            assertTrue((address as AiAddress.Valid).isPlain)
        }
        assertFalse((AiAddress.parse("https://nas") as AiAddress.Valid).isPlain)
    }

    /** `isLocalHost` takes many of these for local, as it is right for it to. */
    @Test
    fun plainHttpIsNotForWhatCouldBeAnywhere() {
        val anywhere =
            listOf(
                "a.example",
                "8.8.8.8",
                "172.32.0.1",
                "100.128.0.1",
                "0.0.0.0",
                "134744072",
                "0x08080808",
                "010.8.8.8",
                "8.8.2056",
                "999.1.1.1",
                "10.0.0.1.a.example",
                "localhost.a.example",
                "[::ffff:8.8.8.8]",
                "[::]",
                "[2001:db8::1]",
            )
        for (host in anywhere) {
            val address = AiAddress.parse("http://$host/v1")
            assertTrue("$host: $address", address == AiAddress.NeedsHttps || address == AiAddress.Invalid)
            assertFalse(host, isOwnNetworkHost(host))
        }
    }

    @Test
    fun whatANameLeadsToIsToldApart() {
        fun isOwn(address: String) = InetAddress.getByName(address).isOwnNetwork

        for (own in listOf("127.0.0.1", "10.1.2.3", "100.64.0.1", "fc00::1", "::1")) assertTrue(own, isOwn(own))
        for (other in listOf("1.1.1.1", "100.63.0.1", "0.0.0.0", "2606:4700::1111", "::")) {
            assertFalse(other, isOwn(other))
        }
    }

    @Test
    fun theHostIsWhatTheUserKnowsItBy() {
        assertEquals("nas:11434", hostOf("http://nas:11434/v1"))
        assertEquals("openrouter.ai", hostOf("https://openrouter.ai/api/v1"))
    }
}
