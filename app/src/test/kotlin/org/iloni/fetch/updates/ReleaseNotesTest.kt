package org.iloni.fetch.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Release notes as `scripts/release.py` and the Release workflow write them, read for the app. */
class ReleaseNotesTest {
    private val published =
        """
        Changes since [0.1.0](https://github.com/iiloni/fetch/releases/tag/v0.1.0).

        ### Features

        - **tabs:** reopen the last closed tab (FET-31) ([#24](https://github.com/iiloni/fetch/pull/24))
        - add `Find in page` to the menu ([4f1c2aa](https://github.com/iiloni/fetch/commit/4f1c2aa))

        ### Breaking changes

        - **data:** move bookmarks to a new table ([#30](https://github.com/iiloni/fetch/pull/30))
          - Old exports no longer import.

        <details><summary>Other changes (2)</summary>

        - chore(engine): bump GeckoView to 146.0 ([#21](https://github.com/iiloni/fetch/pull/21))
        - ci: cache Gradle ([#20](https://github.com/iiloni/fetch/pull/20))

        </details>

        **Full changelog:** https://github.com/iiloni/fetch/compare/v0.1.0...v0.2.0

        ## Release details

        Channel: stable

        Signing certificate SHA-256: `abc`
        """.trimIndent()

    @Test
    fun readsTheChangelogWithoutMarkdownLinksOrIssueKeys() {
        val notes = ReleaseNotes.parse(published)

        assertEquals("Changes since 0.1.0.", notes.intro)
        assertEquals(listOf("Features", "Breaking changes"), notes.sections.map { it.title })
        assertEquals(
            listOf(
                ReleaseNotes.Item("tabs", "Reopen the last closed tab"),
                ReleaseNotes.Item(null, "Add Find in page to the menu"),
            ),
            notes.sections[0].items,
        )
        assertEquals(listOf(ReleaseNotes.Item("data", "Move bookmarks to a new table")), notes.sections[1].items)
    }

    @Test
    fun leavesOutTheFoldedChangesAndTheReleaseDetails() {
        val text = ReleaseNotes.parse(published).toString()

        listOf("GeckoView", "Gradle", "Full changelog", "Channel", "Signing", "http").forEach {
            assertTrue(it, it !in text)
        }
    }

    @Test
    fun conventionalEntriesKeepTheirScope() {
        val notes = ReleaseNotes.parse("### Other\n\n- fix(bar): keep the pill up ([#1](https://x/1))\n- docs: tidy\n")

        assertEquals(
            listOf(ReleaseNotes.Item("bar", "Keep the pill up"), ReleaseNotes.Item(null, "Tidy")),
            notes.sections.single().items,
        )
    }

    @Test
    fun emptyOrMissingNotesAreEmpty() {
        assertTrue(ReleaseNotes.parse(null).isEmpty)
        assertTrue(ReleaseNotes.parse("  \n").isEmpty)
        assertTrue(ReleaseNotes.parse("## Release details\n\nChannel: stable").isEmpty)
        val introOnly = ReleaseNotes.parse("First release.\n")
        assertEquals("First release.", introOnly.intro)
        assertNull(introOnly.sections.firstOrNull())
    }
}
