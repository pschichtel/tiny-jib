package tel.schich.tinyjib.util

import org.junit.jupiter.api.Assertions.assertEquals

const val MINIMUM_SUPPORTED_GRADLE_VERSION = "8.3"

internal fun getProp(name: String): String {
    val fullName = "tinyjib.$name"
    return System.getProperty(fullName, null)?.trim()?.ifEmpty { null }
        ?: error("Property $fullName not set!")
}

internal fun escapeKotlinString(s: String): String {
    return s.replace("\\", "\\\\").replace("\"", "\\\"")
}

internal fun assertZeroResult(result: ExecuteResult) {
    assertEquals(0, result.exitCode, "Exit code should not be non-zero, stdout=${result.stdout}; stderr=${result.stderr}")
}
