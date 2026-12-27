package org.iloni.fetch.ui.devconsole

import org.iloni.fetch.core.engine.ConsoleValue
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * A page's text as it may be shown and copied: what would not be seen, or would turn the text around it, is written out,
 * so that nothing reads as something else than it is.
 */
internal fun visibleText(text: String): String {
    if (text.none(::isHidden)) return text
    return buildString(text.length + HIDDEN_ROOM) {
        for (char in text) {
            when {
                !isHidden(char) -> {
                    append(char)
                }

                // A line's end, as some servers send it.
                char == '\r' -> {
                    Unit
                }

                else -> {
                    append("<U+")
                        .append(
                            char.code
                                .toString(16)
                                .uppercase()
                                .padStart(4, '0'),
                        ).append('>')
                }
            }
        }
    }
}

internal fun isHidden(char: Char): Boolean =
    when (char) {
        '\n', '\t' -> false

        // Those that turn the reading direction, and marks with nothing to see. The joiners stay, as emoji need them.
        '\u061C', '\u200B', '\u200E', '\u200F', '\u2028', '\u2029', '\u2060', '\uFEFF' -> true

        else -> char.isISOControl() || char in '\u202A'..'\u202E' || char in '\u2066'..'\u2069'
    }

/** What was logged, on as few lines as it has itself. */
internal fun summary(values: List<ConsoleValue>): String =
    visibleText(values.joinToString(" ") { it.brief(isInside = false) })

/** What was logged with all that is known of it, each property on a line of its own. */
internal fun wholeText(values: List<ConsoleValue>): String {
    val text = StringBuilder()
    values.forEachIndexed { index, value ->
        // After one that ends with its properties the next would seem to be one of them.
        if (index > 0) text.append(if (values[index - 1].hasMore) '\n' else ' ')
        text.append(value.shown(isInside = false))
        value.appendProperties(text, level = 1)
    }
    return visibleText(text.toString())
}

private fun ConsoleValue.appendProperties(
    text: StringBuilder,
    level: Int,
) {
    for (property in properties) {
        text.append('\n').append(INDENT.repeat(level))
        text.append(property.name).append(": ").append(property.value.shown(isInside = true))
        property.value.appendProperties(text, level + 1)
    }
    if (omitted > 0) {
        text
            .append('\n')
            .append(INDENT.repeat(level))
            .append("… +")
            .append(omitted)
    }
}

private val ConsoleValue.hasMore: Boolean get() = properties.isNotEmpty() || omitted > 0

/** A text among other values is told from them by its quotes. */
private fun ConsoleValue.shown(isInside: Boolean): String =
    if (isInside && kind == ConsoleValue.Kind.String) "\"$text\"" else text

private fun ConsoleValue.brief(isInside: Boolean): String {
    if (!hasMore || isInside) return shown(isInside)
    val isArray = kind == ConsoleValue.Kind.Array
    val inside =
        properties.take(BRIEF_PROPERTIES).map {
            val value = it.value.brief(isInside = true)
            if (isArray) value else "${it.name}: $value"
        } + listOfNotNull("…".takeIf { omitted > 0 || properties.size > BRIEF_PROPERTIES })
    val list = inside.joinToString(", ")
    return when {
        isArray -> "$text [$list]"
        text == "Object" -> "{$list}"
        else -> "$text {$list}"
    }
}

/** When something was logged, in the device's time. */
internal fun clockTime(time: Long): String = CLOCK.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
private const val INDENT = "  "
private const val BRIEF_PROPERTIES = 5
private const val HIDDEN_ROOM = 32
