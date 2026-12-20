package org.iloni.fetch.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineDownloadsTest {
    @Test
    fun aQuotedFilenameIsTaken() {
        assertEquals(
            "report 2026.pdf",
            downloadFileName("attachment; filename=\"report 2026.pdf\"", "https://example.com/get?id=1"),
        )
    }

    @Test
    fun anUnquotedFilenameIsTaken() {
        assertEquals("a.zip", downloadFileName("attachment; filename=a.zip", "https://example.com/x"))
    }

    @Test
    fun escapedQuotesInsideAFilenameAreKept() {
        assertEquals(
            "say \"hi\".txt",
            downloadFileName("attachment; filename=\"say \\\"hi\\\".txt\"", "https://example.com/x"),
        )
    }

    @Test
    fun anExtendedFilenameWinsOverThePlainOne() {
        assertEquals(
            "€ rates.pdf",
            downloadFileName(
                "attachment; filename=\"EURO rates.pdf\"; filename*=UTF-8''%E2%82%AC%20rates.pdf",
                "https://example.com/x",
            ),
        )
    }

    @Test
    fun theExtendedFilenameMayComeFirstAndUseAnotherCharset() {
        assertEquals(
            "café.txt",
            downloadFileName("attachment; filename*=ISO-8859-1'fr'caf%E9.txt; filename=cafe.txt", "https://e.com/"),
        )
    }

    @Test
    fun anUnreadableExtendedFilenameFallsBackToThePlainOne() {
        assertEquals(
            "plain.txt",
            downloadFileName("attachment; filename*=NOPE''x.txt; filename=plain.txt", "https://e.com/"),
        )
    }

    @Test
    fun parameterNamesIgnoreCase() {
        assertEquals("A.TXT", downloadFileName("Attachment; FileName=\"A.TXT\"", "https://e.com/"))
    }

    @Test
    fun withoutADispositionTheUrlNamesTheFile() {
        assertEquals("my file.tar.gz", downloadFileName(null, "https://example.com/dl/my%20file.tar.gz?token=abc"))
        assertEquals("a+b.txt", downloadFileName("inline", "https://example.com/a+b.txt"))
    }

    @Test
    fun aMalformedEscapeIsKeptAsWritten() {
        assertEquals("100%done%zz.txt", downloadFileName(null, "https://example.com/100%25done%zz.txt"))
        assertEquals("ends%", downloadFileName("attachment; filename*=UTF-8''ends%", "https://e.com/x"))
    }

    @Test
    fun anAddressWithoutAFileNameGetsTheFallback() {
        assertEquals(DownloadRequest.FALLBACK_FILE_NAME, downloadFileName(null, "https://example.com/"))
        assertEquals(DownloadRequest.FALLBACK_FILE_NAME, downloadFileName("attachment", "blob:https://e.com/1-2"))
        assertEquals(DownloadRequest.FALLBACK_FILE_NAME, downloadFileName("attachment; filename=\"\"", "data:,x"))
    }

    @Test
    fun theTypeLosesItsParameters() {
        assertEquals("text/csv", mimeTypeOf("Text/CSV; charset=UTF-8"))
        assertEquals(DownloadRequest.DEFAULT_MIME_TYPE, mimeTypeOf(null))
        assertEquals(DownloadRequest.DEFAULT_MIME_TYPE, mimeTypeOf("garbage"))
    }

    @Test
    fun aResponseMapsToARequest() {
        val request =
            downloadRequestOf(
                url = "https://cdn.example.com/files/a.pdf",
                responseHeaders =
                    mapOf(
                        "Content-Type" to "application/pdf",
                        "content-length" to "2048",
                        "CONTENT-DISPOSITION" to "attachment; filename=\"Q4.pdf\"",
                    ),
                pageUrl = "https://www.example.com/reports/q4?x=1",
                userAgent = "Mozilla/5.0 Fetch",
                isPrivate = false,
            )

        assertEquals("https://cdn.example.com/files/a.pdf", request.url)
        assertEquals("Q4.pdf", request.fileName)
        assertEquals("application/pdf", request.mimeType)
        assertEquals(2048L, request.contentLength)
        assertEquals(
            mapOf("User-Agent" to "Mozilla/5.0 Fetch", "Referer" to "https://www.example.com/"),
            request.requestHeaders,
        )
        assertFalse(request.isPrivate)
        assertTrue(request.isFetchable)
    }

    @Test
    fun aPrivateTabSendsNoReferer() {
        val request =
            downloadRequestOf(
                url = "https://example.com/a.bin",
                responseHeaders = emptyMap(),
                pageUrl = "https://example.com/page",
                userAgent = "UA",
                isPrivate = true,
            )

        assertEquals(mapOf("User-Agent" to "UA"), request.requestHeaders)
        assertTrue(request.isPrivate)
    }

    @Test
    fun anUnknownOrBadLengthIsUnknown() {
        val bad = downloadRequestOf("https://e.com/a", mapOf("Content-Length" to "-5"), null, null, false)
        val missing = downloadRequestOf("https://e.com/a", emptyMap(), null, null, false)

        assertEquals(DownloadRequest.UNKNOWN_LENGTH, bad.contentLength)
        assertEquals(DownloadRequest.UNKNOWN_LENGTH, missing.contentLength)
        assertTrue(missing.requestHeaders.isEmpty())
    }

    @Test
    fun theRefererNeverLeaksASecurePageToAnInsecureFetch() {
        assertNull(refererFor("https://bank.example/account", "http://cdn.example/a"))
        assertEquals("http://e.com:8080/", refererFor("http://e.com:8080/a/b", "https://cdn.example/a"))
        assertNull(refererFor("about:blank", "https://e.com/a"))
        assertNull(refererFor(null, "https://e.com/a"))
    }

    @Test
    fun onlyWebAddressesAreFetchable() {
        assertFalse(DownloadRequest("blob:https://e.com/1", "a", "text/plain").isFetchable)
        assertFalse(DownloadRequest("data:text/plain,hi", "a", "text/plain").isFetchable)
        assertTrue(DownloadRequest("http://e.com/a", "a", "text/plain").isFetchable)
    }
}
