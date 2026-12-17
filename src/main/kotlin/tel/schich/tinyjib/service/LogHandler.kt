package tel.schich.tinyjib.service

import com.google.cloud.tools.jib.api.LogEvent
import org.gradle.api.logging.Logger
import java.io.Serializable

fun interface LogHandler : Serializable {
    fun handle(logger: Logger, event: LogEvent)
}
