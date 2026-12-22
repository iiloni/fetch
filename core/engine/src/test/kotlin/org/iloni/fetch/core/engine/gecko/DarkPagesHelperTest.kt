package org.iloni.fetch.core.engine.gecko

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DarkPagesHelperTest {
    private val preferences = mutableListOf<Boolean>()
    private val sent = mutableListOf<JSONObject>()
    private var installs = 0
    private lateinit var connect: ((JSONObject) -> Unit) -> Unit
    private lateinit var fail: () -> Unit

    private val helper =
        DarkPagesHelper(
            preferDark = { preferences += it },
            install = { onConnect, onFailure ->
                installs++
                connect = onConnect
                fail = onFailure
            },
        )

    @Test
    fun nothingIsInstalledUntilAPageIsToBeDarkened() {
        helper.apply(DarkPages())
        helper.apply(DarkPages(sites = mapOf(SITE to false)))
        assertEquals(0, installs)
        assertTrue(preferences.isEmpty())

        helper.apply(DarkPages(sites = mapOf(SITE to true)))
        assertEquals(1, installs)
        assertTrue("one site alone does not change what others are told", preferences.isEmpty())
    }

    @Test
    fun aPrivateSiteAloneIsEnough() {
        helper.apply(DarkPages(privateSites = mapOf(SITE to true)))
        assertEquals(1, installs)
    }

    @Test
    fun onceConnectedItIsToldTheLatestAndEveryChange() {
        helper.apply(DarkPages(enabled = true))
        helper.apply(DarkPages(enabled = true, sites = mapOf(SITE to false)))
        assertTrue(sent.isEmpty())

        connect(sent::add)
        assertFalse(
            sent
                .single()
                .getJSONObject("regular")
                .getJSONObject("sites")
                .getBoolean(SITE),
        )

        // Turning it off is told too, so open pages get their own colors back.
        helper.apply(DarkPages())
        assertFalse(sent.last().getJSONObject("regular").getBoolean("enabled"))
        assertEquals(1, installs)
        assertEquals("sites are told of a preference while it lasts", listOf(true, false), preferences)
    }

    @Test
    fun aHelperThatStartsAgainIsToldAgain() {
        helper.apply(DarkPages(enabled = true))
        connect { }
        connect(sent::add)
        assertTrue(sent.single().getJSONObject("regular").getBoolean("enabled"))
    }

    @Test
    fun aFailedInstallIsTriedAgainWithTheNextChange() {
        helper.apply(DarkPages(enabled = true))
        fail()
        helper.apply(DarkPages(enabled = true, sites = mapOf(SITE to false)))
        assertEquals(2, installs)
    }

    @Test
    fun privateSitesAreKeptOutOfTheRegularSet() {
        val message =
            DarkPages(enabled = true, sites = mapOf(SITE to false), privateSites = mapOf(SECRET to false)).toMessage()
        val regular = message.getJSONObject("regular")
        val private = message.getJSONObject("private")
        assertFalse(regular.toString(), regular.getJSONObject("sites").has(SECRET))
        assertFalse(private.getJSONObject("sites").getBoolean(SECRET))
        assertTrue(regular.getBoolean("enabled") && private.getBoolean("enabled"))
    }

    @Test
    fun whatWasAskedBeforeTheRuntimeStartedIsAppliedAsItDoes() {
        val live = LiveDarkPages()
        live.update { it.copy(enabled = true) }
        live.update { it.copy(sites = mapOf(SITE to false)) }

        val applied = mutableListOf<DarkPages>()
        live.attach(applied::add)
        assertEquals(listOf(DarkPages(enabled = true, sites = mapOf(SITE to false))), applied)

        live.update { it }
        assertEquals("nothing changed", 1, applied.size)
        live.update { it.copy(enabled = false) }
        assertFalse(applied.last().enabled)
    }

    private companion object {
        const val SITE = "https://example.com"
        const val SECRET = "https://secret.example"
    }
}
