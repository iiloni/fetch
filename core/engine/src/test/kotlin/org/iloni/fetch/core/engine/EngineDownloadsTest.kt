package org.iloni.fetch.core.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.IOException

@RunWith(AndroidJUnit4::class)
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
                isPrivate = false,
            )

        assertEquals("https://cdn.example.com/files/a.pdf", request.url)
        assertEquals("Q4.pdf", request.fileName)
        assertEquals("application/pdf", request.mimeType)
        assertEquals(2048L, request.contentLength)
        assertEquals("https://www.example.com/reports/q4?x=1", request.pageUrl)
        assertFalse(request.isPrivate)
    }

    @Test
    fun anUnknownOrBadLengthIsUnknown() {
        for (bad in listOf("-5", "-1", "", "10, 10", "10, 12", "1e3")) {
            val request = downloadRequestOf("https://e.com/a", mapOf("Content-Length" to bad), null, false)
            assertEquals(bad, DownloadRequest.UNKNOWN_LENGTH, request.contentLength)
        }
        val missing = downloadRequestOf("https://e.com/a", emptyMap(), null, false)

        assertEquals(DownloadRequest.UNKNOWN_LENGTH, missing.contentLength)
    }

    @Test
    fun aCompressedResponsesLengthIsNotTheFiles() {
        fun lengthWith(encoding: String) =
            downloadRequestOf(
                "https://e.com/a",
                mapOf("Content-Length" to "10", "Content-Encoding" to encoding),
                null,
                false,
            ).contentLength

        for (encoding in listOf("gzip", "GZIP", "br", "zstd", "deflate, gzip", "aws-chunked")) {
            assertEquals(encoding, DownloadRequest.UNKNOWN_LENGTH, lengthWith(encoding))
        }
        assertEquals(10L, lengthWith("identity"))
    }

    @Test
    fun aDataAddressKnowsItsTypeWithoutHeaders() {
        fun typeOf(url: String) = downloadRequestOf(url, emptyMap(), null, false).mimeType

        assertEquals("text/csv", typeOf("data:text/csv;charset=utf-8,a%2Cb"))
        assertEquals(DownloadRequest.DEFAULT_MIME_TYPE, typeOf("data:,hi"))
    }

    @Test
    fun aDownloadIsFromItsOwnHostOrElseThePages() {
        fun hostOf(
            url: String,
            pageUrl: String? = "https://www.page.example/a",
        ) = DownloadRequest(url, "a", "text/plain", pageUrl = pageUrl).sourceHost

        assertEquals("cdn.example", hostOf("https://www.cdn.example/a"))
        assertEquals("maker.example", hostOf("blob:https://maker.example/1-2"))
        assertEquals("a sandboxed page's", "page.example", hostOf("blob:null/1-2"))
        assertEquals("page.example", hostOf("data:text/plain,https://fake.example/"))
        assertNull(hostOf("data:text/plain,hi", pageUrl = "about:blank"))
        assertNull(hostOf("data:text/plain,hi", pageUrl = null))
    }

    @Test
    fun closingARequestClosesItsBodyWhateverHappens() {
        var closes = 0
        val body =
            object : ByteArrayInputStream(ByteArray(0)) {
                override fun close() {
                    closes++
                    throw IOException("already gone")
                }
            }

        DownloadRequest("https://e.com/a", "a", "text/plain", body = body).close()
        DownloadRequest("https://e.com/a", "a", "text/plain").close()

        assertEquals(1, closes)
    }
}
