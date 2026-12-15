package tel.schich.tinyjib.tasks

import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.TaskAction
import tel.schich.tinyjib.TinyJibExtension
import tel.schich.tinyjib.TinyJibTask
import javax.inject.Inject

@CacheableTask
abstract class TinyJibPublishTask @Inject constructor(extension: TinyJibExtension) : TinyJibTask(extension) {
    @TaskAction
    fun performAction() {
        publishImage()
    }
}
