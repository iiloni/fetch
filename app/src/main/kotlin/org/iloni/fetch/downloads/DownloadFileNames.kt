package org.iloni.fetch.downloads

import android.webkit.MimeTypeMap
import org.iloni.fetch.core.engine.DownloadRequest
import java.util.Locale

/** File types by extension and back; [Android] is the platform's table. */
interface FileTypes {
    fun extensionFor(mimeType: String): String?

    fun mimeTypeFor(extension: String): String?

    object Android : FileTypes {
        override fun extensionFor(mimeType: String): String? =
            MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)

        override fun mimeTypeFor(extension: String): String? =
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
    }
}

/**
 * A name the site suggested made safe to save in the Downloads folder: no folders, control
 * or invisible formatting characters, or characters file systems refuse, no leading dot (a hidden file) or trailing
 * dot, an extension for its type when it had none, and at most [MAX_FILE_NAME_BYTES] bytes
 * with the extension kept. An unusable name becomes [DownloadRequest.FALLBACK_FILE_NAME].
 */
fun sanitizeFileName(
    raw: String,
    mimeType: String,
    types: FileTypes = FileTypes.Android,
): String {
    val lastSegment = raw.substringAfterLast('/').substringAfterLast('\\')
    var name = cleaned(lastSegment).ifEmpty { DownloadRequest.FALLBACK_FILE_NAME }
    if (extensionOf(name) == null && mimeType != DownloadRequest.DEFAULT_MIME_TYPE) {
        types.extensionFor(mimeType)?.let { name = "$name.$it" }
    }
    return truncate(name)
}

/**
 * The name a file called [current] gets when the user types [typed] for it, made as safe as [sanitizeFileName]
 * does, or null if nothing is left to call it. It keeps its extension unless the user typed another: a number or
 * several words after a dot ("Report 1.2", "Dr. No") are more of the name.
 */
fun renamedFileName(
    typed: String,
    current: String,
): String? {
    val extension = typeOf(current)
    val name = cleaned(typed.replace('/', '_').replace('\\', '_'))
    // ".pdf" is what is left of a name that was taken out.
    val isOnlyExtension = typed.trim().startsWith('.') && name.equals(extension, ignoreCase = true)
    if (name.isEmpty() || isOnlyExtension) return null
    val chosen = extensionOf(name)
    val isNumbered = extension?.all(Char::isDigit) == true
    val isMeant =
        chosen != null &&
            (
                chosen.equals(extension, ignoreCase = true) ||
                    (chosen.none(Char::isWhitespace) && (isNumbered || !chosen.all(Char::isDigit)))
            )
    return truncate(if (extension == null || isMeant) name else "$name.$extension")
}

/**
 * The extension of [name] if it is one, and not more of the name ("Dr. No", "Report 1.2"). The parts of a split
 * archive are numbered in three digits: "backup.001".
 */
private fun typeOf(name: String): String? =
    extensionOf(name)?.takeUnless { it.any(Char::isWhitespace) || (it.length != 3 && it.all(Char::isDigit)) }

/** How much of [name] comes before what tells its type: the part to type over in a new name. */
internal fun baseLengthOf(name: String): Int {
    val extension = typeOf(name) ?: return name.length
    // "backup.tar.gz" is one type in two parts.
    return name.dropLast(extension.length + 1).let { if (it.length > TAR.length) it.removeSuffix(TAR) else it }.length
}

/** [text] without what cannot or should not be in a file's name. May be empty. */
private fun cleaned(text: String): String =
    buildString {
        for (char in text) {
            when {
                char.code < 0x20 || char.code == 0x7f -> Unit

                // Bidirectional overrides and other invisible marks could disguise the extension.
                Character.getType(char) == Character.FORMAT.toInt() -> Unit

                char in RESERVED -> append('_')

                else -> append(char)
            }
        }
    }.trim { it.isWhitespace() || it == '.' }

/**
 * The type to record for a file: the response's, unless it only said "binary", in which case
 * the name's extension may know better.
 */
fun resolveMimeType(
    mimeType: String,
    fileName: String,
    types: FileTypes = FileTypes.Android,
): String {
    if (mimeType.isNotBlank() && mimeType != DownloadRequest.DEFAULT_MIME_TYPE) return mimeType
    return extensionOf(fileName)?.let { types.mimeTypeFor(it.lowercase(Locale.ROOT)) }
        ?: DownloadRequest.DEFAULT_MIME_TYPE
}

/** The extension after the last dot, or null for none (`.bashrc` has none). */
internal fun extensionOf(name: String): String? {
    val dot = name.lastIndexOf('.')
    if (dot <= 0 || dot == name.lastIndex) return null
    return name.substring(dot + 1)
}

private fun truncate(name: String): String {
    if (name.toByteArray().size <= MAX_FILE_NAME_BYTES) return name
    val extension = extensionOf(name)?.takeIf { it.toByteArray().size < MAX_EXTENSION_BYTES }
    val suffix = extension?.let { ".$it" }.orEmpty()
    val base = if (extension == null) name else name.dropLast(suffix.length)
    val budget = MAX_FILE_NAME_BYTES - suffix.toByteArray().size
    val kept = StringBuilder()
    var used = 0
    var index = 0
    while (index < base.length) {
        // Whole code points only, so a cut never splits a character.
        val codePoint = base.codePointAt(index)
        val chars = String(Character.toChars(codePoint))
        val size = chars.toByteArray().size
        if (used + size > budget) break
        kept.append(chars)
        used += size
        index += Character.charCount(codePoint)
    }
    return kept.toString().trimEnd { it.isWhitespace() || it == '.' } + suffix
}

/** Leaves room under the common 255-byte limit for the system's " (1)" on a duplicate. */
const val MAX_FILE_NAME_BYTES = 200
private const val MAX_EXTENSION_BYTES = 16
private const val TAR = ".tar"
private val RESERVED = setOf('"', '*', ':', '<', '>', '?', '|')
