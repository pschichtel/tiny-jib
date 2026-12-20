package tel.schich.tinyjib.util

import org.intellij.lang.annotations.Language
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Properties
import java.util.UUID
import kotlin.io.path.isDirectory

fun generateProject(
    target: Path,
    qualifiedClassName: String,
    gradleVersion: String,
    @Language("kotlin")
    config: String,
) {
    generateBuild(target, gradleVersion, includes = emptyList()) { pluginId, version ->
        writeBuildGradleKts(target, pluginId, version, config)
        writeMainClass(target, qualifiedClassName)
    }
}

data class ModuleSpec(
    val name: String,
    val qualifiedClassName: String,
    @Language("kotlin")
    val config: String,
    /**
     * Content of the module's `buildscript {}` block, e.g. to give modules different build script classpaths.
     */
    @Language("kotlin")
    val buildscript: String = "",
    /**
     * Whether the module's plugin request declares the version, which it must not if the root project already does.
     */
    val declarePluginVersion: Boolean = true,
    /**
     * Additional build script content after the `tinyJib {}` block, e.g. dependencies.
     */
    @Language("kotlin")
    val extraBuildScript: String = "",
)

/**
 * Generates a build with one subproject per module, each applying the plugin.
 *
 * @param rootPlugins content of the root project's `plugins {}` block, `null` to not generate a root build script.
 * The plugin's version is available in it as `PLUGIN_VERSION`.
 */
fun generateMultiModuleProject(
    target: Path,
    gradleVersion: String,
    modules: List<ModuleSpec>,
    @Language("kotlin")
    rootPlugins: String? = null,
) {
    generateBuild(target, gradleVersion, includes = modules.map { it.name }) { pluginId, version ->
        if (rootPlugins != null) {
            val content = "plugins {\n" + rootPlugins.trimIndent().replace("PLUGIN_VERSION", escapeKotlinString(version)) + "\n}"
            writeContent(target.resolve("build.gradle.kts"), content)
        }
        for (module in modules) {
            val moduleDir = target.resolve(module.name)
            val moduleVersion = version.takeIf { module.declarePluginVersion }
            writeBuildGradleKts(moduleDir, pluginId, moduleVersion, module.config, module.buildscript, module.extraBuildScript)
            writeMainClass(moduleDir, module.qualifiedClassName)
        }
    }
}

private fun generateBuild(
    target: Path,
    gradleVersion: String,
    includes: List<String>,
    writeProjects: (pluginId: String, version: String) -> Unit,
) {
    val pluginId = getProp("id")
    val version = getProp("version")
    val rootDir = Paths.get(getProp("rootDir"))
    val repoDir = URI(getProp("repoUri"))

    try {
        copyWrapper(target, rootDir)
        writeWrapperProperties(target, gradleVersion)
        writeSettingsGradleKts(target, repoDir, includes)
        writeGradleProperties(target)
        writeProjects(pluginId, version)
    } finally {
        Files.walk(target).use {
            for (path in it) {
                println("Generated file: $path")
            }
        }
    }
}

/**
 * The plugin runs in the Gradle build started by the test, not in the test JVM, so coverage has to be recorded there.
 * If the build provides the Kover JVM agent, it is attached to the generated build's daemon and writes a binary report
 * of its own into the shared coverage directory, which the `koverReport` task merges.
 */
private fun writeGradleProperties(target: Path) {
    // Gradle's defaults, which would be replaced by setting org.gradle.jvmargs
    val jvmArgs = mutableListOf("-Xmx512m", "-XX:MaxMetaspaceSize=384m")

    val agentJar = System.getProperty("tinyjib.coverage.agent")?.ifBlank { null }
    val coverageDir = System.getProperty("tinyjib.coverage.dir")?.ifBlank { null }
    if (agentJar != null && coverageDir != null) {
        val reportFile = Paths.get(coverageDir).resolve("${UUID.randomUUID()}.ic").toAbsolutePath()
        val agentArgsFile = target.resolve("kover-agent.args").toAbsolutePath()
        writeContent(agentArgsFile, """
            report.file=$reportFile
            include=tel.schich.tinyjib.*
        """.trimIndent())
        jvmArgs += "\"-javaagent:$agentJar=file:$agentArgsFile\""
    }

    val properties = Properties()
    properties.setProperty("org.gradle.jvmargs", jvmArgs.joinToString(" "))
    Files.newBufferedWriter(target.resolve("gradle.properties")).use {
        properties.store(it, null)
    }
}

private fun indent(@Language("kotlin") code: String): String = code
    .trimIndent()
    .trimEnd()
    .split("\n")
    .map { it.trimEnd() }
    .joinToString("\n") { "            ${it.trimEnd()}" }
    .trimStart()

private fun writeBuildGradleKts(
    target: Path,
    pluginId: String,
    version: String?,
    @Language("kotlin") config: String,
    @Language("kotlin") buildscript: String = "",
    @Language("kotlin") extraBuildScript: String = "",
) {
    val indentedConfig = indent(config)

    val buildscriptBlock = if (buildscript.isBlank()) {
        ""
    } else {
        """
            buildscript {
                ${indent(buildscript)}
            }
        """.trimIndent()
    }

    val pluginRequest = buildString {
        append("id(\"${escapeKotlinString(pluginId)}\")")
        if (version != null) {
            append(" version \"${escapeKotlinString(version)}\"")
        }
    }

    @Language("kotlin")
    val content = buildscriptBlock + "\n\n" + """
        plugins {
            java
            $pluginRequest
        }

        group = "tinyjib"
        version = "1.0.0"

        tinyJib {
            $indentedConfig
        }
    """.trimIndent() + "\n\n" + extraBuildScript.trimIndent()
    writeContent(target.resolve("build.gradle.kts"), content)
}

private fun writeSettingsGradleKts(target: Path, repoUri: URI, includes: List<String>) {
    val includeStatements = includes.joinToString("\n") { "include(\"${escapeKotlinString(it)}\")" }

    @Language("kotlin")
    val content = """
        rootProject.name = "test"
        pluginManagement {
            repositories {
                maven { 
                    url = uri("${escapeKotlinString(repoUri.toString())}") 
                }
                gradlePluginPortal() 
                mavenCentral()
            }
        }
    """.trimIndent() + "\n" + includeStatements
    writeContent(target.resolve("settings.gradle.kts"), content)
}

private fun writeMainClass(target: Path, qualifiedClassName: String) {
    val simpleName = qualifiedClassName.substringAfterLast('.')
    val packageName = qualifiedClassName.substringBeforeLast('.', "")

    val packageDeclaration = if (packageName.isEmpty()) {
        ""
    } else {
        "package $packageName;\n\n"
    }

    @Language("java")
    val classDeclaration = """
        public class $simpleName {
            public static void main(String[] args) {
                System.out.println("Test executed!");
            }
        }
    """.trimIndent()

    val content = packageDeclaration + classDeclaration
    val javaBasePath = target.resolve("src/main/java")
    val classFileName = Paths.get("$simpleName.java")
    val filePath = if (packageName.isEmpty()) {
        javaBasePath.resolve(classFileName)
    } else {
        val packagePath = Paths.get(packageName.replace('.', File.separatorChar))
        javaBasePath.resolve(packagePath).resolve(classFileName)
    }

    writeContent(filePath, content)
}

private fun writeWrapperProperties(target: Path, gradleVersion: String) {
    @Language("properties")
    val content = """
        distributionBase=GRADLE_USER_HOME
        distributionPath=wrapper/dists
        distributionUrl=https\://services.gradle.org/distributions/gradle-${gradleVersion}-bin.zip
        networkTimeout=10000
        validateDistributionUrl=true
        zipStoreBase=GRADLE_USER_HOME
        zipStorePath=wrapper/dists
    """.trimIndent()
    writeContent(target.resolve("gradle/wrapper/gradle-wrapper.properties"), content)
}

private fun writeContent(target: Path, content: String) {
    val contentWithLineBreak = content.trim() + "\n"
    Files.createDirectories(target.parent)
    Files.write(target, contentWithLineBreak.toByteArray())
}

private fun copyWrapper(target: Path, rootDir: Path) {
    copyTo(rootDir.resolve("gradlew"), target)
    copyToRecursive(rootDir, Paths.get("gradle/wrapper"), target)
}

private fun copyTo(source: Path, targetDir: Path) {
    Files.createDirectories(targetDir)
    val target = targetDir.resolve(source.fileName)
    Files.copy(source, target)
}

private fun copyToRecursive(sourceBaseDir: Path, sourceDir: Path, targetDir: Path) {
    Files.walk(sourceBaseDir.resolve(sourceDir)).use {
        for (source in it) {
            val relativeSource = sourceBaseDir.relativize(source)
            val target = targetDir.resolve(relativeSource)

            if (source.isDirectory()) {
                Files.createDirectories(target)
            } else {
                Files.copy(source, target)
            }
        }
    }
}
