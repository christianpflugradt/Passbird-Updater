package de.pflugradts.passbirdupdater

import java.io.BufferedInputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import kotlin.text.Charsets.UTF_8

fun urlAsStream(url: String) = BufferedInputStream(
    URI.create(url).toURL().openConnection().apply {
        setRequestProperty("Accept", "application/vnd.github+json")
        setRequestProperty("User-Agent", "Passbird-Updater")
        setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
    }.getInputStream(),
)

fun urlAsString(url: String) = urlAsStream(url).use { it.readAllBytes().toString(UTF_8) }

fun retrieveLatestRelease(channel: ReleaseChannel) = when (channel) {
    ReleaseChannel.STABLE -> parseRelease(parseJsonObject(urlAsString(PASSBIRD_RELEASES_API_URL)))

    ReleaseChannel.DEV -> parseJsonObjects(urlAsString(PASSBIRD_RELEASES_LIST_API_URL))
        .mapNotNull(::parseReleaseOrNull)
        .maxByOrNull(PassbirdRelease::version)
        ?: error("No Passbird release with asset '$PASSBIRD_RELEASE_ASSET' was found at $PASSBIRD_RELEASES_URL")
}

fun retrieveLatestUpdaterRelease(): UpdaterRelease {
    val release = parseJsonObject(urlAsString(PASSBIRD_UPDATER_RELEASES_API_URL))
    val asset = release.requiredArray("assets").firstOrNull { it.requiredString("name") == PASSBIRD_UPDATER_RELEASE_ASSET }
        ?: error("Passbird Updater release asset '$PASSBIRD_UPDATER_RELEASE_ASSET' was not found at $PASSBIRD_UPDATER_REPOSITORY_URL")
    return UpdaterRelease(
        downloadUrl = asset.requiredString("browser_download_url"),
        digest = asset.requiredDigest("digest"),
    )
}

fun parseRelease(release: JsonObject): PassbirdRelease = parseReleaseOrNull(release)
    ?: error("Passbird release asset '$PASSBIRD_RELEASE_ASSET' was not found at $PASSBIRD_RELEASES_URL")

fun parseReleaseOrNull(release: JsonObject): PassbirdRelease? {
    val assets = if (release["draft"] == true) emptyList() else release.requiredArray("assets")
    val asset = assets.firstOrNull { it.requiredString("name") == PASSBIRD_RELEASE_ASSET }
    val version = asset?.let { parsePassbirdVersion(normalizeReleaseTag(release.requiredString("tag_name"))) }
    return if (asset == null || version == null) {
        null
    } else {
        PassbirdRelease(
            version = version,
            downloadUrl = asset.requiredString("browser_download_url"),
            digest = asset.requiredDigest("digest"),
        )
    }
}

fun normalizeReleaseTag(tagName: String) = tagName.removePrefix("dev-").removePrefix("v")

fun parsePassbirdVersion(version: String): PassbirdVersion? {
    val match = PASSBIRD_VERSION_PATTERN.matchEntire(version) ?: return null
    val number = { name: String -> requireNotNull(match.groups[name]).value.toInt() }
    return PassbirdVersion(
        baseVersion = SemanticVersion(number("major"), number("minor"), number("patch")),
        devVersion = match.groups["date"]?.let { DevVersion(it.value, number("sequence")) },
    )
}

fun downloadLatestJar(latestRelease: PassbirdRelease, file: Path) = urlAsStream(latestRelease.downloadUrl).use { Files.copy(it, file) }

fun JsonObject.requiredArray(key: String) = (this[key] as? List<*>)
    ?.map { it.asJsonObject() ?: error("Invalid release metadata field '$key'") }
    ?: error("Missing release metadata field '$key'")

fun JsonObject.requiredString(key: String) = this[key] as? String ?: error("Missing release metadata field '$key'")

fun JsonObject.requiredDigest(key: String): ReleaseDigest = requiredString(key).split(':', limit = 2).takeIf { it.size == 2 }?.let {
    ReleaseDigest(algorithm = it[0], value = it[1])
} ?: error("Invalid release metadata digest for '$key'")

fun toPassbirdVersionOrNull(fileName: String) = PASSBIRD_JAR_PATTERN.matchEntire(fileName)?.let { parsePassbirdVersion(it.groupValues[1]) }

fun toPassbirdVersion(fileName: String) = toPassbirdVersionOrNull(fileName)
    ?: error("Passbird jar filename does not contain a supported version: $fileName")
