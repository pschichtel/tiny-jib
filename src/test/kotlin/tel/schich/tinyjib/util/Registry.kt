package tel.schich.tinyjib.util

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.JsonIgnoreUnknownKeys
import org.junit.jupiter.api.Assertions.assertEquals
import org.testcontainers.containers.GenericContainer
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonIgnoreUnknownKeys
data class BlobRef(
    val mediaType: String,
    val digest: String,
    val size: UInt,
)

@OptIn(ExperimentalSerializationApi::class)
@JsonClassDiscriminator("mediaType")
@Serializable
sealed interface ImageManifest {
    /**
     * See: https://github.com/opencontainers/image-spec/blob/main/manifest.md
     */
    @SerialName("application/vnd.oci.image.manifest.v1+json")
    @Serializable
    data class Oci(
        val schemaVersion: Int,
        val config: BlobRef,
        val layers: List<BlobRef>,
    ) : ImageManifest

    @SerialName("application/vnd.docker.distribution.manifest.list.v2+json")
    @Serializable
    data class DockerMultiplatformList(
        val schemaVersion: Int,
        val manifests: List<BlobRef>,
    ) : ImageManifest

    @SerialName("application/vnd.docker.distribution.manifest.v2+json")
    @Serializable
    data class Docker(
        val schemaVersion: Int,
        val config: BlobRef,
        val layers: List<BlobRef>,
    ) : ImageManifest
}

/**
 * See: https://github.com/opencontainers/image-spec/blob/main/config.md
 */
@OptIn(ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class ImageConfig(
    val config: ImageConfigConfig,
)

@OptIn(ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class ImageConfigConfig(
    @SerialName("Env")
    val env: List<String> = emptyList(),
    @SerialName("Entrypoint")
    val entrypoint: List<String> = emptyList(),
    @SerialName("Cmd")
    val cmd: List<String> = emptyList(),
)

private inline fun <reified T : Any> fetchObject(registry: String, repo: String, kind: String, digest: String, mediaType: String): T {
    val uri = URL("http://$registry/v2/$repo/$kind/$digest")
    val connection = uri.openConnection() as HttpURLConnection
    connection.setRequestProperty("Accept", mediaType)

    connection.doInput = true
    connection.doOutput = false

    val responseText = connection.inputStream.use {
        it.readBytes().decodeToString()
    }
    assertEquals(200, connection.responseCode)

    return Json.decodeFromString<T>(responseText)
}

fun fetchManifest(registry: String, imageRepo: String, imageDigest: String): ImageManifest {
    return fetchObject(
        registry,
        imageRepo,
        kind = "manifests",
        imageDigest,
        mediaType = "application/vnd.oci.image.manifest.v1+json",
    )
}

private fun fetchConfig(registry: String, imageRepo: String, digest: String, mediaType: String): ImageConfig {
    return fetchObject(
        registry,
        imageRepo,
        kind = "blobs",
        digest,
        mediaType,
    )
}

fun fetchConfig(registry: String, imageRepo: String, manifest: ImageManifest.Oci) =
    fetchConfig(registry, imageRepo, manifest.config.digest, manifest.config.mediaType)

fun fetchConfig(registry: String, imageRepo: String, manifest: ImageManifest.Docker): ImageConfig =
    fetchConfig(registry, imageRepo, manifest.config.digest, manifest.config.mediaType)

@Serializable
private data class TagList(
    val name: String,
    val tags: List<String>,
)

/**
 * See: https://distribution.github.io/distribution/spec/api/#listing-image-tags
 */
fun fetchTags(registry: String, imageRepo: String): List<String> {
    val connection = URL("http://$registry/v2/$imageRepo/tags/list").openConnection() as HttpURLConnection
    val responseText = connection.inputStream.use {
        it.readBytes().decodeToString()
    }
    assertEquals(200, connection.responseCode)
    return Json.decodeFromString<TagList>(responseText).tags
}

/**
 * Resolves a tag (or digest) to the digest of the manifest it points to, without downloading the manifest.
 */
fun fetchManifestDigest(registry: String, imageRepo: String, reference: String): String {
    val connection = URL("http://$registry/v2/$imageRepo/manifests/$reference").openConnection() as HttpURLConnection
    connection.requestMethod = "HEAD"
    val acceptedTypes = listOf(
        "application/vnd.oci.image.manifest.v1+json",
        "application/vnd.oci.image.index.v1+json",
        "application/vnd.docker.distribution.manifest.v2+json",
        "application/vnd.docker.distribution.manifest.list.v2+json",
    )
    connection.setRequestProperty("Accept", acceptedTypes.joinToString(", "))
    assertEquals(200, connection.responseCode)
    return connection.getHeaderField("Docker-Content-Digest")
        ?: error("Registry did not return a digest for $imageRepo:$reference")
}

data class RegistryContext(val registryHost: String, val randomRepo: String) {
    val randomImage = "$registryHost/$randomRepo"
}

inline fun <T> withRegistry(block: RegistryContext.() -> T): T {
    val container = GenericContainer("docker.io/library/registry:3.0.0")
        .withExposedPorts(5000)
    container.start()
    return try {
        val registryName = "127.0.0.1:${container.getMappedPort(5000)}"
        val repoName = "test/${UUID.randomUUID()}"
        RegistryContext(registryName, repoName).block()
    } finally {
        container.stop()
    }
}
