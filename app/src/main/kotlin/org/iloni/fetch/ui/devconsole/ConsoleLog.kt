package org.iloni.fetch.ui.devconsole

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.iloni.fetch.core.engine.ConsoleAction
import org.iloni.fetch.core.engine.ConsoleEntry
import org.iloni.fetch.core.engine.ConsoleLevel
import org.iloni.fetch.core.engine.ConsoleValue

/** One row of the console. */
@Immutable
internal sealed interface ConsoleItem {
    val id: Long

    /** As it is shown at first, and searched. */
    val text: String

    /** What a page logged, [count] times in a row, [depth] groups deep. */
    data class Message(
        override val id: Long,
        val entry: ConsoleEntry,
        val depth: Int,
        val count: Int = 1,
    ) : ConsoleItem {
        override val text: String by lazy { summary(entry.values) }
    }

    /** What the user ran. */
    data class Typed(
        override val id: Long,
        override val text: String,
    ) : ConsoleItem

    /** What that came to. */
    data class Answer(
        override val id: Long,
        val value: ConsoleValue,
        val isThrown: Boolean,
    ) : ConsoleItem {
        override val text: String by lazy { summary(listOf(value)) }
    }

    /** The console's own word, about [detail] where it is about something of the page's. */
    data class Note(
        override val id: Long,
        val kind: Kind,
        val detail: String = "",
        val count: Int = 0,
    ) : ConsoleItem {
        override val text: String get() = detail

        enum class Kind { Navigated, Dropped, ProcessEnded, ClearKept, StillRunning, CannotRun }
    }
}

internal enum class ConsoleFilter { All, Errors, Warnings, Logs }

/**
 * What the console shows of one page: its newest [MAX_ITEMS] rows, in memory alone. It is kept as it comes and shown a few times a
 * second ([publish]), so that a page that logs without end costs the screen no more than any other.
 *
 * [onChange] is told that there is something to publish.
 */
@Stable
internal class ConsoleLog(
    private val onChange: () -> Unit,
) : ListSearch {
    var items by mutableStateOf<List<ConsoleItem>>(emptyList())
        private set
    var errors by mutableIntStateOf(0)
        private set
    var warnings by mutableIntStateOf(0)
        private set

    /** Keeps what is there when the page asks for an empty console or another one takes its place. */
    var isPreserved by mutableStateOf(false)
    var filter by mutableStateOf(ConsoleFilter.All)
    override var query by mutableStateOf("")
    override var isSearching by mutableStateOf(false)
        private set
    val place = ListPlace()

    /** What is being typed, and what was run before, the newest last. */
    var draft by mutableStateOf(TextFieldValue())
    private val typed = ArrayDeque<String>()

    /** Which of those [draft] is, counted from the newest; 0 for what is typed now. */
    private var recalled by mutableIntStateOf(0)
    private var recallable by mutableIntStateOf(0)
    val canRecallOlder: Boolean get() = recalled < recallable
    val canRecallNewer: Boolean get() = recalled > 0

    private val kept = ArrayDeque<ConsoleItem>()
    private val opened = mutableStateMapOf<Long, Boolean>()
    private var lastId = 0L

    /** How many groups are open, by frame, as each logs by itself. */
    private val groups = mutableMapOf<String?, Int>()

    fun isOpen(item: ConsoleItem): Boolean = opened[item.id] == true

    fun toggle(item: ConsoleItem) {
        if (isOpen(item)) opened -= item.id else opened[item.id] = true
    }

    /** What is shown with this [filter] and [query]. The console's own rows stay, whatever the filter. */
    fun shown(): List<ConsoleItem> {
        val query = query.trim()
        if (filter == ConsoleFilter.All && query.isEmpty()) return items
        return items.filter { item ->
            (item !is ConsoleItem.Message || filter.takes(item.entry.level)) &&
                (query.isEmpty() || item.text.contains(query, ignoreCase = true))
        }
    }

    fun log(
        entries: List<ConsoleEntry>,
        dropped: Int,
    ) {
        for (entry in entries) {
            when (entry.action) {
                ConsoleAction.Message -> {
                    message(entry)
                }

                ConsoleAction.Group -> {
                    message(entry)
                    groups[entry.frame] = depth(entry) + 1
                }

                ConsoleAction.GroupEnd -> {
                    groups[entry.frame] = (depth(entry) - 1).coerceAtLeast(0)
                }

                ConsoleAction.Clear -> {
                    if (isPreserved) note(ConsoleItem.Note.Kind.ClearKept) else clear()
                }
            }
        }
        if (dropped > 0) note(ConsoleItem.Note.Kind.Dropped, count = dropped)
        onChange()
    }

    private fun depth(entry: ConsoleEntry): Int = groups[entry.frame] ?: 0

    private fun message(entry: ConsoleEntry) {
        val depth = depth(entry)
        val last = kept.lastOrNull()
        if (last is ConsoleItem.Message && last.depth == depth && last.entry.isSameAs(entry)) {
            kept[kept.lastIndex] = last.copy(entry = entry, count = last.count + 1)
        } else {
            add(ConsoleItem.Message(++lastId, entry, depth))
        }
    }

    /** Another document took the page's place, at [url]. */
    fun navigated(url: String) {
        groups.clear()
        if (isPreserved) note(ConsoleItem.Note.Kind.Navigated, visibleText(url)) else clear()
    }

    fun note(
        kind: ConsoleItem.Note.Kind,
        detail: String = "",
        count: Int = 0,
    ) {
        add(ConsoleItem.Note(++lastId, kind, detail, count))
        onChange()
    }

    /** The user ran [code]: it is there at once. */
    fun ran(code: String) {
        typed.remove(code)
        typed += code
        if (typed.size > MAX_TYPED) typed.removeFirst()
        recallable = typed.size
        recalled = 0
        draft = TextFieldValue()
        add(ConsoleItem.Typed(++lastId, code))
        publish()
    }

    fun answered(
        value: ConsoleValue,
        isThrown: Boolean,
    ) {
        add(ConsoleItem.Answer(++lastId, value, isThrown))
        publish()
    }

    /** Has the code that was run [older] or newer than what is there. Past the newest there is an empty line. */
    fun recall(older: Boolean) {
        recalled = (recalled + if (older) 1 else -1).coerceIn(0, typed.size)
        val code = if (recalled == 0) "" else typed[typed.size - recalled]
        draft = TextFieldValue(code, TextRange(code.length))
    }

    override fun startSearch() {
        isSearching = true
    }

    override fun endSearch() {
        isSearching = false
        query = ""
    }

    /** Empties the list. */
    fun clear() {
        kept.clear()
        opened.clear()
        groups.clear()
        place.follows = true
        onChange()
    }

    /** Forgets what the user typed. */
    fun forgetTyping() {
        typed.clear()
        recallable = 0
        recalled = 0
        draft = TextFieldValue()
        endSearch()
    }

    /** Shows what has come. */
    fun publish() {
        items = kept.toList()
        errors = count(ConsoleLevel.Error)
        warnings = count(ConsoleLevel.Warning)
        if (opened.isNotEmpty()) {
            val oldest = kept.firstOrNull()?.id ?: Long.MAX_VALUE
            opened.keys.filter { it < oldest }.forEach { opened -= it }
        }
    }

    private fun count(level: ConsoleLevel): Int =
        kept.sumOf { if (it is ConsoleItem.Message && it.entry.level == level) it.count else 0 }

    private fun add(item: ConsoleItem) {
        kept += item
        if (kept.size > MAX_ITEMS) kept.removeFirst()
    }

    /** All that is [shown], for the clipboard: the newest of it, should it be more than that can carry. */
    fun copied(): String {
        val lines = ArrayDeque<String>()
        var size = 0
        for (item in shown().asReversed()) {
            val line = item.copied() ?: continue
            size += line.length + 1
            if (size > MAX_COPIED) break
            lines.addFirst(line)
        }
        return lines.joinToString("\n")
    }

    companion object {
        const val MAX_ITEMS = 500
        const val MAX_TYPED = 20

        /** Android carries about a megabyte between apps, and a character can take two bytes of it. */
        const val MAX_COPIED = 200_000
    }
}

/** A row as text by itself, or null for what is only the console's word. */
internal fun ConsoleItem.copied(): String? =
    when (this) {
        is ConsoleItem.Message -> {
            val from = entry.source?.let { " (${visibleText(it)})" }.orEmpty()
            "${clockTime(entry.time)} ${entry.level.name} ${wholeText(entry.values)}$from"
        }

        is ConsoleItem.Typed -> {
            "> $text"
        }

        is ConsoleItem.Answer -> {
            "< ${wholeText(listOf(value))}"
        }

        is ConsoleItem.Note -> {
            null
        }
    }

private fun ConsoleFilter.takes(level: ConsoleLevel): Boolean =
    when (this) {
        ConsoleFilter.All -> true
        ConsoleFilter.Errors -> level == ConsoleLevel.Error
        ConsoleFilter.Warnings -> level == ConsoleLevel.Warning
        ConsoleFilter.Logs -> level != ConsoleLevel.Error && level != ConsoleLevel.Warning
    }

/** Whether it says the same from the same place, if at another time. */
private fun ConsoleEntry.isSameAs(other: ConsoleEntry): Boolean =
    action == ConsoleAction.Message && copy(time = other.time) == other
