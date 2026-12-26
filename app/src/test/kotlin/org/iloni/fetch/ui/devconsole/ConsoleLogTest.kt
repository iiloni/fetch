package org.iloni.fetch.ui.devconsole

import org.iloni.fetch.core.engine.ConsoleAction
import org.iloni.fetch.core.engine.ConsoleEntry
import org.iloni.fetch.core.engine.ConsoleLevel
import org.iloni.fetch.core.engine.ConsoleValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsoleLogTest {
    private var changes = 0
    private val log = ConsoleLog { changes++ }

    private fun texts(): List<String> {
        log.publish()
        return log.shown().map { it.text }
    }

    private fun say(
        vararg entries: ConsoleEntry,
        dropped: Int = 0,
    ) = log.log(entries.toList(), dropped)

    @Test
    fun itShowsWhatCameOnceItIsPublished() {
        say(entry("one"))
        assertEquals(1, changes)
        assertTrue(log.items.isEmpty())
        assertEquals(listOf("one"), texts())
    }

    @Test
    fun aFloodLeavesTheNewest() {
        repeat(20) { batch -> say(*Array(100) { entry("${batch * 100 + it}") }) }
        val texts = texts()
        assertEquals(ConsoleLog.MAX_ITEMS, texts.size)
        assertEquals("1500", texts.first())
        assertEquals("1999", texts.last())
    }

    @Test
    fun theSameInARowIsCountedAndNotRepeated() {
        say(entry("tick"), entry("tick", time = 2), entry("tick", ConsoleLevel.Error), entry("tick"))
        log.publish()
        assertEquals(listOf(2, 1, 1), log.items.map { (it as ConsoleItem.Message).count })
        assertEquals(1, log.errors)
    }

    @Test
    fun filtersKeepWhatTheUserRan() {
        say(
            entry("fine"),
            entry("bad", ConsoleLevel.Error),
            entry("hm", ConsoleLevel.Warning),
            entry("fyi", ConsoleLevel.Info),
        )
        log.ran("1 + 1")
        log.answered(number("2"), isThrown = false)

        log.filter = ConsoleFilter.Errors
        assertEquals(listOf("bad", "1 + 1", "2"), texts())
        log.filter = ConsoleFilter.Warnings
        assertEquals(listOf("hm", "1 + 1", "2"), texts())
        log.filter = ConsoleFilter.Logs
        assertEquals(listOf("fine", "fyi", "1 + 1", "2"), texts())
        log.filter = ConsoleFilter.All
        log.query = " BA"
        assertEquals(listOf("bad"), texts())
    }

    @Test
    fun groupsIndentWhatIsInThemInTheirOwnFrame() {
        say(
            entry("group", action = ConsoleAction.Group),
            entry("in"),
            entry("elsewhere", frame = "https://ads.example"),
            entry("", action = ConsoleAction.GroupEnd),
            entry("", action = ConsoleAction.GroupEnd),
            entry("out"),
        )
        log.publish()
        assertEquals(listOf(0, 1, 0, 0), log.items.map { (it as ConsoleItem.Message).depth })
    }

    @Test
    fun aNewDocumentEmptiesItUnlessItIsPreserved() {
        say(entry("old"))
        log.navigated("https://example.com/next")
        assertEquals(emptyList<String>(), texts())

        log.isPreserved = true
        say(entry("old"))
        log.navigated("https://example.com/next")
        say(entry("", action = ConsoleAction.Clear), entry("new"))
        assertEquals(listOf("old", "https://example.com/next", "", "new"), texts())
        assertEquals(ConsoleItem.Note.Kind.ClearKept, (log.items[2] as ConsoleItem.Note).kind)
    }

    @Test
    fun thePageCanClearIt() {
        say(entry("old", ConsoleLevel.Error), entry("", action = ConsoleAction.Clear), entry("new"))
        assertEquals(listOf("new"), texts())
        assertEquals(0, log.errors)
    }

    @Test
    fun whatCameTooFastIsOwnedUpTo() {
        say(entry("one"), dropped = 7)
        log.publish()
        assertEquals(7, (log.items.last() as ConsoleItem.Note).count)
    }

    @Test
    fun codeComesBackFromItsHistory() {
        listOf("a", "b", "a", "c").forEach(log::ran)
        assertFalse(log.canRecallNewer)
        val older = List(4) { log.recall(older = true).run { log.draft.text } }
        assertEquals(listOf("c", "a", "b", "b"), older)
        assertFalse(log.canRecallOlder)
        repeat(3) { log.recall(older = false) }
        assertEquals("", log.draft.text)

        repeat(30) { log.ran("$it") }
        repeat(40) { log.recall(older = true) }
        assertEquals("10", log.draft.text)

        log.forgetTyping()
        assertEquals("", log.draft.text)
        assertFalse(log.canRecallOlder)
    }

    @Test
    fun nothingHidesInAPagesText() {
        assertEquals("a<U+202E>b<U+200B><U+0007>\tc\nd", visibleText("a\u202Eb\u200B\u0007\tc\r\nd"))
        val family = "\uD83D\uDC68\u200D\uD83D\uDC67"
        assertEquals(family, visibleText(family))
    }

    @Test
    fun objectsAreSummedUpAndOpenedWhole() {
        val value =
            ConsoleValue(
                ConsoleValue.Kind.Object,
                "Object",
                listOf(
                    ConsoleValue.Property("name", string("ada")),
                    ConsoleValue.Property(
                        "roles",
                        ConsoleValue(
                            ConsoleValue.Kind.Array,
                            "Array(9)",
                            listOf(ConsoleValue.Property("0", number("1"))),
                            omitted = 8,
                        ),
                    ),
                ),
            )
        assertEquals("user {name: \"ada\", roles: Array(9)}", summary(listOf(string("user"), value)))
        assertEquals(
            "Object\n  name: \"ada\"\n  roles: Array(9)\n    0: 1\n    … +8\ndone",
            wholeText(listOf(value, string("done"))),
        )
        assertEquals("Array(9) [1, …]", summary(listOf(value.properties[1].value)))
    }

    @Test
    fun allOfItCopiesAsShown() {
        say(entry("one", ConsoleLevel.Error), entry("two"))
        log.ran("three")
        log.navigated("https://example.com")
        log.isPreserved = true
        say(entry("one", ConsoleLevel.Error).copy(source = "https://example.com/a.js:1:2"), entry("two"), dropped = 1)
        log.ran("three")
        log.answered(number("3"), isThrown = false)
        val lines =
            log
                .run {
                    publish()
                    copied()
                }.lines()
        assertEquals(4, lines.size)
        assertTrue(lines[0], lines[0].endsWith("Error one (https://example.com/a.js:1:2)"))
        assertEquals(listOf("> three", "< 3"), lines.takeLast(2))

        log.filter = ConsoleFilter.Errors
        assertEquals(3, log.copied().lines().size)
    }

    @Test
    fun aHugeLogCopiesItsEndAlone() {
        repeat(200) { say(entry("$it " + "x".repeat(4000))) }
        log.publish()
        val copied = log.copied()
        assertTrue(copied.length <= ConsoleLog.MAX_COPIED)
        assertTrue(copied.lines().last().contains("Log 199 "))
    }

    @Test
    fun rowsThatAreGoneAreNoLongerOpen() {
        say(entry("one"))
        log.publish()
        val row = log.items.single()
        log.toggle(row)
        assertTrue(log.isOpen(row))
        repeat(ConsoleLog.MAX_ITEMS) { say(entry("$it")) }
        log.publish()
        assertFalse(log.isOpen(row))
    }
}

internal fun string(text: String) = ConsoleValue(ConsoleValue.Kind.String, text)

internal fun number(text: String) = ConsoleValue(ConsoleValue.Kind.Number, text)

internal fun entry(
    text: String,
    level: ConsoleLevel = ConsoleLevel.Log,
    action: ConsoleAction = ConsoleAction.Message,
    time: Long = 1,
    frame: String? = null,
) = ConsoleEntry(level, time, listOf(string(text)), action, frame = frame)
