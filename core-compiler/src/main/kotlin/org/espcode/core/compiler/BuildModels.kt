package org.espcode.core.compiler

import org.espcode.core.flasher.FlashImage
import java.nio.file.Path

enum class DiagnosticSeverity {
    ERROR,
    WARNING,
    NOTE
}

data class CompilerDiagnostic(
    val file: String,
    val line: Int,
    val column: Int,
    val severity: DiagnosticSeverity,
    val message: String
)

data class CompiledFirmware(
    val outputDir: Path,
    val images: List<FlashImage>
)

sealed interface BuildEvent {
    data class LogLine(val text: String, val isError: Boolean = false) : BuildEvent
    data class Diagnostic(val diagnostic: CompilerDiagnostic) : BuildEvent
    data class Succeeded(val firmware: CompiledFirmware) : BuildEvent
    data class Failed(val exitCode: Int, val summary: String, val diagnostics: List<CompilerDiagnostic>) : BuildEvent
}

object DiagnosticParser {
    // Matches standard GCC/Clang lines: /path/Blink.ino:14:5: error: 'foo' was not declared
    private val GCC_LINE_REGEX = Regex("""^(.+?):(\d+):(\d+):\s*(error|fatal error|warning|note):\s*(.+)$""")

    fun parseLine(line: String): CompilerDiagnostic? {
        val m = GCC_LINE_REGEX.matchEntire(line.trim()) ?: return null
        val severity = when (m.groupValues[4]) {
            "error", "fatal error" -> DiagnosticSeverity.ERROR
            "warning" -> DiagnosticSeverity.WARNING
            else -> DiagnosticSeverity.NOTE
        }
        return CompilerDiagnostic(
            file = m.groupValues[1],
            line = m.groupValues[2].toInt(),
            column = m.groupValues[3].toInt(),
            severity = severity,
            message = m.groupValues[5]
        )
    }
}
