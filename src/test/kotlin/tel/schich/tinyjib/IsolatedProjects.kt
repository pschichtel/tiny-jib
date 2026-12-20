package tel.schich.tinyjib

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
import tel.schich.tinyjib.util.generateProject
import tel.schich.tinyjib.util.getProp
import tel.schich.tinyjib.util.listImageTarFiles
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.time.Duration.Companion.seconds

/**
 * The plugin declares compatibility with isolated projects. Gradle fails builds with isolated projects problems by
 * default, so these builds pass only if the plugin doesn't access other projects' state. Isolated projects implies the
 * configuration cache, so the multi-module builds also check that their cache entries are reused.
 */
class IsolatedProjects {
    @TempDir
    lateinit var tempDir: Path

    private fun runIsolated(vararg tasks: String): ExecuteResult {
        val args = tasks.toList() + "--isolated-projects"
        val result = executeGradleDefaults(tempDir, args, javaVersion = "25", 120.seconds)
        assertZeroResult(result)
        assertTrue(result.stdout.contains("BUILD SUCCESSFUL"))
        return result
    }

    private fun module(name: String, extraBuildScript: String = "", extraConfig: String = ""): ModuleSpec {
        val mainClass = "tinyjib.$name.Main"
        return ModuleSpec(name, mainClass, extraBuildScript = extraBuildScript, config = """
            from {
                image = "scratch"
            }
            to {
                image = "${escapeKotlinString("test-$name:latest")}"
            }
            container {
                mainClass = "${escapeKotlinString(mainClass)}"
            }
            $extraConfig
        """)
    }

    private fun assertImageBuilt(moduleName: String) {
        val output = tempDir.resolve(moduleName).resolve("build").resolve("$OUTPUT_FILE_NAME.json")
        assertTrue(Files.exists(output), "$moduleName should have built its image")
    }

    @Test
    fun runsWithIsolatedProjects() {
        generateProject(tempDir, "tinyjib.Main", getProp("gradleVersion"), config = """
            from {
                image = "scratch"
            }
            to {
                image = "${escapeKotlinString("test:latest")}"
            }
            container {
                mainClass = "${escapeKotlinString("tinyjib.Main")}"
            }
            allowInsecureRegistries.set(true)
        """)
        runIsolated("tinyJibTar")
    }

    /**
     * Subprojects default their base image cache to the root project's build directory and share the build service.
     */
    @OptIn(ExperimentalPathApi::class)
    @Test
    fun multiModuleWithIsolatedProjects() {
        val modules = listOf(module("a"), module("b"))
        generateMultiModuleProject(tempDir, getProp("gradleVersion"), modules)

        val first = runIsolated("tinyJibTar")
        assertTrue(first.stdout.contains("Configuration cache entry stored"), first.stdout)
        modules.forEach { assertImageBuilt(it.name) }

        // remove the outputs, so that the second run actually executes the tasks from the cache entry
        modules.forEach { tempDir.resolve(it.name).resolve("build").deleteRecursively() }

        val second = runIsolated("tinyJibTar")
        assertTrue(second.stdout.contains("Configuration cache entry reused"), second.stdout)
        modules.forEach { assertImageBuilt(it.name) }
    }

    /**
     * Project dependencies are resolved from the other project and go into a layer of their own.
     */
    @Test
    fun projectDependencyWithIsolatedProjects() {
        val modules = listOf(
            module("lib"),
            module("app", extraBuildScript = """
                dependencies {
                    implementation(project(":lib"))
                }
            """),
        )
        generateMultiModuleProject(tempDir, getProp("gradleVersion"), modules)

        runIsolated(":app:tinyJibTar")

        val imageTar = tempDir.resolve("app").resolve("build").resolve("$OUTPUT_FILE_NAME.tar")
        val files = listImageTarFiles(imageTar, tempDir.resolve("inspect"))
        assertTrue(files.any { it.endsWith("app/libs/lib-1.0.0.jar") }, "lib's jar should be in the image: $files")
    }

    /**
     * The base image cache is per project by default, sharing it requires configuring a common directory in a way that
     * is compatible with isolated projects.
     */
    @Test
    fun sharedBaseImageCacheWithIsolatedProjects() {
        val sharedCache = """baseImageCache = isolated.rootProject.projectDirectory.dir("build/shared-base-cache")"""
        val modules = listOf(module("a", extraConfig = sharedCache), module("b", extraConfig = sharedCache))
        generateMultiModuleProject(tempDir, getProp("gradleVersion"), modules)

        runIsolated("tinyJibTar")

        modules.forEach { assertImageBuilt(it.name) }
        assertTrue(Files.isDirectory(tempDir.resolve("build").resolve("shared-base-cache")), "shared cache should exist")
    }
}
