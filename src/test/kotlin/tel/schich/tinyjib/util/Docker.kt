package tel.schich.tinyjib.util

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonIgnoreUnknownKeys
import org.junit.jupiter.api.Assertions.assertEquals
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.deleteIfExists
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class DockerImageConfig(
    @SerialName("Env")
    val env: List<String> = emptyList(),
    @SerialName("Cmd")
    val cmd: List<String>? = null,
    @SerialName("WorkingDir")
    val workingDir: String? = null,
)

@OptIn(ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class DockerImage(
    @SerialName("Id")
    val id: String,
    @SerialName("RepoTags")
    val repoTags: List<String>,
    @SerialName("RepoDigests")
    val repoDigests: List<String>,
    @SerialName("Config")
    val config: DockerImageConfig,
)

@OptIn(ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class SavedImageManifest(
    @SerialName("Config")
    val config: String,
)

/**
 * Determines the digest of the image's config blob by exporting the image with `docker image save`.
 *
 * Unlike the `Id` reported by `docker image inspect`, which is the config digest with the classic image store
 * but the manifest digest with the containerd image store, this is the same on both storage backends.
 * The config path in the archive's manifest.json is either `blobs/sha256/<hex>` (OCI layout) or `<hex>.json` (legacy).
 */
fun savedDockerImageConfigDigest(imageName: String): String {
    val archive = Files.createTempFile("tinyjib-docker-save", ".tar")
    try {
        assertZeroResult(runCommand(listOf("docker", "image", "save", "-o", archive.toString(), imageName), 30.seconds))
        val result = runCommand(listOf("tar", "-xOf", archive.toString(), "manifest.json"), 5.seconds)
        assertZeroResult(result)
        val configPath = Json.decodeFromString<List<SavedImageManifest>>(result.stdout).single().config
        val hex = configPath.substringAfterLast('/').removeSuffix(".json")
        return "sha256:$hex"
    } finally {
        archive.deleteIfExists()
    }
}

fun inspectDockerImage(imageName: String): DockerImage {
    val result = runCommand(listOf("docker", "image", "inspect", imageName), 5.seconds)
    assertZeroResult(result)
    assertEquals("", result.stderr)
    val output = result.stdout
    return try {
        Json.decodeFromString<List<DockerImage>>(output).first()
    } catch (t: Throwable) {
        println("Failed to decode inspect output:\n$output")
        throw t
    }
}

fun deleteDockerImage(imageName: String) {
    val result = runCommand(listOf("docker", "image", "rm", imageName), 5.seconds)
    assertZeroResult(result)
}

fun deleteDockerImageIfExists(imageName: String) {
    runCommand(listOf("docker", "image", "rm", imageName), 5.seconds)
}

/**
 * Lists the paths of all files in the layers of an image tar, as produced by tinyJibTar.
 */
fun listImageTarFiles(imageTar: Path, workDir: Path): Set<String> {
    val extracted = Files.createDirectories(workDir.resolve("image-tar"))
    assertZeroResult(runCommand(listOf("tar", "-xf", imageTar.toString(), "-C", extracted.toString()), 10.seconds))
    val blobs = Files.walk(extracted).use { paths -> paths.iterator().asSequence().filter { Files.isRegularFile(it) }.toList() }
    return blobs.flatMap { blob ->
        // not every blob is a layer (e.g. configs and manifests), those simply don't list
        val result = runCommand(listOf("tar", "-tzf", blob.toString()), 10.seconds)
        if (result.exitCode == 0) result.stdout.lines().filter { it.isNotBlank() } else emptyList()
    }.toSet()
}
