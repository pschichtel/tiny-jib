package tel.schich.tinyjib

import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import tel.schich.tinyjib.service.JibService
import tel.schich.tinyjib.tasks.TinyJibDockerTask
import tel.schich.tinyjib.tasks.TinyJibPublishTask
import tel.schich.tinyjib.tasks.TinyJibTarTask
import kotlin.reflect.KClass

const val EXTENSION_NAME: String = "tinyJib"
const val BUILD_PUBLISH_TASK_NAME: String = "tinyJibPublish"
const val BUILD_TAR_TASK_NAME: String = "tinyJibTar"
const val BUILD_DOCKER_TASK_NAME: String = "tinyJibDocker"

const val DOWNLOAD_SERVICE_NAME = "tinyJibImageDownloader"
private const val PLUGIN_ID = "tel.schich.tinyjib"

class TinyJibPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        ensureSingleClassLoader(project)
        project.gradle.sharedServices.registerIfAbsent(DOWNLOAD_SERVICE_NAME, JibService::class.java) {}

        val extension = project.extensions.create(
            EXTENSION_NAME,
            TinyJibExtension::class.java,
            project
        )

        fun <T : TinyJibTask> register(name: String, kclass: KClass<T>) {
            project.tasks.register(name, kclass.java, extension)
                .configure {
                    it.group = "container"
                }
        }


        register(BUILD_PUBLISH_TASK_NAME, TinyJibPublishTask::class)

        register(BUILD_DOCKER_TASK_NAME, TinyJibDockerTask::class)

        register(BUILD_TAR_TASK_NAME, TinyJibTarTask::class)

    }

    /**
     * All Jib invocations of a build must use the same Jib classes, because Jib's cache locking relies on in-memory
     * locks in addition to file locks. Projects whose build script classpaths differ load this plugin, and Jib with it,
     * with different class loaders. Gradle wouldn't detect that, the tasks of the later projects would just fail with
     * "property 'jibService' doesn't have a configured value", see https://github.com/pschichtel/tiny-jib/issues/10.
     */
    private fun ensureSingleClassLoader(project: Project) {
        val existing = project.gradle.sharedServices.registrations.findByName(DOWNLOAD_SERVICE_NAME) ?: return
        if (existing.parameters !is JibService.Parameters) {
            throw GradleException(
                "The tiny-jib plugin applied to ${project.displayName} was loaded by a different class loader than in " +
                    "the projects it was applied to before. This happens when projects applying it have different build " +
                    "script classpaths, e.g. because they apply different plugins. All projects must share the " +
                    "same plugin classes, so either declare the plugin in the root project's build script with " +
                    "`id(\"$PLUGIN_ID\") version \"<version>\" apply false` and without a version in the " +
                    "subprojects, or apply it through a convention plugin.",
            )
        }
    }
}
