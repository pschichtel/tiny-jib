package tel.schich.tinyjib

import org.gradle.api.logging.LogLevel
import java.io.Serializable

fun interface LogInterceptor : Serializable {
    /**
     * Returns the level to log the message at, or null to drop it.
     */
    fun intercept(level: LogLevel, message: String): LogLevel?
}
