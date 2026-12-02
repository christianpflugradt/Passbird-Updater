package de.pflugradts.passbirdupdater

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale
import kotlin.system.exitProcess

private const val BYTE_MASK = 0xff

const val TAB = "\t"
const val PASSBIRD_REPOSITORY = "christianpflugradt/Passbird"
const val PASSBIRD_RELEASES_URL = "https://github.com/$PASSBIRD_REPOSITORY/releases"
const val PASSBIRD_RELEASES_API_URL = "https://api.github.com/repos/$PASSBIRD_REPOSITORY/releases/latest"
const val PASSBIRD_RELEASES_LIST_API_URL = "https://api.github.com/repos/$PASSBIRD_REPOSITORY/releases?per_page=100"
const val PASSBIRD_RELEASE_ASSET = "passbird.jar"
const val PASSBIRD_UPDATER_REPOSITORY = "christianpflugradt/Passbird-Updater"
const val PASSBIRD_UPDATER_REPOSITORY_URL = "https://github.com/$PASSBIRD_UPDATER_REPOSITORY"
const val PASSBIRD_UPDATER_RELEASES_API_URL = "https://api.github.com/repos/$PASSBIRD_UPDATER_REPOSITORY/releases/latest"
const val PASSBIRD_UPDATER_RELEASE_ASSET = "passbird-updater.jar"
val PASSBIRD_JAR_PATTERN = """passbird-(.+)\.jar""".toRegex()
val PASSBIRD_VERSION_PATTERN =
    """(?<major>\d+)\.(?<minor>\d+)\.(?<patch>\d+)(?:-dev\.(?<date>\d{8})\.(?<sequence>\d+))?""".toRegex()

const val LOGO_START = """
$TAB  -,"
$TAB ( '<    Passbird Updater
$TAB / ) )
"""

const val DISCLAIMER = """
${TAB}DISCLAIMER ON

${TAB}Passbird Updater is not an official part of Passbird.
${TAB}Downloading a file from the internet is a security risk.
${TAB}Make sure GitHub is resolved correctly from your computer and
${TAB}the repository '$PASSBIRD_REPOSITORY' is the official and
${TAB}trusted source of Passbird releases.

${TAB}DISCLAIMER OFF
"""

const val GENERIC_ERROR = """
${TAB}If the latest Passbird version couldn't be downloaded,
${TAB}GitHub might be temporarily offline or someone made a mistake.

${TAB}If the problem persists check the GitHub repository for
${TAB}a new version of the Passbird Updater or open an issue there:

${TAB}$PASSBIRD_UPDATER_REPOSITORY_URL
"""

const val LOGO_END = """
$TAB                  ,-
${TAB}chirp chirirp    >' )
$TAB                 ( ( \
"""

object PassbirdUpdaterRuntime

class UsageException(message: String, cause: Throwable? = null) : Exception(message, cause)

enum class ReleaseChannel {
    STABLE,
    DEV,
    ;

    companion object {
        fun fromArgument(value: String) = when (value.lowercase(Locale.ROOT)) {
            "stable" -> STABLE
            "dev" -> DEV
            else -> throw IllegalArgumentException("Unsupported release channel '$value'. Use stable or dev.")
        }
    }
}

data class ProgramOptions(val versionsToKeep: Int = 3, val channel: ReleaseChannel = ReleaseChannel.STABLE)
data class ReleaseDigest(val algorithm: String, val value: String)
data class PassbirdRelease(val version: PassbirdVersion, val downloadUrl: String, val digest: ReleaseDigest)
data class UpdaterRelease(val downloadUrl: String, val digest: ReleaseDigest)
data class SemanticVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<SemanticVersion> {
    override fun compareTo(other: SemanticVersion) =
        compareValuesBy(this, other, SemanticVersion::major, SemanticVersion::minor, SemanticVersion::patch)

    override fun toString() = "$major.$minor.$patch"
}

data class DevVersion(val date: String, val sequence: Int) : Comparable<DevVersion> {
    override fun compareTo(other: DevVersion) = compareValuesBy(this, other, DevVersion::date, DevVersion::sequence)
}

data class PassbirdVersion(val baseVersion: SemanticVersion, val devVersion: DevVersion? = null) : Comparable<PassbirdVersion> {
    override fun compareTo(other: PassbirdVersion) = compareValuesBy(this, other, PassbirdVersion::baseVersion).takeIf { it != 0 } ?: when {
        devVersion == null && other.devVersion == null -> 0
        devVersion == null -> -1
        other.devVersion == null -> 1
        else -> devVersion.compareTo(other.devVersion)
    }

    override fun toString() = devVersion?.let { "$baseVersion-dev.${it.date}.${it.sequence}" } ?: baseVersion.toString()
}

fun main(args: Array<String>) {
    val (passbirdDirectory, options) = try {
        readArguments(args)
    } catch (usage: UsageException) {
        print(usage.message)
        exitProcess(1)
    }
    println(LOGO_START)
    println(DISCLAIMER)
    announceUpdaterUpdateIfAvailable()
    printlnwt("received passbird directory: $passbirdDirectory")
    printwt("determining latest version... ")
    var failed = false
    try {
        val latestRelease = retrieveLatestRelease(options.channel)
        println(latestRelease.version)
        val passbirdJarFile = Paths.get(passbirdDirectory, "passbird-${latestRelease.version}.jar")
        if (Files.exists(passbirdJarFile)) {
            printlnwt("version ${latestRelease.version} already downloaded")
        } else {
            printwt("downloading version ${latestRelease.version}... ")
            downloadLatestJar(latestRelease, passbirdJarFile)
            println("done")
        }
        if (activateRelease(latestRelease, passbirdJarFile, passbirdDirectory)) {
            deleteOldJars(passbirdDirectory, findLocalJars(passbirdDirectory), options.versionsToKeep)
        } else {
            failed = true
        }
    } catch (ex: Exception) {
        failed = true
        printlnwt("Oops, something went wrong!\n")
        printlnwt("Exception class: ${ex.javaClass.name}")
        printlnwt("Exception message: ${ex.message.orEmpty()}")
        println(GENERIC_ERROR)
    }
    printlnwt(LOGO_END)
    if (failed) exitProcess(1)
}

fun readArguments(args: Array<String>): Pair<String, ProgramOptions> {
    val passbirdDirectory = requirePassbirdDirectory(args)
    val options = try {
        parseProgramOptions(args.drop(1))
    } catch (ex: IllegalArgumentException) {
        throw UsageException("$TAB${ex.message ?: "Invalid arguments."}\n", ex)
    }
    checkPassbirdDirectory(passbirdDirectory)
    return passbirdDirectory to options
}

fun activateRelease(release: PassbirdRelease, jarFile: Path, passbirdDirectory: String): Boolean {
    val (expected, actual) = checksums(release, jarFile)
    if (expected != actual) {
        printlnwt("version ${release.version} doesn't have the expected checksum")
        printlnwt("expected checksum: $expected")
        printlnwt("actual   checksum: $actual")
        printwt("downloaded version ${release.version} will be removed... ")
        Files.delete(jarFile)
        println("done")
        return false
    }
    Files.copy(jarFile, Paths.get(passbirdDirectory, "passbird.jar"), REPLACE_EXISTING)
    printlnwt("updated passbird.jar to latest version ${release.version}")
    return true
}

fun announceUpdaterUpdateIfAvailable() = runCatching {
    retrieveLatestUpdaterRelease().takeIf { latestRelease ->
        currentJarFile()?.let { checksum(it, latestRelease.digest.algorithm) != latestRelease.digest.value } == true
    }?.let { latestRelease ->
        printlnwt("A new Passbird Updater version is available!")
        printlnwt("Please download it manually: ${latestRelease.downloadUrl}\n")
    }
}

fun requirePassbirdDirectory(args: Array<String>) = args.firstOrNull() ?: throw UsageException(
    listOf(
        "Passbird directory not specified!",
        "Please pass the path to Passbird jar directory to Passbird Updater.\n",
        "Example:\nPassbird jar is located in: /opt/passbird/passbird.jar",
        "Run Passbird Updater as follows: java -jar passbird-updater.jar /opt/passbird/",
    ).joinToString("") { "$TAB$it\n" },
)

fun parseProgramOptions(args: List<String>): ProgramOptions {
    var channel = ReleaseChannel.STABLE
    var versionsToKeep = 3
    var index = 0
    var channelSpecified = false
    var versionsSpecified = false
    while (index < args.size) {
        val argument = args[index]
        when {
            argument == "--channel" -> {
                val channelValue = requireNotNull(args.getOrNull(index + 1)) { "Missing value for --channel. Use stable or dev." }
                require(!channelSpecified) { "The release channel may only be specified once." }
                channel = ReleaseChannel.fromArgument(channelValue)
                channelSpecified = true
                index += 2
            }

            argument.startsWith("--channel=") -> {
                require(!channelSpecified) { "The release channel may only be specified once." }
                channel = ReleaseChannel.fromArgument(argument.substringAfter("="))
                channelSpecified = true
                index += 1
            }

            argument.toIntOrNull() != null -> {
                require(!versionsSpecified) { "The number of versions to keep may only be specified once." }
                versionsToKeep = argument.toInt()
                require(versionsToKeep >= 1) { "The number of versions to keep must be at least 1." }
                versionsSpecified = true
                index += 1
            }

            else -> {
                throw IllegalArgumentException("Unsupported argument '$argument'.")
            }
        }
    }
    return ProgramOptions(versionsToKeep = versionsToKeep, channel = channel)
}

fun checkPassbirdDirectory(passbirdDirectory: String) {
    val directory = Paths.get(passbirdDirectory)
    if (!Files.isDirectory(directory)) {
        throw UsageException("${TAB}Specified directory does not exist or cannot be accessed: $directory\n")
    }
}

fun currentJarFile() = runCatching {
    val location = PassbirdUpdaterRuntime::class.java.protectionDomain.codeSource.location
    Paths.get(location.toURI())
}.getOrNull()?.takeIf(Files::isRegularFile)

fun checksums(latestRelease: PassbirdRelease, file: Path) = Pair(
    latestRelease.digest.value,
    checksum(file, latestRelease.digest.algorithm),
)

fun checksum(file: Path, algorithm: String): String {
    val digest = MessageDigest.getInstance(messageDigestName(algorithm))
    Files.newInputStream(file).use { input ->
        DigestInputStream(input, digest).use { digestingStream ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (digestingStream.read(buffer) != -1) {
                // read the whole stream to update the digest
            }
        }
    }
    return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and BYTE_MASK) }
}

fun messageDigestName(algorithm: String) = when (algorithm.lowercase(Locale.ROOT)) {
    "md5" -> "MD5"
    "sha256" -> "SHA-256"
    "sha512" -> "SHA-512"
    else -> error("Unsupported release digest algorithm: $algorithm")
}

fun findLocalJars(passbirdDirectory: String): List<String> = Files.find(Paths.get(passbirdDirectory), 1, { path, _ ->
    PASSBIRD_JAR_PATTERN.matches(path.fileName.toString())
}).use { paths ->
    paths.map { it.fileName.toString() }.toList()
        .asSequence()
        .mapNotNull { fileName -> toPassbirdVersionOrNull(fileName)?.let { fileName to it } }
        .sortedBy { it.second }
        .map { it.first }
        .toList()
}

fun deleteOldJars(passbirdDirectory: String, jars: List<String>, versionsToKeep: Int) {
    if (jars.size > versionsToKeep) {
        jars.subList(0, jars.size - versionsToKeep).forEach { oldJar ->
            printwt("deleting old version '$oldJar'... ")
            println("done")
            Files.delete(Paths.get(passbirdDirectory, oldJar))
        }
    }
}

fun printwt(text: String) {
    print("$TAB$text")
}

fun printlnwt(text: String) {
    printwt("$text\n")
}
