package org.iloni.fetch.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageImageTest {
    @Test
    fun anImageKeepsItsAddressDescriptionAndPage() {
        val image = pageImageOf(" https://example.com/a.png ", " A\n  cat ", PAGE)!!
        assertEquals(PageImage("https://example.com/a.png", "A cat", PAGE), image)
        assertTrue(image.isWeb)
    }

    @Test
    fun anImageInsideItsPageHasNoAddressForOthers() {
        for (uri in listOf("data:image/png;base64,AAAA", "blob:https://example.com/1", "DATA:image/gif,x")) {
            assertFalse(uri, pageImageOf(uri, null, PAGE)!!.isWeb)
        }
    }

    @Test
    fun nothingOnTheDeviceOrInTheEngineIsAnImage() {
        for (uri in listOf(
            null,
            "",
            "file:///sdcard/a.png",
            "content://media/1",
            "moz-extension://1/a.png",
            "chrome://branding/a.png",
            "resource://android/a.png",
            "jar:file:///a!/b.png",
            "about:logo",
            "javascript:1",
            "ftp://example.com/a.png",
            "a.png",
        )) {
            assertNull("$uri", pageImageOf(uri, "text", PAGE))
        }
    }

    @Test
    fun formatsAreToldByTheirFirstBytes() {
        val files =
            mapOf(
                bytes(0xFF, 0xD8, 0xFF, 0xE0) to ImageFormat.Jpeg,
                bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0) to ImageFormat.Png,
                "GIF89a".toByteArray() to ImageFormat.Gif,
                "RIFF1234WEBPVP8 ".toByteArray() to ImageFormat.WebP,
                box("avif", "mif1") to ImageFormat.Avif,
                box("mif1", "avif") to ImageFormat.Avif,
                box("heic", "mif1") to ImageFormat.Heic,
                "BM1234".toByteArray() + ByteArray(8) to ImageFormat.Bmp,
                bytes(0, 0, 1, 0, 1, 0) + ByteArray(30) to ImageFormat.Icon,
                bytes(0x49, 0x49, 0x2A, 0) to ImageFormat.Tiff,
                "<svg xmlns='http://www.w3.org/2000/svg'/>".toByteArray() to ImageFormat.Svg,
                "\uFEFF<?xml version='1.0'?>\n<!-- a <b> --><svg>".toByteArray() to ImageFormat.Svg,
                "<!DOCTYPE svg PUBLIC \"-//W3C//DTD SVG 1.1//EN\" \"a.dtd\"><svg >".toByteArray() to ImageFormat.Svg,
            )
        for ((head, format) in files) assertEquals(format, ImageFormat.of(head))

        val entities = (1..40).joinToString("\n") { "<!ENTITY ns_$it \"http://ns.example.com/$it.0/\">" }
        val doctype = "<!DOCTYPE svg PUBLIC \"a\" \"b\" [\n$entities\n]>"
        val exported = "<?xml version=\"1.0\"?>\n<!-- Generator -->\n$doctype\n<svg/>"
        assertTrue("longer than most", exported.length > 1_024)
        assertEquals(ImageFormat.Svg, ImageFormat.of(exported.toByteArray().copyOf(ImageFormat.HEAD_BYTES)))
    }

    @Test
    fun whatIsNoImageHasNoFormat() {
        for (head in listOf(
            "",
            "BMW is a car maker",
            "<!doctype html><title>Sign in</title><svg></svg>",
            "<html><svg>",
            "<svgx>",
            "%PDF-1.7",
            "PK\u0003\u0004",
            "{}",
        )) {
            assertNull(head, ImageFormat.of(head.toByteArray()))
        }
        assertNull("a video", ImageFormat.of(box("isom", "mp42")))
        assertNull(ImageFormat.of(bytes(0, 0, 0)))
    }

    @Test
    fun aFileIsNamedForWhatItIs() {
        val names =
            mapOf(
                "cat.png" to "cat.png",
                "cat.PNG" to "cat.PNG",
                "cat.jpg" to "cat.png",
                "photo.php" to "photo.php.png",
                "setup.apk" to "setup.apk.png",
                "photo" to "photo.png",
                "" to "image.png",
                ".jpg" to "image.png",
                DownloadRequest.FALLBACK_FILE_NAME to "image.png",
            )
        for ((suggested, name) in names) assertEquals(name, imageFileName(suggested, ImageFormat.Png))
        assertEquals("cat.jpeg", imageFileName("cat.jpeg", ImageFormat.Jpeg))
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun box(
        major: String,
        vararg others: String,
    ) = bytes(0, 0, 0, 16 + 4 * others.size) + "ftyp$major".toByteArray() + ByteArray(4) +
        others.joinToString("").toByteArray()

    private companion object {
        const val PAGE = "https://example.com/"
    }
}
