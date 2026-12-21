package org.iloni.fetch.updates

/**
 * A release's notes as the app shows them: the changelog `scripts/release.py` writes, without
 * its Markdown, links, issue keys, the folded "Other changes" and the release details the
 * workflow appends, which are for GitHub's page rather than for someone deciding to update.
 */
data class ReleaseNotes(
    val intro: String?,
    val sections: List<Section>,
) {
    data class Section(
        val title: String,
        val items: List<Item>,
    )

    /** One change: its `scope`, if it has one, and what it does. */
    data class Item(
        val scope: String?,
        val text: String,
    )

    val isEmpty: Boolean get() = intro == null && sections.isEmpty()

    companion object {
        private val HEADING = Regex("""^(#{1,6})\s+(.*)$""")
        private val BULLET = Regex("""^[-*]\s+(.*)$""")
        private val SCOPE = Regex("""^\*\*([^*]+?):\*\*\s*(.*)$""")
        private val CONVENTIONAL = Regex("""^([a-z]+)(?:\(([^)]+)\))?!?:\s+(.*)$""")

        // A trailing reference to the PR or commit: `([#15](https://…))` or `([abc1234](…))`.
        private val REFERENCE = Regex("""\s*\(\[[^\]]*]\([^)]*\)\)\s*$""")
        private val ISSUE_KEY = Regex("""\s*\([A-Z][A-Z0-9]*-\d+\)""")
        private val LINK = Regex("""\[([^\]]*)]\([^)]*\)""")
        private val EMPHASIS = Regex("""\*\*|__|`""")

        /** Reads [markdown]; anything it does not recognize is left out rather than shown raw. */
        fun parse(markdown: String?): ReleaseNotes {
            if (markdown.isNullOrBlank()) return ReleaseNotes(null, emptyList())
            var intro: String? = null
            val sections = mutableListOf<Section>()
            var title: String? = null
            var items = mutableListOf<Item>()
            var folded = false

            fun closeSection() {
                val current = title
                if (current != null && items.isNotEmpty()) sections += Section(current, items)
                title = null
                items = mutableListOf()
            }

            for (raw in markdown.lineSequence()) {
                val line = raw.trim()
                when {
                    folded -> {
                        if (line.startsWith("</details>")) folded = false
                    }

                    line.startsWith("<details") -> {
                        closeSection()
                        folded = !line.contains("</details>")
                    }

                    line.isEmpty() || line.startsWith("<") -> {
                        Unit
                    }

                    else -> {
                        val heading = HEADING.matchEntire(line)
                        val bullet = BULLET.matchEntire(line)
                        when {
                            // `##` starts the workflow's release details: the changelog is over.
                            heading != null && heading.groupValues[1].length <= 2 -> {
                                break
                            }

                            heading != null -> {
                                closeSection()
                                title = inline(heading.groupValues[2])
                            }

                            // An indented bullet is a note under the change above it, such as a
                            // breaking change's; the page lists the changes themselves.
                            bullet != null -> {
                                if (title != null &&
                                    !raw[0].isWhitespace()
                                ) {
                                    item(bullet.groupValues[1])?.let(items::add)
                                }
                            }

                            line.startsWith("**Full changelog") -> {
                                Unit
                            }

                            intro == null && title == null && sections.isEmpty() -> {
                                intro =
                                    inline(line).ifBlank { null }
                            }
                        }
                    }
                }
            }
            closeSection()
            return ReleaseNotes(intro, sections)
        }

        private fun item(text: String): Item? {
            val bare = text.replace(REFERENCE, "")
            val scoped = SCOPE.matchEntire(bare)
            if (scoped != null) {
                return Item(inline(scoped.groupValues[1]), sentence(inline(scoped.groupValues[2])))
                    .takeIf { it.text.isNotBlank() }
            }
            val cleaned = inline(bare)
            val conventional = CONVENTIONAL.matchEntire(cleaned)
            val item =
                if (conventional != null) {
                    Item(conventional.groupValues[2].ifBlank { null }, sentence(conventional.groupValues[3]))
                } else {
                    Item(null, sentence(cleaned))
                }
            return item.takeIf { it.text.isNotBlank() }
        }

        private fun inline(text: String): String =
            text
                .replace(LINK) { it.groupValues[1] }
                .replace(ISSUE_KEY, "")
                .replace(EMPHASIS, "")
                .trim()

        private fun sentence(text: String): String = text.trim().replaceFirstChar { it.uppercaseChar() }
    }
}
