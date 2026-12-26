package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.SameSite
import org.iloni.fetch.core.engine.StorageArea
import org.iloni.fetch.core.engine.StorageChange
import org.iloni.fetch.core.engine.StorageOutcome
import org.iloni.fetch.core.engine.StorageRead
import org.iloni.fetch.core.engine.StoredCookie
import org.iloni.fetch.core.engine.StoredItem
import org.iloni.fetch.core.engine.StoredValueRead
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageMessagesTest {
    private val cookie =
        StoredCookie(
            name = "id",
            value = "s3cret",
            domain = "example.com",
            isHostOnly = false,
            path = "/app",
            isSecure = true,
            isHttpOnly = true,
            sameSite = SameSite.None,
            expiresAt = 1_800_000_000_123,
            isPartitioned = true,
        )

    /** As the extension tells of an entry, which is how the app does too. */
    private fun json(entry: StoredCookie) =
        StorageMessages.change(StorageChange.Delete(StorageArea.Cookies, entry)).getJSONObject("entry")

    private fun listed(vararg entries: JSONObject) =
        JSONObject().put("document", "d1").put("host", "example.com").put("entries", JSONArray(entries.toList()))

    private fun cookies(vararg entries: JSONObject) =
        StorageMessages.read(StorageArea.Cookies, listed(*entries)) as StorageRead.Kept

    @Test
    fun aCookieComesAndGoesWithAllOfItsAttributes() {
        assertEquals(StorageRead.Kept("d1", "example.com", listOf(cookie)), cookies(json(cookie)))
        for (sameSite in SameSite.entries) {
            val other = cookie.copy(sameSite = sameSite, expiresAt = null, isPartitioned = false)
            assertEquals(listOf(other), cookies(json(other)).entries)
        }
    }

    @Test
    fun aCookieThatIsNotWhollyKnownIsLeftOutAndCounted() {
        val broken =
            json(cookie).keys().asSequence().map { missing -> json(cookie).apply { remove(missing) } }.filterNot {
                // Without it, it goes with the session.
                it.isNull("expires")
            } + json(cookie).put("sameSite", "new") + json(cookie).put("value", "x".repeat(10_000)) +
                json(cookie).put("expires", "soon")
        val all = broken.toList()
        val read = cookies(*all.toTypedArray(), json(cookie))
        assertEquals(listOf(cookie), read.entries)
        assertEquals(all.size, read.omitted)
    }

    @Test
    fun itemsAreCutAsTheScriptDoesButNeverTheirNames() {
        val read =
            StorageMessages.read(
                StorageArea.Local,
                listed(
                    JSONObject().put("name", "a").put("value", "1"),
                    JSONObject().put("name", "").put("value", "of no name"),
                    JSONObject().put("name", "long").put("value", "x".repeat(2_000)),
                    JSONObject().put("name", "n".repeat(2_000)).put("value", "1"),
                    JSONObject().put("name", "b").put("value", 1),
                ).put("omitted", 3),
            ) as StorageRead.Kept
        assertEquals(
            listOf(
                StoredItem("a", "1"),
                StoredItem("", "of no name"),
                StoredItem("long", "x".repeat(1024), isCut = true),
            ),
            read.entries,
        )
        assertEquals(5, read.omitted)
        val many = Array(600) { JSONObject().put("name", "$it").put("value", "") }
        val some = StorageMessages.read(StorageArea.Local, listed(*many)) as StorageRead.Kept
        assertEquals(500 to 100, some.entries.size to some.omitted)
    }

    @Test
    fun whatIsNoAnswerIsNotTakenForOne() {
        assertEquals(StorageRead.Unavailable, StorageMessages.read(StorageArea.Local, null))
        assertEquals(StorageRead.Unavailable, StorageMessages.read(StorageArea.Local, JSONObject()))
        assertEquals(
            "without a document nothing could be changed",
            StorageRead.Unavailable,
            StorageMessages.read(StorageArea.Local, listed().put("document", "")),
        )
        assertEquals(StorageRead.Blocked, StorageMessages.read(StorageArea.Local, JSONObject().put("isBlocked", true)))
        assertEquals(StoredValueRead.Gone, StorageMessages.value(null))
        assertEquals(StoredValueRead.Deleted, StorageMessages.value(JSONObject()))
        assertEquals(
            StoredValueRead.Found(CapturedText("x".repeat(64 * 1024), isCut = true)),
            StorageMessages.value(JSONObject().put("text", "x".repeat(70_000))),
        )
        assertEquals(StorageOutcome.Unknown, StorageMessages.outcome(null))
        assertEquals(StorageOutcome.Unknown, StorageMessages.outcome(JSONObject().put("outcome", "fine")))
        assertEquals(StorageOutcome.TooBusy, StorageMessages.outcome(JSONObject().put("outcome", "late")))
    }

    @Test
    fun aChangeSaysWhatItIsFor() {
        val put =
            StorageMessages.change(
                StorageChange.Put(StorageArea.Local, StoredItem("b", "2"), StoredItem("a", "1")),
            )
        assertEquals("put", put.getString("change"))
        assertEquals("b", put.getJSONObject("entry").getString("name"))
        assertEquals("a", put.getJSONObject("replaced").getString("name"))
        assertTrue(
            StorageMessages.change(StorageChange.Put(StorageArea.Local, StoredItem("b", "2"))).isNull("replaced"),
        )
        val clear = StorageMessages.change(StorageChange.Clear(StorageArea.Session))
        assertEquals("""{"change":"clear"}""", clear.toString())
    }
}
