package org.iloni.fetch.updates

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import java.io.File
import java.security.MessageDigest

/** What identifies an app package: its name, version and signing certificates. */
data class PackageIdentity(
    val packageName: String,
    val versionName: String?,
    val versionCode: Long,
    /** Lowercase hex SHA-256 digests of the certificates that sign the APK's contents. */
    val signerSha256: Set<String>,
)

/** Reads package identities from Android. */
interface PackageInspector {
    /** The installed app, Fetch itself. */
    fun installed(): PackageIdentity

    /** The APK at [file], or null if Android cannot read it as one. */
    fun archive(file: File): PackageIdentity?
}

/** [PackageInspector] over [PackageManager]. */
class AndroidPackageInspector(
    context: Context,
) : PackageInspector {
    private val packageManager = context.packageManager
    private val packageName = context.packageName

    override fun installed(): PackageIdentity =
        identityOf(packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES))
            ?: throw UpdateException(UpdateProblem.SignatureMismatch, "The installed app reports no signer")

    override fun archive(file: File): PackageIdentity? =
        packageManager
            .getPackageArchiveInfo(
                file.absolutePath,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )?.let(::identityOf)

    private fun identityOf(info: PackageInfo): PackageIdentity? {
        val signing = info.signingInfo ?: return null
        val signers = signing.apkContentsSigners.orEmpty()
        if (signers.isEmpty()) return null
        return PackageIdentity(
            packageName = info.packageName,
            versionName = info.versionName,
            versionCode = info.longVersionCode,
            signerSha256 = signers.map { sha256Hex(it.toByteArray()) }.toSet(),
        )
    }
}

/**
 * The checks between a download and the installer, as pure functions. Each throws
 * [UpdateException] naming what did not hold, and the updater discards the file.
 */
object UpdateVerification {
    private val CHECKSUM_LINE = Regex("""([0-9a-fA-F]{64}) [ *](\S+)\s*""")

    /**
     * The digest in a `sha256sum` line for [name]: 64 hex digits, two spaces (or a space and
     * `*`), the file name. A file for another name, or anything else, is refused.
     */
    fun parseChecksum(
        text: String,
        name: String,
    ): String {
        val match =
            CHECKSUM_LINE.matchEntire(text)
                ?: throw UpdateException(UpdateProblem.BadRelease, "Malformed checksum file for $name")
        val (digest, file) = match.destructured
        if (file != name) throw UpdateException(UpdateProblem.BadRelease, "Checksum file is for $file, not $name")
        return digest.lowercase()
    }

    /**
     * Whether [manifest] can update [installed] at all, before anything is downloaded: it must be
     * newer, and signed with the installed app's key (a debug or locally built Fetch never is).
     * Returns false when the release is not newer.
     */
    fun isUpdate(
        manifest: ReleaseManifest,
        installed: PackageIdentity,
    ): Boolean {
        if (manifest.applicationId != installed.packageName) {
            throw UpdateException(UpdateProblem.PackageMismatch, "Release is for ${manifest.applicationId}")
        }
        if (manifest.versionCode <= installed.versionCode) return false
        if (manifest.signingCertSha256 !in installed.signerSha256) {
            throw UpdateException(UpdateProblem.SignatureMismatch, "Release is signed with another key")
        }
        return true
    }

    /**
     * Fails unless the downloaded APK is exactly the release's: the size and SHA-256 that both
     * `fetch-release.json` and the `.sha256` file publish, the installed app's package, the
     * release's version name and code (above the installed one), and the installed app's
     * signing certificates.
     */
    fun verifyApk(
        manifest: ReleaseManifest,
        apk: ReleaseApk,
        publishedChecksum: String,
        downloadedSize: Long,
        downloadedSha256: String,
        downloaded: PackageIdentity?,
        installed: PackageIdentity,
    ) {
        verifyDigest(apk, publishedChecksum, downloadedSize, downloadedSha256)
        verifyPackage(manifest, apk, downloaded, installed)
    }

    /**
     * The file checks, run before Android parses the download: its size and SHA-256 must be what
     * both the release description and the `.sha256` file publish.
     */
    fun verifyDigest(
        apk: ReleaseApk,
        publishedChecksum: String,
        downloadedSize: Long,
        downloadedSha256: String,
    ) {
        if (!sameDigest(publishedChecksum, apk.sha256)) {
            throw UpdateException(UpdateProblem.BadRelease, "The checksum file and the release description disagree")
        }
        if (downloadedSize != apk.size || !sameDigest(downloadedSha256, apk.sha256)) {
            throw UpdateException(UpdateProblem.ChecksumMismatch, "Downloaded ${apk.name} is not the published file")
        }
    }

    /**
     * The package checks: [downloaded] (as Android reads the APK) must be the installed app's
     * package at the release's version, newer than [installed], signed with the same key.
     */
    fun verifyPackage(
        manifest: ReleaseManifest,
        apk: ReleaseApk,
        downloaded: PackageIdentity?,
        installed: PackageIdentity,
    ) {
        if (downloaded == null) throw UpdateException(UpdateProblem.PackageMismatch, "Android cannot read ${apk.name}")
        if (downloaded.packageName != installed.packageName || downloaded.packageName != manifest.applicationId) {
            throw UpdateException(UpdateProblem.PackageMismatch, "${apk.name} is ${downloaded.packageName}")
        }
        if (downloaded.versionName != manifest.version.toString() || downloaded.versionCode != manifest.versionCode) {
            throw UpdateException(
                UpdateProblem.VersionMismatch,
                "${apk.name} is ${downloaded.versionName} (${downloaded.versionCode}), not ${manifest.version}",
            )
        }
        if (downloaded.versionCode <= installed.versionCode) {
            throw UpdateException(
                UpdateProblem.VersionMismatch,
                "${apk.name} would not upgrade ${installed.versionCode}",
            )
        }
        if (downloaded.signerSha256.isEmpty() ||
            downloaded.signerSha256 != installed.signerSha256 ||
            manifest.signingCertSha256 !in downloaded.signerSha256
        ) {
            throw UpdateException(UpdateProblem.SignatureMismatch, "${apk.name} is signed with another key")
        }
    }

    private fun sameDigest(
        a: String,
        b: String,
    ): Boolean = MessageDigest.isEqual(a.lowercase().toByteArray(), b.lowercase().toByteArray())
}

/** Lowercase hex SHA-256 of [file]. */
fun sha256Of(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(DIGEST_BUFFER)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().toHex()
}

internal fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

private const val DIGEST_BUFFER = 64 * 1024
