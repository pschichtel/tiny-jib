package tel.schich.tinyjib

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.testcontainers.containers.GenericContainer
import tel.schich.tinyjib.util.ExecuteResult
import tel.schich.tinyjib.util.escapeKotlinString
import tel.schich.tinyjib.util.executeGradleDefaults
import tel.schich.tinyjib.util.generateProject
import tel.schich.tinyjib.util.getProp
import java.nio.file.Path
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

private const val CREDENTIALS_MESSAGE = "Using credentials from tiny-jib for"

class LogHandlerTest {
    @TempDir
    lateinit var tempDir: Path

    private fun publishWithCredentialsLogLevel(level: String, logLevelArg: String): ExecuteResult {
        val container = GenericContainer("docker.io/library/registry:3.0.0")
            .withExposedPorts(5000)
        container.start()
        try {
            val image = "127.0.0.1:${container.getMappedPort(5000)}/test/${UUID.randomUUID()}:latest"
            generateProject(tempDir, "tinyjib.Main", getProp("gradleVersion"), config = """
                from {
                    image = "scratch"
                }
                to {
                    image = "${escapeKotlinString(image)}"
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

            assertEquals(0, result.exitCode, result.stderr)
            return result
        } finally {
            container.stop()
        }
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
