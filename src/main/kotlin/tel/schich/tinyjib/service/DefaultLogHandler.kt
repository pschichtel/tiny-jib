package tel.schich.tinyjib.service

import com.google.cloud.tools.jib.api.LogEvent
import org.gradle.api.logging.Logger

object DefaultLogHandler : LogHandler {
    @Suppress("unused")
    private fun readResolve(): Any = DefaultLogHandler

    override fun handle(logger: Logger, event: LogEvent) {
        handle(logger, event.level, event.message)
    }

    fun handle(logger: Logger, level: LogEvent.Level?, message: String) {
        when (level) {
            LogEvent.Level.ERROR -> logger.error(message)
            LogEvent.Level.WARN -> logger.warn(message)
            null, LogEvent.Level.LIFECYCLE -> logger.lifecycle(message)
            LogEvent.Level.PROGRESS -> logger.lifecycle(message)
            LogEvent.Level.INFO -> logger.info(message)
            LogEvent.Level.DEBUG -> logger.debug(message)
        }
    }
}
