package org.iloni.fetch.core.engine

/**
 * What the user held a finger on (or right-clicked) in a page: a link, an image, or an image that is
 * a link, which has both. Never neither.
 */
data class PageHold(
    val link: PageLink? = null,
    val image: PageImage? = null,
    /** Where the finger was, in the window's pixels. */
    val x: Float = 0f,
    val y: Float = 0f,
)

/** An image in a page. The page wrote it: its address is data, never trusted. */
data class PageImage(
    /** The full address: `http`, `https`, `data:` (which holds the picture) or `blob:` (the page does). */
    val url: String,
    /** The page's description of it; empty when it has none. */
    val text: String = "",
    /** The page it was held in, which decides what a request for it may carry. */
    val pageUrl: String = "",
    /** It is in a frame of another site there, which gave its address, not the page. */
    val isInForeignFrame: Boolean = false,
) {
    /** Whether the address means anything outside its page. */
    val isWeb: Boolean get() = LinkKind.of(url) == LinkKind.Web
}

/**
 * The image at [uri], or null when Fetch has no business with its address: none at all, or one on
 * this device or inside the engine (`file:`, `content:`, `moz-extension:`, `chrome:`).
 */
internal fun pageImageOf(
    uri: String?,
    text: String?,
    pageUrl: String,
    isInForeignFrame: Boolean = false,
): PageImage? {
    val url = uri?.trim().orEmpty()
    if (schemeOf(url) !in IMAGE_SCHEMES) return null
    return PageImage(url, heldText(text), pageUrl, isInForeignFrame)
}

private val IMAGE_SCHEMES = setOf("http", "https", "data", "blob")

/** What came of asking for a [PageImage]'s picture ([EngineSession.loadImage]). */
sealed interface PageImageResult {
    /**
     * It is an image and it is arriving. The type and the name's extension are those of its own first
     * bytes, whatever the page or its server called it. Whoever gets [request] saves or closes it.
     */
    data class Loaded(
        val request: DownloadRequest,
    ) : PageImageResult

    data class Failed(
        val problem: ImageProblem,
    ) : PageImageResult
}

enum class ImageProblem {
    /** No answer: offline, too slow, or a `blob:` its page has let go of. */
    Unreachable,

    /** The site would not send it, or it is at an address Fetch does not ask. */
    Refused,

    /** Something else came, such as a sign-in page. */
    NotAnImage,

    /** More than Fetch handles at once. */
    TooLarge,
}

/** The kinds of image there are to recognize, by what a file starts with. */
internal enum class ImageFormat(
    val mimeType: String,
    /** The usual extension first. */
    vararg val extensions: String,
) {
    Jpeg("image/jpeg", "jpg", "jpeg", "jpe", "jfif"),
    Png("image/png", "png", "apng"),
    Gif("image/gif", "gif"),
    WebP("image/webp", "webp"),
    Avif("image/avif", "avif", "avifs"),
    Heic("image/heic", "heic", "heif"),
    Bmp("image/bmp", "bmp", "dib"),
    Icon("image/x-icon", "ico", "cur"),
    Tiff("image/tiff", "tiff", "tif"),
    JpegXl("image/jxl", "jxl"),
    Svg("image/svg+xml", "svg"),
    ;

    companion object {
        /** How much of a file [of] wants to see: an SVG may have a license and a long DOCTYPE in front. */
        const val HEAD_BYTES = 8 * 1_024

        /** The format of a file that starts with [head], or null when it is no image. */
        fun of(head: ByteArray): ImageFormat? =
            when {
                head.has(0, 0xFF, 0xD8, 0xFF) -> Jpeg

                head.has(0, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A) -> Png

                head.has(0, 'G', 'I', 'F', '8') -> Gif

                head.has(0, 'R', 'I', 'F', 'F') && head.has(8, 'W', 'E', 'B', 'P') -> WebP

                head.has(4, 'f', 't', 'y', 'p') -> ofBrands(head)

                // Two letters could start any text; the reserved zeros behind the size could not.
                head.has(0, 'B', 'M') && head.has(6, 0, 0, 0, 0) -> Bmp

                (head.has(0, 0, 0, 1, 0) || head.has(0, 0, 0, 2, 0)) && head.size > ICON_HEAD_BYTES -> Icon

                head.has(0, 'I', 'I', 0x2A, 0) || head.has(0, 'M', 'M', 0, 0x2A) -> Tiff

                head.has(0, 0xFF, 0x0A) || head.has(0, 0, 0, 0, 0x0C, 'J', 'X', 'L', ' ') -> JpegXl

                isSvg(head) -> Svg

                else -> null
            }

        /** AVIF and HEIC share a container, a video's too, which lists what it is made for. */
        private fun ofBrands(head: ByteArray): ImageFormat? {
            val size = (0..3).fold(0) { size, at -> (size shl 8) or (head[at].toInt() and 0xFF) }
            val end = size.coerceIn(0, head.size)
            // The major brand, then its version, then the others it goes by.
            val brands =
                (8..end - 4 step 4).filter { it != 12 }.map { String(head, it, 4, Charsets.ISO_8859_1) }
            return when {
                brands.any { it == "avif" || it == "avis" } -> Avif
                brands.any { it in HEIC_BRANDS } -> Heic
                else -> null
            }
        }

        private fun isSvg(head: ByteArray): Boolean {
            val text = String(head, Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
            val start = SVG_ROOT.find(text)?.range?.first ?: return false
            // Only what may stand before a root element, so a web page with a drawing in it is none.
            return text.substring(0, start).replace(XML_PROLOG, "").isBlank()
        }

        private val HEIC_BRANDS = setOf("heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1")
        private val SVG_ROOT = Regex("<(?:[A-Za-z_][\\w.-]*:)?svg[\\s>/]")
        private val XML_PROLOG =
            Regex("<\\?.*?\\?>|<!--.*?-->|<!DOCTYPE\\s+svg[^>\\[]*(?:\\[.*?])?\\s*>", RegexOption.DOT_MATCHES_ALL)

        /** A directory of icons and its first entry. */
        private const val ICON_HEAD_BYTES = 21
    }
}

/** Whether [bytes], numbers or ASCII characters, are at [offset]. */
private fun ByteArray.has(
    offset: Int,
    vararg bytes: Any,
): Boolean =
    size >= offset + bytes.size &&
        bytes.indices.all { index ->
            val wanted = bytes[index].let { if (it is Char) it.code else it as Int }
            this[offset + index] == wanted.toByte()
        }

/**
 * [suggested] as the name of a file in [format]: its extension is the format's own, in place of
 * another image's, or after anything else the address ended in (`photo.php`).
 */
internal fun imageFileName(
    suggested: String,
    format: ImageFormat,
): String {
    val name = suggested.trim().takeUnless { it.isEmpty() || it == DownloadRequest.FALLBACK_FILE_NAME } ?: "image"
    val extension = name.substringAfterLast('.', "").lowercase()
    val base =
        when {
            extension in format.extensions -> return name
            ImageFormat.entries.any { extension in it.extensions } -> name.dropLast(extension.length + 1)
            else -> name
        }
    return "${base.ifEmpty { "image" }}.${format.extensions.first()}"
}
