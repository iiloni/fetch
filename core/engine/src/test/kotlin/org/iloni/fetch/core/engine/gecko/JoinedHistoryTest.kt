package org.iloni.fetch.core.engine.gecko

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Two sessions' histories as one, in the form Gecko restores ([joinHistories]). */
@RunWith(AndroidJUnit4::class)
class JoinedHistoryTest {
    private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)

    private fun join(
        earlier: String,
        later: String,
    ) = JSONObject(joinHistories(earlier, later)!!)

    private val JSONObject.entries get() = getJSONObject("history").getJSONArray("entries").objects()

    @Test
    fun theLaterPageIsWhereItWasWithTheEarlierOnesBehindIt() {
        val joined =
            join(
                """{"history":{"index":2,"entries":[{"url":"a"},{"url":"b"},{"url":"gone"}]},"scrolldata":{"scroll":"0,90"}}""",
                """{"history":{"index":1,"fromIdx":-1,"entries":[{"url":"c"},{"url":"d"}]},"scrolldata":{"scroll":"0,7"}}""",
            )
        assertEquals("as after a link, what was forward is not", listOf("a", "b", "c", "d"), joined.entries.map { it.getString("url") })
        assertEquals("counted from 1", 3, joined.getJSONObject("history").getInt("index"))
        assertEquals("0,7", joined.getJSONObject("scrolldata").getString("scroll"))
        assertEquals("where Back finds the page", "0,90", joined.entries[1].getString("scroll"))
        assertFalse(joined.entries[0].has("scroll"))
    }

    @Test
    fun noPagePassesForOneOfTheOtherSessions() {
        val joined =
            join(
                """{"history":{"index":1,"entries":[{"url":"a","ID":4,"docIdentifier":9,"children":[{"url":"f","ID":6}]}]}}""",
                """{"history":{"index":2,"entries":[{"url":"b","ID":4,"docIdentifier":9,"children":[{"url":"g","ID":6}]},""" +
                    """{"url":"b#c","ID":5,"docIdentifier":9}]}}""",
            )
        val (a, b, c) = joined.entries
        assertEquals(4, a.getInt("ID"))
        assertEquals(9, a.getInt("docIdentifier"))
        assertTrue(b.getInt("docIdentifier") != 9)
        assertEquals("still one document", b.getInt("docIdentifier"), c.getInt("docIdentifier"))
        val frames = listOf(a, b, c) + a.getJSONArray("children").objects() + b.getJSONArray("children").objects()
        assertEquals("every frame its own", 5, frames.map { it.getInt("ID") }.toSet().size)
    }

    @Test
    fun aPageThatRestoresItsOwnScrollIsLeftToIt() {
        val joined =
            join(
                """{"history":{"index":1,"entries":[{"url":"a","scrollRestorationIsManual":true}]},"scrolldata":{"scroll":"0,90"}}""",
                """{"history":{"index":1,"entries":[{"url":"b"}]}}""",
            )
        assertFalse(joined.entries[0].has("scroll"))
    }

    @Test
    fun withoutTwoHistoriesThereIsNothingToJoin() {
        val some = """{"history":{"index":1,"entries":[{"url":"a"}]}}"""
        assertNull(joinHistories("{}", some))
        assertNull(joinHistories(some, """{"history":{"entries":[]}}"""))
        assertNull(joinHistories(some, "not a state"))
    }
}
