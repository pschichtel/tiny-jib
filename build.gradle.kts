import org.gradle.plugin.compatibility.compatibility
import org.jetbrains.kotlin.buildtools.api.ExperimentalBuildToolsApi
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilerPluginSupportPlugin
import org.jetbrains.kotlin.gradle.plugin.SubpluginArtifact
import org.jetbrains.kotlin.gradle.plugin.SubpluginOption
import pl.allegro.tech.build.axion.release.domain.PredefinedVersionCreator

plugins {
  `java-gradle-plugin`
  alias(libs.plugins.kotlin.jvm)
  alias(libs.plugins.kotlin.serialization).apply(false)
  alias(libs.plugins.tapmoc)
  alias(libs.plugins.pluginPublish)
  alias(libs.plugins.pluginCompatibility)
  alias(libs.plugins.axionRelease)
  alias(libs.plugins.detekt)
}


class WorkaroundExtension {
  var compilerVersion: String? = null
}

/**
 * Because we are using BTA, the kotlinc version is different from the KGP version.
 *
 * By default, KGP uses the KGP version for compiler plugins ([source](https://github.com/Jetbrains/kotlin/blob/bd48ae1608136d3185e61b441e75f0dda7ace7a6/libraries/tools/kotlin-gradle-plugin/src/common/kotlin/org/jetbrains/kotlin/gradle/plugin/SubpluginEnvironment.kt#L99)).
 *
 * In order for us to control the compiler plugin version, we fork the kotlinx.serialization plugin below.
 *
 * See https://youtrack.jetbrains.com/issue/KT-81629/
 */
open class WorkaroundSerializationGradleSubplugin :
  KotlinCompilerPluginSupportPlugin {
  private val workaroundExtension = WorkaroundExtension()

  companion object {
    const val SERIALIZATION_GROUP_NAME = "org.jetbrains.kotlin"
    const val SERIALIZATION_ARTIFACT_NAME = "kotlin-serialization-compiler-plugin-embeddable"
  }

  override fun apply(target: Project) {
    super.apply(target)
    target.extensions.add("workaroundExtension", workaroundExtension)
  }
  override fun isApplicable(kotlinCompilation: KotlinCompilation<*>): Boolean = true

  override fun applyToCompilation(
    kotlinCompilation: KotlinCompilation<*>
  ): Provider<List<SubpluginOption>> =
    kotlinCompilation.target.project.provider { emptyList() }

  override fun getPluginArtifact(): SubpluginArtifact =
    SubpluginArtifact(SERIALIZATION_GROUP_NAME, SERIALIZATION_ARTIFACT_NAME, workaroundExtension.compilerVersion!!)

  override fun getCompilerPluginId() = "org.jetbrains.kotlinx.serialization"
}

plugins.apply(WorkaroundSerializationGradleSubplugin::class.java)

extensions.getByType(WorkaroundExtension::class.java).compilerVersion = libs.versions.kotlin.compiler.get()

tapmoc {
  gradle("8.0.0")
}

kotlin {
  @OptIn(ExperimentalBuildToolsApi::class, ExperimentalKotlinGradlePluginApi::class)
  compilerVersion.set(libs.versions.kotlin.compiler.get())
}

scmVersion {
  tag {
    prefix = "v"
  }
  nextVersion {
    suffix = "SNAPSHOT"
    separator = "-"
  }
  versionCreator = PredefinedVersionCreator.SIMPLE.versionCreator
}

group = "tel.schich.tinyjib"
version = scmVersion.version

repositories {
  mavenCentral()
  gradlePluginPortal()
}

/**
 * Coverage: the functional tests run the plugin in separate Gradle builds, which Kover's Gradle plugin can't see.
 * Instead, the tests attach the Kover JVM agent to each of those builds (see `generateProject`), every build writes
 * its own binary report into [coverageBinDir], and [koverReport] merges them using the Kover CLI.
 */
val koverAgent by configurations.creating {
  isCanBeConsumed = false
  isTransitive = false
}
val koverCli by configurations.creating {
  isCanBeConsumed = false
}
val coverageBinDir = layout.buildDirectory.dir("kover/bin")

dependencies {
  koverAgent(libs.kover.agent)
  koverCli(libs.kover.cli)

  implementation(libs.serialization.json)
  implementation(libs.jibCore)
  implementation(libs.guava)
  compileOnly(libs.gradle.api)

  testImplementation(libs.test.containers)
  testImplementation(libs.junit.api)
  testRuntimeOnly(libs.junit.jupiter.engine)
  testRuntimeOnly(libs.junit.platform.launcher)
}

val pluginId = "tel.schich.tinyjib"

gradlePlugin {
  displayName
  website = "https://github.com/pschichtel/tiny-jib"
  vcsUrl = "https://github.com/pschichtel/tiny-jib"
  plugins {
    create("tinyJibPlugin") {
      id = pluginId
      implementationClass = "tel.schich.tinyjib.TinyJibPlugin"
      displayName = "Tiny Jib Gradle Plugin"
      description = "A heavily simplified version of Google's Jib plugin"
      tags = listOf("container", "jib")
      compatibility {
          features {
            configurationCache = true
            isolatedProjects = true
          }
      }
    }
  }
}

val testRepoName = "testRepo"
val testRepoDir = project.layout.buildDirectory.dir("test-repo")

publishing {
  repositories {
    maven {
      name = testRepoName
      url = testRepoDir.get().asFile.toURI()
    }
  }
}

tasks.test {
  testLogging {
    showStandardStreams = true
  }

  val publishTasks = tasks
    .withType(PublishToMavenRepository::class)
    .matching { it.repository.name == testRepoName }

  dependsOn(publishTasks)

  useJUnitPlatform()
  systemProperty("tinyjib.id", pluginId)
  systemProperty("tinyjib.version", project.version)
  systemProperty("tinyjib.rootDir", project.rootDir.absolutePath)
  systemProperty("tinyjib.repoUri", testRepoDir.get().asFile.toURI().toString())
  systemProperty("tinyjib.gradleVersion", gradle.gradleVersion)

  for (version in listOf(8, 11, 17, 21, 25)) {
    val javaHome = javaToolchains.launcherFor {
      languageVersion.set(JavaLanguageVersion.of(version))
    }.get().metadata.installationPath.asFile.absolutePath
    systemProperty("tinyjib.javaHome.$version", javaHome)
  }

  val agent: FileCollection = koverAgent
  val binDir = coverageBinDir
  inputs.files(agent).withPropertyName("koverAgent").withNormalizer(ClasspathNormalizer::class)
  outputs.dir(binDir).withPropertyName("coverageBinaries")
  jvmArgumentProviders.add(CommandLineArgumentProvider {
    listOf(
      "-Dtinyjib.coverage.agent=${agent.singleFile.absolutePath}",
      "-Dtinyjib.coverage.dir=${binDir.get().asFile.absolutePath}",
    )
  })
  doFirst {
    // stale binaries from earlier runs would otherwise be merged into the report
    val dir = binDir.get().asFile
    dir.deleteRecursively()
    dir.mkdirs()
  }
}

val koverReport by tasks.registering(JavaExec::class) {
  group = LifecycleBasePlugin.VERIFICATION_GROUP
  description = "Generates XML and HTML coverage reports from the plugin executions of the functional tests."
  dependsOn(tasks.test)

  val binDir = coverageBinDir
  val binaries = fileTree(binDir) { include("*.ic") }
  val classDirs = sourceSets.main.get().output.classesDirs
  val sourceDirs = files("src/main/kotlin")
  val reportDir = layout.buildDirectory.dir("reports/kover")

  inputs.files(binaries).withPropertyName("binaries").withPathSensitivity(PathSensitivity.NONE)
  inputs.files(classDirs).withPropertyName("classes").withNormalizer(ClasspathNormalizer::class)
  inputs.files(sourceDirs).withPropertyName("sources").withPathSensitivity(PathSensitivity.RELATIVE)
  outputs.dir(reportDir).withPropertyName("reports")

  classpath = koverCli
  mainClass = "kotlinx.kover.cli.MainKt"
  argumentProviders.add(CommandLineArgumentProvider {
    val dir = reportDir.get().asFile
    buildList {
      add("report")
      binaries.files.sorted().forEach { add(it.absolutePath) }
      classDirs.filter { it.exists() }.forEach { add("--classfiles"); add(it.absolutePath) }
      sourceDirs.forEach { add("--src"); add(it.absolutePath) }
      addAll(listOf("--title", "tiny-jib"))
      addAll(listOf("--xml", dir.resolve("report.xml").absolutePath))
      addAll(listOf("--html", dir.resolve("html").absolutePath))
    }
  })
  doFirst {
    if (binaries.isEmpty) {
      throw GradleException("No coverage binaries found in ${binDir.get().asFile}, did the tests run?")
    }
  }
}

tasks.jar {
  manifest {
    attributes("Implementation-Version" to version.toString())
  }
}

tasks.check {
  dependsOn(tasks.detektMain, tasks.detektTest)
}

detekt {
  parallel = true
  buildUponDefaultConfig = true
  config.setFrom(files(project.rootDir.resolve("detekt.yml")))
}

afterEvaluate {
  configurations.getByName("testImplementation").dependencies.removeIf {
    it !is ExternalModuleDependency
  }
}
