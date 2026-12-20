package tel.schich.tinyjib

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tel.schich.tinyjib.params.OUTPUT_FILE_NAME
import tel.schich.tinyjib.util.ExecuteResult
import tel.schich.tinyjib.util.MINIMUM_SUPPORTED_GRADLE_VERSION
import tel.schich.tinyjib.util.ModuleSpec
import tel.schich.tinyjib.util.assertZeroResult
import tel.schich.tinyjib.util.deleteDockerImageIfExists
import tel.schich.tinyjib.util.escapeKotlinString
import tel.schich.tinyjib.util.executeGradleDefaults
import tel.schich.tinyjib.util.fetchManifestDigest
import tel.schich.tinyjib.util.generateMultiModuleProject
import tel.schich.tinyjib.util.generateProject
import tel.schich.tinyjib.util.getProp
import tel.schich.tinyjib.util.inspectDockerImage
import tel.schich.tinyjib.util.withRegistry
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.io.path.readText
import kotlin.time.Duration.Companion.seconds

private const val CC_STORED = "Configuration cache entry stored"
private const val CC_REUSED = "Configuration cache entry reused"

/**
 * Smoke tests for configuration cache support: every build runs twice with the configuration cache enabled. The first
 * run must store an entry without any problems (Gradle fails the build on problems by default), the second run must
 * reuse it and, as its outputs were removed in between, actually execute the task from the cached state.
 */
class ConfigurationCacheTest {
    @TempDir
    lateinit var tempDir: Path

    private val mainClass = "tinyjib.Main"

    private fun config(imageName: String) = """
        from {
            image = "scratch"
        }
        to {
            image = "${escapeKotlinString(imageName)}"
            tags = setOf("cc")
        }
        container {
            mainClass = "${escapeKotlinString(mainClass)}"
            jvmFlags = listOf("-Xmx64m")
            environment = mapOf("SOME_VAR" to "value")
        }
        allowInsecureRegistries.set(true)
    """

    private fun runWithConfigurationCache(task: String, javaVersion: String): ExecuteResult {
        val result = executeGradleDefaults(tempDir, listOf(task, "--configuration-cache"), javaVersion, 90.seconds)
        assertZeroResult(result)
        return result
    }

    /**
     * Runs [task] twice, calling [beforeSecondRun] in between to remove what the first run produced.
     *
     * @return the result of the second run
     */
    @OptIn(ExperimentalPathApi::class)
    private fun runTwice(
        task: String,
        javaVersion: String,
        outputDirs: List<Path> = listOf(tempDir),
        beforeSecondRun: () -> Unit = {},
    ): ExecuteResult {
        val first = runWithConfigurationCache(task, javaVersion)
        assertTrue(first.stdout.contains(CC_STORED), "first run should store a cache entry:\n${first.stdout}")

        for (dir in outputDirs) {
            dir.resolve("build").deleteRecursively()
        }
        beforeSecondRun()

        val second = runWithConfigurationCache(task, javaVersion)
        assertTrue(second.stdout.contains(CC_REUSED), "second run should reuse the cache entry:\n${second.stdout}")
        for (dir in outputDirs) {
            val output = dir.resolve("build").resolve("$OUTPUT_FILE_NAME.json")
            assertTrue(Files.exists(output), "the second run should have executed $task again, $output is missing")
        }
        return second
    }

    private fun testTar(gradleVersion: String, javaVersion: String) {
        generateProject(tempDir, mainClass, gradleVersion, config(imageName = "test:latest"))
        runTwice("tinyJibTar", javaVersion)
    }

    @Test
    fun tarOnMinimumGradle() {
        testTar(MINIMUM_SUPPORTED_GRADLE_VERSION, javaVersion = "8")
    }

    @Test
    fun tarOnLatestGradle() {
        testTar(getProp("gradleVersion"), javaVersion = "25")
    }

    @Test
    fun docker() {
        val repository = UUID.randomUUID().toString()
        val refs = listOf("$repository:latest", "$repository:cc")
        generateProject(tempDir, mainClass, getProp("gradleVersion"), config(imageName = "$repository:latest"))
        try {
            runTwice("tinyJibDocker", javaVersion = "25") {
                // make sure the second run really loads the image into the daemon again
                refs.forEach(::deleteDockerImageIfExists)
            }
            assertEquals(refs.toSet(), inspectDockerImage(refs.first()).repoTags.toSet())
        } finally {
            refs.forEach(::deleteDockerImageIfExists)
        }
    }

    @Test
    fun publish(): Unit = withRegistry {
        generateProject(tempDir, mainClass, getProp("gradleVersion"), config(imageName = randomImage))
        runTwice("tinyJibPublish", javaVersion = "25")

        val digest = tempDir.resolve("build").resolve("$OUTPUT_FILE_NAME.digest").readText().trim()
        for (tag in listOf("latest", "cc")) {
            assertEquals(digest, fetchManifestDigest(registryHost, randomRepo, tag), "digest of tag $tag")
        }
    }

    /**
     * The modules share the build service, which has to be restored from the cache entry as well.
     */
    @Test
    fun multiModule() {
        val modules = listOf("a", "b").map { name ->
            val moduleMainClass = "tinyjib.$name.Main"
            ModuleSpec(name, moduleMainClass, config = """
                from {
                    image = "scratch"
                }
                to {
                    image = "${escapeKotlinString("test-$name:latest")}"
                }
                container {
                    mainClass = "${escapeKotlinString(moduleMainClass)}"
                }
            """)
        }
        generateMultiModuleProject(tempDir, getProp("gradleVersion"), modules)
        runTwice("tinyJibTar", javaVersion = "25", outputDirs = modules.map { tempDir.resolve(it.name) })
    }
}
