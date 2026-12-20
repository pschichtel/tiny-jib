package tel.schich.tinyjib

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tel.schich.tinyjib.util.ExecuteResult
import tel.schich.tinyjib.util.assertZeroResult
import tel.schich.tinyjib.util.escapeKotlinString
import tel.schich.tinyjib.util.executeGradleDefaults
import tel.schich.tinyjib.util.generateProject
import tel.schich.tinyjib.util.getProp
import tel.schich.tinyjib.util.withRegistry
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

private const val CREDENTIALS_MESSAGE = "Using credentials from tiny-jib for"

class LogHandlerTest {
    @TempDir
    lateinit var tempDir: Path

    private fun publishWithCredentialsLogLevel(level: String, logLevelArg: String): ExecuteResult = withRegistry {
        generateProject(tempDir, "tinyjib.Main", getProp("gradleVersion"), config = """
            from {
                image = "scratch"
            }
            to {
                image = "${escapeKotlinString(randomImage)}"
                auth {
                    username = "user"
                    password = "password"
                }
            }
            container {
                mainClass = "${escapeKotlinString("tinyjib.Main")}"
            }
            allowInsecureRegistries.set(true)
            logHandler.set(tel.schich.tinyjib.service.LogHandler { logger, event ->
                if (event.message.startsWith("Using credentials from")) {
                    if ($level != null) {
                        logger.log($level, event.message)
                    }
                } else {
                    tel.schich.tinyjib.service.DefaultLogHandler.handle(logger, event)
                }
            })
        """)
        val args = listOf("tinyJibPublish", logLevelArg, "--configuration-cache")
        val result = executeGradleDefaults(tempDir, args, javaVersion = "25", 90.seconds)

        assertZeroResult(result)
        result
    }

    @Test
    fun handlerChangesLogLevel() {
        val result = publishWithCredentialsLogLevel(level = "LogLevel.QUIET", logLevelArg = "--quiet")
        assertTrue(result.stdout.contains(CREDENTIALS_MESSAGE), result.stdout)
    }

    @Test
    fun handlerDropsLogs() {
        val result = publishWithCredentialsLogLevel(level = "null", logLevelArg = "--info")
        assertFalse(result.stdout.contains(CREDENTIALS_MESSAGE), result.stdout)
    }
}
