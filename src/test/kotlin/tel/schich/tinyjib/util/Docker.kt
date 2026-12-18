package tel.schich.tinyjib.util

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonIgnoreUnknownKeys
import org.junit.jupiter.api.Assertions.assertEquals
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
