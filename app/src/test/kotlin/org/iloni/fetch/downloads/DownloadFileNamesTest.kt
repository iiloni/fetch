package org.iloni.fetch.downloads

import org.iloni.fetch.core.engine.DownloadRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadFileNamesTest {
    private fun sanitize(
        name: String,
        type: String = DownloadRequest.DEFAULT_MIME_TYPE,
    ) = sanitizeFileName(name, type, TestFileTypes)

    @Test
    fun aPlainNameIsKept() {
        assertEquals("report.pdf", sanitize("report.pdf", "application/pdf"))
    }

    @Test
    fun foldersAreDropped() {
        assertEquals("passwd", sanitize("../../etc/passwd"))
        assertEquals("evil.txt", sanitize("C:\\Windows\\evil.txt"))
    }

    @Test
    fun controlAndReservedCharactersGo() {
        assertEquals("a_b_c.txt", sanitize("a:b?c.txt"))
        assertEquals("tab.txt", sanitize("t\u0000a\u0009b.txt"))
        assertEquals("_quoted_.txt", sanitize("\"quoted\".txt"))
    }

    @Test
    fun invisibleFormattingCannotDisguiseTheExtension() {
        assertEquals("photogpj.apk", sanitize("photo\u202Egpj.apk"))
        assertEquals("ab.txt", sanitize("a\u200Bb\u2066.txt"))
    }

    @Test
    fun leadingAndTrailingDotsAndSpacesGo() {
        assertEquals("hidden", sanitize(" .hidden. "))
    }

    @Test
    fun anEmptyOrDotOnlyNameFallsBack() {
        assertEquals(DownloadRequest.FALLBACK_FILE_NAME, sanitize(""))
        assertEquals(DownloadRequest.FALLBACK_FILE_NAME, sanitize(".."))
        assertEquals(DownloadRequest.FALLBACK_FILE_NAME, sanitize("folder/"))
    }

    @Test
    fun aNameWithoutAnExtensionGetsOneForItsType() {
        assertEquals("invoice.pdf", sanitize("invoice", "application/pdf"))
        assertEquals("download.png", sanitize("", "image/png"))
        assertEquals("blob", sanitize("blob"))
        assertEquals("unknown", sanitize("unknown", "application/x-nothing"))
    }

    @Test
    fun aLongNameIsCutToTheLimitKeepingItsExtension() {
        val name = sanitize("é".repeat(300) + ".pdf", "application/pdf")

        assertTrue(name.endsWith(".pdf"))
        assertTrue(name.toByteArray().size <= MAX_FILE_NAME_BYTES)
        assertTrue("whole characters only", name.dropLast(4).all { it == 'é' })
    }

    @Test
    fun aBinaryTypeIsGuessedFromTheExtension() {
        assertEquals("application/pdf", resolveMimeType(DownloadRequest.DEFAULT_MIME_TYPE, "a.PDF", TestFileTypes))
        assertEquals("text/csv", resolveMimeType("text/csv", "a.pdf", TestFileTypes))
        assertEquals(DownloadRequest.DEFAULT_MIME_TYPE, resolveMimeType("", "a.zzz", TestFileTypes))
    }

    @Test
    fun extensions() {
        assertEquals("gz", extensionOf("a.tar.gz"))
        assertNull(extensionOf(".bashrc"))
        assertNull(extensionOf("trailing."))
        assertNull(extensionOf("none"))
    }
}
