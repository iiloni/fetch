package org.iloni.fetch.updates

import org.iloni.fetch.ReleaseChannel
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Why an update check, download or install stopped. */
enum class UpdateProblem {
    /** No connection, a timeout, or GitHub failing on its side. */
    Network,

    /** GitHub's API refused an anonymous request for now. */
    RateLimited,

    /** The channel has no published release yet. */
    NoRelease,

    /** A release, its description or its checksum file is not what the pipeline publishes. */
    BadRelease,

    /** The downloaded APK's size or SHA-256 is not the published one. */
    ChecksumMismatch,

    /** The APK is for another app. */
    PackageMismatch,

    /** The APK is not the release's version, or would not be newer than the installed app. */
    VersionMismatch,

    /** The release is signed with another key than the installed app. */
    SignatureMismatch,

    /** The cache could not hold the download, or lost it before it was installed. */
    Storage,

    /** No installer took the APK. */
    Installer,
}

/** A failure with a known [problem], as opposed to an unexpected exception. */
class UpdateException(
    val problem: UpdateProblem,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * A release version as tagged (`0.2.0`, `0.2.0-preview`): SemVer's core, plus the one unnumbered
 * suffix of the preview channel (docs/releases.md).
 */
data class ReleaseVersion(
    val major: Long,
    val minor: Long,
    val patch: Long,
    val preview: Boolean,
) : Comparable<ReleaseVersion> {
    val channel: ReleaseChannel get() = if (preview) ReleaseChannel.Preview else ReleaseChannel.Stable

    override fun compareTo(other: ReleaseVersion): Int =
        compareValuesBy(this, other, {
            it.major
        }, { it.minor }, { it.patch })

    override fun toString(): String = "$major.$minor.$patch" + if (preview) PREVIEW_SUFFIX else ""

    companion object {
        private const val PREVIEW_SUFFIX = "-preview"

        // No leading zeroes, no build metadata, at most nine digits a part.
        private val PATTERN = Regex("""(0|[1-9]\d{0,8})\.(0|[1-9]\d{0,8})\.(0|[1-9]\d{0,8})(-preview)?""")

        /** [text] as a version, or null if it is not exactly one. */
        fun parse(text: String): ReleaseVersion? {
            val match = PATTERN.matchEntire(text) ?: return null
            val (major, minor, patch, suffix) = match.destructured
            return ReleaseVersion(major.toLong(), minor.toLong(), patch.toLong(), preview = suffix.isNotEmpty())
        }

        /** The version a release tag (`v0.2.0-preview`) names, or null. */
        fun ofTag(tag: String): ReleaseVersion? = if (tag.startsWith("v")) parse(tag.substring(1)) else null
    }
}

/** One APK of a release, as `fetch-release.json` describes it. */
data class ReleaseApk(
    val abi: String,
    val name: String,
    val sha256: String,
    val size: Long,
)

/** `fetch-release.json`, schema 1 (docs/releases.md), checked against the installed app. */
data class ReleaseManifest(
    val tag: String,
    val version: ReleaseVersion,
    val channel: ReleaseChannel,
    val applicationId: String,
    val versionCode: Long,
    val commit: String,
    val signingCertSha256: String,
    val apks: List<ReleaseApk>,
)

/** Reads `fetch-release.json`. */
object ReleaseManifests {
    const val NAME = "fetch-release.json"
    const val SCHEMA_VERSION = 1

    /** Fetch's version codes: 1,200,000,000 plus the Release workflow's run number (ADR 0005). */
    val VERSION_CODES = 1_200_000_001L..1_299_999_999L

    /** The APKs a release carries, by ABI. */
    const val ABI_ARM64 = "arm64-v8a"
    const val ABI_UNIVERSAL = "universal"
    private val ABIS = setOf(ABI_ARM64, ABI_UNIVERSAL)

    /** Far above the universal APK (about 550 MB); anything larger is not Fetch. */
    const val MAX_APK_BYTES = 1L shl 30

    private val COMMIT = Regex("[0-9a-f]{40}")
    private val SHA256 = Regex("[0-9a-f]{64}")

    /**
     * The description in [json], if it is a well-formed schema 1 description of a release on
     * [channel] for [applicationId]. Anything else throws [UpdateException] with
     * [UpdateProblem.BadRelease]: the updater never guesses at a release it does not understand.
     */
    fun parse(
        json: String,
        channel: ReleaseChannel,
        applicationId: String,
    ): ReleaseManifest =
        try {
            parseChecked(JSONObject(json), channel, applicationId)
        } catch (error: JSONException) {
            throw UpdateException(UpdateProblem.BadRelease, "Malformed $NAME", error)
        }

    /** The file name the pipeline gives the [abi] APK of [version]. */
    fun apkName(
        version: ReleaseVersion,
        abi: String,
    ): String = "fetch-$version-$abi.apk"

    private fun parseChecked(
        json: JSONObject,
        channel: ReleaseChannel,
        applicationId: String,
    ): ReleaseManifest {
        val schema = json.getInt("schemaVersion")
        if (schema != SCHEMA_VERSION) bad("Unsupported schema $schema")
        val versionText = json.getString("version")
        val version = ReleaseVersion.parse(versionText) ?: bad("Bad version $versionText")
        if (version.channel != channel) bad("Version $version is not on the $channel channel")
        val tag = json.getString("tag")
        if (tag != "v$version") bad("Tag $tag does not name version $version")
        val channelName = json.getString("channel")
        if (channelName != channel.name.lowercase()) bad("Channel $channelName is not $channel")
        val id = json.getString("applicationId")
        if (id != applicationId) bad("Release is for $id, not $applicationId")
        val versionCode = json.getLong("versionCode")
        if (versionCode !in VERSION_CODES) bad("Version code $versionCode is outside Fetch's range")
        val commit = json.getString("commit")
        if (!COMMIT.matches(commit)) bad("Bad commit $commit")
        val cert = json.getString("signingCertSha256")
        if (!SHA256.matches(cert)) bad("Bad signing certificate digest")
        val apks = parseApks(json.getJSONArray("apks"), version)
        return ReleaseManifest(
            tag = tag,
            version = version,
            channel = channel,
            applicationId = id,
            versionCode = versionCode,
            commit = commit,
            signingCertSha256 = cert,
            apks = apks,
        )
    }

    private fun parseApks(
        array: JSONArray,
        version: ReleaseVersion,
    ): List<ReleaseApk> {
        val apks =
            (0 until array.length()).map { index ->
                val apk = array.getJSONObject(index)
                val abi = apk.getString("abi")
                if (abi !in ABIS) bad("Unknown ABI $abi")
                val name = apk.getString("name")
                if (name != apkName(version, abi)) bad("APK $name is not named for $version and $abi")
                val sha256 = apk.getString("sha256")
                if (!SHA256.matches(sha256)) bad("Bad SHA-256 for $name")
                val size = apk.getLong("size")
                if (size !in 1..MAX_APK_BYTES) bad("Bad size $size for $name")
                ReleaseApk(abi = abi, name = name, sha256 = sha256, size = size)
            }
        if (apks.isEmpty()) bad("No APKs")
        if (apks.distinctBy { it.abi }.size != apks.size) bad("An ABI is listed twice")
        return apks
    }

    private fun bad(message: String): Nothing = throw UpdateException(UpdateProblem.BadRelease, message)
}

/**
 * The APK this device should take: `arm64-v8a` when the device runs it ([supportedAbis] is
 * `Build.SUPPORTED_ABIS`), otherwise the universal one. Null if the release has neither.
 */
fun selectApk(
    apks: List<ReleaseApk>,
    supportedAbis: List<String>,
): ReleaseApk? {
    val arm64 = apks.firstOrNull { it.abi == ReleaseManifests.ABI_ARM64 }
    if (arm64 != null && ReleaseManifests.ABI_ARM64 in supportedAbis) return arm64
    return apks.firstOrNull { it.abi == ReleaseManifests.ABI_UNIVERSAL }
}

/** A release as GitHub's Releases API lists it: only what the updater reads. */
data class GitHubRelease(
    val tag: String,
    val draft: Boolean,
    val prerelease: Boolean,
    val notes: String?,
    val assets: Set<String>,
)

/** Reads GitHub's `GET /repos/{owner}/{repo}/releases` answer. */
object GitHubReleases {
    /** Release notes beyond this are cut: Settings shows a summary, not the whole changelog. */
    private const val MAX_NOTES_CHARS = 4_000

    fun parse(json: String): List<GitHubRelease> =
        try {
            val array = JSONArray(json)
            (0 until array.length()).map { index ->
                val release = array.getJSONObject(index)
                val assets = release.optJSONArray("assets") ?: JSONArray()
                GitHubRelease(
                    tag = release.getString("tag_name"),
                    draft = release.optBoolean("draft", false),
                    prerelease = release.optBoolean("prerelease", false),
                    notes =
                        release
                            .optString("body")
                            .takeIf { !release.isNull("body") && it.isNotBlank() }
                            ?.trim()
                            ?.take(MAX_NOTES_CHARS),
                    assets = (0 until assets.length()).map { assets.getJSONObject(it).getString("name") }.toSet(),
                )
            }
        } catch (error: JSONException) {
            throw UpdateException(UpdateProblem.BadRelease, "Malformed GitHub releases list", error)
        }

    /**
     * The newest published release of [channel] that carries `fetch-release.json`: a
     * pre-release with a `-preview` tag for preview, a full release with a plain tag for stable.
     * Drafts and anything tagged otherwise are skipped, so one channel never installs the other's.
     */
    fun newest(
        releases: List<GitHubRelease>,
        channel: ReleaseChannel,
    ): GitHubRelease? =
        releases
            .asSequence()
            .filter { !it.draft && it.prerelease == (channel == ReleaseChannel.Preview) }
            .filter { ReleaseManifests.NAME in it.assets }
            .mapNotNull { release ->
                ReleaseVersion.ofTag(release.tag)?.takeIf { it.channel == channel }?.let {
                    release to
                        it
                }
            }.maxByOrNull { (_, version) -> version }
            ?.first
}
