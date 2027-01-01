package org.espcode.core.compiler

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.espcode.core.project.BoardCatalog
import org.espcode.core.project.SketchRepository
import org.espcode.core.toolchain.HostAbi
import org.espcode.core.toolchain.ToolchainManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

class BuildEngineTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun diagnosticParserExtractsFileLineColumnSeverityAndMessage() {
        val diag = DiagnosticParser.parseLine("/sketches/Blink/Blink.ino:12:9: error: 'LED' was not declared in this scope")!!
        assertEquals("/sketches/Blink/Blink.ino", diag.file)
        assertEquals(12, diag.line)
        assertEquals(9, diag.column)
        assertEquals(DiagnosticSeverity.ERROR, diag.severity)
        assertEquals("'LED' was not declared in this scope", diag.message)
    }

    @Test
    fun compileProducesOrderedFlashImagesWithBoardSpecificBootloaderOffset() = runBlocking {
        val tcManager = ToolchainManager(tempDir.resolve("toolchains"), HostAbi.ARM64_V8A)
        val paths = tcManager.paths()
        paths.binDir.createDirectories()
        paths.dataDir.resolve("tools/partitions").createDirectories()
        paths.dataDir.resolve("tools/partitions/boot_app0.bin").writeText("boot0")

        // Fake executable arduino-cli that writes expected output .bin files
        val fakeCli = paths.arduinoCliBinary
        fakeCli.writeText(
            """
            #!/bin/sh
            OUT_DIR=""
            while [ "$#" -gt 0 ]; do
              if [ "$1" = "--output-dir" ]; then
                OUT_DIR="$2"
                shift 2
              else
                shift
              fi
            done
            echo "Sketch uses 240000 bytes (18%) of program storage space."
            printf "boot" > "${'$'}OUT_DIR/Blink.ino.bootloader.bin"
            printf "part" > "${'$'}OUT_DIR/Blink.ino.partitions.bin"
            printf "app"  > "${'$'}OUT_DIR/Blink.ino.bin"
            exit 0
            """.trimIndent() + "\n"
        )
        fakeCli.toFile().setExecutable(true)

        val repo = SketchRepository(tempDir.resolve("sketches"))
        val sketch = repo.createSketch("Blink", boardId = "esp32c5")
        val board = BoardCatalog.ESP32_C5_DEV

        val events = BuildEngine(paths).compile(sketch, board).toList()
        val succeeded = events.filterIsInstance<BuildEvent.Succeeded>().single()
        assertEquals(
            listOf(
                "bootloader" to 0x2000L,
                "partitions" to 0x8000L,
                "boot_app0" to 0xE000L,
                "app" to 0x10000L
            ),
            succeeded.firmware.images.map { it.name to it.offset }
        )
    }

    @Test
    fun compileStreamsGccDiagnosticsAndReturnsFailedOnNonZeroExit() = runBlocking {
        val tcManager = ToolchainManager(tempDir.resolve("toolchains"), HostAbi.ARM64_V8A)
        val paths = tcManager.paths()
        paths.binDir.createDirectories()

        val fakeCli = paths.arduinoCliBinary
        fakeCli.writeText(
            """
            #!/bin/sh
            echo "Blink.ino:7:3: error: expected ';' before '}' token" >&2
            exit 1
            """.trimIndent() + "\n"
        )
        fakeCli.toFile().setExecutable(true)

        val repo = SketchRepository(tempDir.resolve("sketches"))
        val sketch = repo.createSketch("Blink")
        val events = BuildEngine(paths).compile(sketch, BoardCatalog.ESP32_DEV).toList()

        val failed = events.filterIsInstance<BuildEvent.Failed>().single()
        assertEquals(1, failed.exitCode)
        assertEquals(1, failed.diagnostics.size)
        assertEquals(7, failed.diagnostics.single().line)
        assertTrue(failed.diagnostics.single().message.contains("expected ';'"))
    }
}
