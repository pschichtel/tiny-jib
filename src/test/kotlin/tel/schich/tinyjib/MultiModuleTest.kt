package tel.schich.tinyjib

import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tel.schich.tinyjib.params.OUTPUT_FILE_NAME
import tel.schich.tinyjib.util.ExecuteResult
import tel.schich.tinyjib.util.ModuleSpec
import tel.schich.tinyjib.util.assertZeroResult
import tel.schich.tinyjib.util.escapeKotlinString
import tel.schich.tinyjib.util.executeGradleDefaults
import tel.schich.tinyjib.util.generateMultiModuleProject
import tel.schich.tinyjib.util.getProp
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

/**
 * Sibling projects that apply the plugin, but have different build script classpaths, load the plugin (and Jib) with
 * different class loaders. Jib's cache locking only works if all invocations use the same Jib classes, so the plugin
 * has to reject such builds, see https://github.com/pschichtel/tiny-jib/issues/10.
 */
class MultiModuleTest {
    @TempDir
    lateinit var tempDir: Path

    private val extraClasspath = """dependencies { classpath(files("extra-classpath")) }"""

    private fun module(name: String, buildscript: String = "", declarePluginVersion: Boolean = true): ModuleSpec {
        val mainClass = "tinyjib.$name.Main"
        return ModuleSpec(name, mainClass, buildscript = buildscript, declarePluginVersion = declarePluginVersion, config = """
            from {
                image = "scratch"
            }
            to {
                image = "${escapeKotlinString("test-$name:latest")}"
            }
            container {
                mainClass = "${escapeKotlinString(mainClass)}"
            }
        """)
    }

    private fun build(modules: List<ModuleSpec>, rootPlugins: String? = null): ExecuteResult {
        generateMultiModuleProject(tempDir, getProp("gradleVersion"), modules, rootPlugins)
        // Gradle ignores classpath entries that don't exist, which would leave the class loaders identical
        for (module in modules) {
            Files.createDirectories(tempDir.resolve(module.name).resolve("extra-classpath"))
        }
        return executeGradleDefaults(tempDir, listOf("tinyJibTar"), javaVersion = "25", 120.seconds)
    }

    private fun assertImagesBuilt(result: ExecuteResult, modules: List<ModuleSpec>) {
        assertZeroResult(result)
        for (module in modules) {
            val output = tempDir.resolve(module.name).resolve("build").resolve("$OUTPUT_FILE_NAME.json")
            assertTrue(Files.exists(output), "${module.name} should have built its image")
        }
    }

    @Test
    fun siblingProjectsWithSameClassLoaderCanBuildImages() {
        val modules = listOf(module("a"), module("b"))
        assertImagesBuilt(build(modules), modules)
    }

    @Test
    fun siblingProjectsWithDifferentClassLoadersAreRejected() {
        val result = build(listOf(module("a"), module("b", buildscript = extraClasspath)))

        assertNotEquals(0, result.exitCode)
        assertTrue(
            result.stderr.contains("The tiny-jib plugin applied to project ':b' was loaded by a different class loader"),
            "expected the class loader error, stderr was:\n${result.stderr}",
        )
    }

    @Test
    fun siblingProjectsWithDifferentClassPathsCanBuildImagesWhenRootDeclaresPlugin() {
        val modules = listOf(
            module("a", declarePluginVersion = false),
            module("b", buildscript = extraClasspath, declarePluginVersion = false),
        )
        val rootPlugins = """id("${escapeKotlinString(getProp("id"))}") version "PLUGIN_VERSION" apply false"""
        assertImagesBuilt(build(modules, rootPlugins), modules)
    }
}
