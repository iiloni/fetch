package org.iloni.fetch.updates

import org.iloni.fetch.ReleaseChannel
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal const val RELEASE_CERT = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90"
internal const val OTHER_CERT = "0000000000000000000000000000000000000000000000000000000000000000"
internal const val COMMIT = "0123456789abcdef0123456789abcdef01234567"
internal const val STABLE_ID = "org.iloni.fetch"
internal const val PREVIEW_ID = "org.iloni.fetch.preview"

internal fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** `fetch-release.json` as `scripts/release.py` writes it. */
internal fun manifestJson(
    version: String = "0.2.0",
    channel: String = "stable",
    applicationId: String = STABLE_ID,
    versionCode: Long = 1_200_000_012,
    cert: String = RELEASE_CERT,
    tag: String = "v$version",
    apks: List<Triple<String, ByteArray, String?>> =
        listOf(
            Triple("arm64-v8a", "arm64".toByteArray(), null),
            Triple("universal", "universal".toByteArray(), null),
        ),
    schema: Int = 1,
): String {
    val entries =
        apks.joinToString(",") { (abi, bytes, name) ->
            val apkName = name ?: "fetch-$version-$abi.apk"
            """{"abi": "$abi", "name": "$apkName", "sha256": "${sha256(bytes)}", "size": ${bytes.size}}"""
        }
    return """
        {
          "schemaVersion": $schema,
          "tag": "$tag",
          "version": "$version",
          "channel": "$channel",
          "applicationId": "$applicationId",
          "versionCode": $versionCode,
          "commit": "$COMMIT",
          "signingCertSha256": "$cert",
          "apks": [$entries]
        }
        """.trimIndent()
}

/** One release in GitHub's `/releases` list. */
internal fun releaseJson(
    tag: String,
    prerelease: Boolean = tag.endsWith("-preview"),
    draft: Boolean = false,
    body: String? = "## Changes\n- feat: something new",
    assets: List<String> =
        tag.removePrefix("v").let { version ->
            listOf(
                ReleaseManifests.NAME,
                "fetch-$version-arm64-v8a.apk",
                "fetch-$version-arm64-v8a.apk.sha256",
                "fetch-$version-universal.apk",
                "fetch-$version-universal.apk.sha256",
            )
        },
): String {
    val bodyJson = if (body == null) "null" else "\"" + body.replace("\n", "\\n") + "\""
    // The API's own download URLs point elsewhere: the updater must never follow them.
    val assetsJson =
        assets.joinToString(
            ",",
        ) { """{"name": "$it", "browser_download_url": "https://evil.example/$it"}""" }
    val flags = """"draft": $draft, "prerelease": $prerelease"""
    return """{"tag_name": "$tag", $flags, "body": $bodyJson, "assets": [$assetsJson]}"""
}

internal fun identity(
    packageName: String = STABLE_ID,
    versionName: String? = "0.2.0",
    versionCode: Long = 1_200_000_012,
    signers: Set<String> = setOf(RELEASE_CERT),
) = PackageIdentity(packageName, versionName, versionCode, signers)

internal fun parsedManifest(
    channel: ReleaseChannel = ReleaseChannel.Stable,
    json: String = manifestJson(),
    applicationId: String = STABLE_ID,
): ReleaseManifest = ReleaseManifests.parse(json, channel, applicationId)

/** An [UpdateClient] serving fixed answers by URL, recording each request. */
internal class FakeUpdateClient : UpdateClient {
    val texts = mutableMapOf<String, String>()
    val files = mutableMapOf<String, ByteArray>()
    val failures = mutableMapOf<String, UpdateProblem>()
    val requests = mutableListOf<String>()

    /** Runs inside a download after its first chunk, before the rest is written. */
    var duringDownload: () -> Unit = {}

    override fun text(
        url: String,
        maxBytes: Int,
    ): String {
        requests += url
        failures[url]?.let { throw UpdateException(it, "fake failure") }
        return texts[url] ?: throw UpdateException(UpdateProblem.NoRelease, "404 $url")
    }

    override fun download(
        url: String,
        destination: File,
        maxBytes: Long,
        onProgress: (bytes: Long) -> Unit,
    ) {
        requests += url
        failures[url]?.let { throw UpdateException(it, "fake failure") }
        val bytes = files[url] ?: throw UpdateException(UpdateProblem.NoRelease, "404 $url")
        if (bytes.size > maxBytes) throw UpdateException(UpdateProblem.ChecksumMismatch, "too large")
        destination.outputStream().use { output ->
            val half = bytes.size / 2
            output.write(bytes, 0, half)
            onProgress(half.toLong())
            duringDownload()
            output.write(bytes, half, bytes.size - half)
            onProgress(bytes.size.toLong())
        }
    }
}

/** An [HttpURLConnection] answering with a fixed status, headers and body. */
internal open class FakeConnection(
    url: URL,
    private val status: Int,
    private val body: ByteArray = ByteArray(0),
    private val location: String? = null,
) : HttpURLConnection(url) {
    var disconnected = false
        private set
    val headers = mutableMapOf<String, String>()

    override fun connect() = Unit

    override fun disconnect() {
        disconnected = true
    }

    override fun usingProxy(): Boolean = false

    override fun getResponseCode(): Int = status

    override fun getHeaderField(name: String): String? =
        if (name.equals("Location", ignoreCase = true)) location else null

    override fun setRequestProperty(
        key: String,
        value: String,
    ) {
        headers[key] = value
    }

    override fun getInputStream(): InputStream = ByteArrayInputStream(body)
}
