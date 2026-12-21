package org.iloni.fetch.updates

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The checks between a downloaded APK and the installer. */
@RunWith(AndroidJUnit4::class) // org.json is Android's.
class UpdateVerificationTest {
    private val bytes = "arm64".toByteArray()
    private val manifest = parsedManifest()
    private val apk = manifest.apks.first { it.abi == "arm64-v8a" }
    private val installed = identity(versionName = "0.1.0", versionCode = 1_200_000_005)
    private val downloaded = identity()

    @Test
    fun readsSha256sumLines() {
        val digest = sha256(bytes)

        assertEquals(digest, UpdateVerification.parseChecksum("$digest  ${apk.name}\n", apk.name))
        assertEquals(digest, UpdateVerification.parseChecksum("${digest.uppercase()} *${apk.name}", apk.name))
        listOf(
            "$digest  fetch-0.2.0-universal.apk\n",
            "${digest.drop(1)}  ${apk.name}\n",
            "$digest  ${apk.name}\n$digest  other.apk\n",
            "",
            "$digest${apk.name}",
        ).forEach { text ->
            val error = assertThrows(UpdateException::class.java) { UpdateVerification.parseChecksum(text, apk.name) }
            assertEquals(UpdateProblem.BadRelease, error.problem)
        }
    }

    @Test
    fun theReleasesOwnApkPasses() {
        verify()
    }

    @Test
    fun aChecksumFileThatDisagreesWithTheDescriptionIsRefused() {
        assertProblem(UpdateProblem.BadRelease) { verify(publishedChecksum = sha256("other".toByteArray())) }
    }

    @Test
    fun aDownloadWithAnotherDigestOrSizeIsRefused() {
        assertProblem(UpdateProblem.ChecksumMismatch) { verify(downloadedSha256 = sha256("tampered".toByteArray())) }
        assertProblem(UpdateProblem.ChecksumMismatch) { verify(downloadedSize = apk.size + 1) }
    }

    @Test
    fun anotherPackageIsRefused() {
        assertProblem(
            UpdateProblem.PackageMismatch,
        ) { verify(downloaded = downloaded.copy(packageName = "com.example.evil")) }
        assertProblem(UpdateProblem.PackageMismatch) { verify(downloaded = downloaded.copy(packageName = PREVIEW_ID)) }
        assertProblem(UpdateProblem.PackageMismatch) { verify(downloaded = null) }
    }

    @Test
    fun anApkOfAnotherVersionIsRefused() {
        assertProblem(UpdateProblem.VersionMismatch) { verify(downloaded = downloaded.copy(versionName = "0.2.1")) }
        assertProblem(
            UpdateProblem.VersionMismatch,
        ) { verify(downloaded = downloaded.copy(versionCode = 1_200_000_013)) }
    }

    @Test
    fun aDowngradeOrSameVersionIsRefused() {
        assertProblem(UpdateProblem.VersionMismatch) { verify(installed = installed.copy(versionCode = 1_200_000_012)) }
        assertProblem(UpdateProblem.VersionMismatch) { verify(installed = installed.copy(versionCode = 1_200_000_020)) }
    }

    @Test
    fun anApkSignedWithAnotherKeyIsRefused() {
        assertProblem(UpdateProblem.SignatureMismatch) {
            verify(downloaded = downloaded.copy(signerSha256 = setOf(OTHER_CERT)))
        }
        assertProblem(
            UpdateProblem.SignatureMismatch,
        ) { verify(downloaded = downloaded.copy(signerSha256 = emptySet())) }
        assertProblem(UpdateProblem.SignatureMismatch) {
            verify(downloaded = downloaded.copy(signerSha256 = setOf(RELEASE_CERT, OTHER_CERT)))
        }
        // The installed app and the APK agree, but not with the key the release names.
        assertProblem(UpdateProblem.SignatureMismatch) {
            verify(
                installed = installed.copy(signerSha256 = setOf(OTHER_CERT)),
                downloaded = downloaded.copy(signerSha256 = setOf(OTHER_CERT)),
            )
        }
    }

    @Test
    fun aReleaseIsAnUpdateOnlyIfNewerAndSignedWithTheInstalledKey() {
        assertTrue(UpdateVerification.isUpdate(manifest, installed))
        assertFalse(UpdateVerification.isUpdate(manifest, installed.copy(versionCode = 1_200_000_012)))
        assertFalse(UpdateVerification.isUpdate(manifest, installed.copy(versionCode = 1_200_000_099)))
        assertProblem(UpdateProblem.SignatureMismatch) {
            UpdateVerification.isUpdate(manifest, installed.copy(signerSha256 = setOf(OTHER_CERT)))
        }
        assertProblem(UpdateProblem.PackageMismatch) {
            UpdateVerification.isUpdate(manifest, installed.copy(packageName = PREVIEW_ID))
        }
    }

    private fun verify(
        publishedChecksum: String = sha256(bytes),
        downloadedSize: Long = bytes.size.toLong(),
        downloadedSha256: String = sha256(bytes),
        downloaded: PackageIdentity? = this.downloaded,
        installed: PackageIdentity = this.installed,
    ) = UpdateVerification.verifyApk(
        manifest,
        apk,
        publishedChecksum,
        downloadedSize,
        downloadedSha256,
        downloaded,
        installed,
    )

    private fun assertProblem(
        problem: UpdateProblem,
        block: () -> Unit,
    ) {
        assertEquals(problem, assertThrows(UpdateException::class.java) { block() }.problem)
    }
}
